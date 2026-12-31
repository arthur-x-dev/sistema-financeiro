package com.fintrack.integrations.infrastructure.aggregator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.awaitility.Awaitility.await;

import com.fintrack.integrations.contrato.AgregadorDeTeste;
import com.fintrack.integrations.domain.port.BankConnector;
import com.fintrack.integrations.domain.port.ConnectionAccess;
import com.fintrack.integrations.domain.port.ConnectionCredential;
import com.fintrack.integrations.domain.port.Cursor;
import com.fintrack.integrations.domain.port.InvalidPayloadException;
import com.fintrack.integrations.domain.port.ProviderUnavailableException;
import com.fintrack.integrations.domain.port.TransactionPage;
import com.fintrack.testsupport.TestClock;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

/** M-0060: o que custa tempo ou um servidor que o WireMock não imita: teto em fluxo sem fim, limite e páginas. */
@Tag("resiliencia")
class ConectorResilienciaIT {

    private static final Instant DESDE = Instant.parse("2026-01-01T00:00:00Z");

    private final AtomicInteger chamadas = new AtomicInteger();
    private final AtomicInteger paginas = new AtomicInteger();
    private final CountDownLatch desligou = new CountDownLatch(1);
    private final CountDownLatch ritmo = new CountDownLatch(1);
    private final Set<Thread> doCliente = new HashSet<>();
    private final ExecutorService atendentes = Executors.newCachedThreadPool();
    private HttpServer servidor;
    private AnnotationConfigApplicationContext contexto;
    private BankConnector conector;
    private ConnectionAccess acesso;

    @BeforeEach
    void preparar() throws IOException {
        servidor = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 200);
        servidor.setExecutor(atendentes);
        servidor.createContext("/", this::atender);
        servidor.start();
        Set<Thread> antes = seletores();
        contexto = AgregadorDeTeste.abrir(AgregadorDeTeste.variaveis("simulado",
                "http://localhost:" + servidor.getAddress().getPort()), new TestClock());
        doCliente.addAll(seletores());
        doCliente.removeAll(antes);
        conector = contexto.getBean(BankConnector.class);
        acesso = new ConnectionAccess("test-conexao-1", new ConnectionCredential(AgregadorDeTeste.segredo()));
    }

    @AfterEach
    void fechar() {
        contexto.close();
        servidor.stop(0);
        atendentes.shutdownNow();
    }

    private void atender(HttpExchange troca) throws IOException {
        troca.getRequestBody().readAllBytes();
        chamadas.incrementAndGet();
        String caminho = troca.getRequestURI().getPath();
        troca.getResponseHeaders().set("Content-Type", "application/json");
        if (caminho.endsWith("/token")) {
            responder(troca, "{\"accessToken\":\"exemplo-token\",\"tokenType\":\"Bearer\",\"expiresIn\":3600}");
        } else if (caminho.endsWith("/transactions")) {
            responder(troca, "{\"items\":[],\"nextCursor\":\"test-c" + paginas.incrementAndGet() + "\"}");
        } else if (caminho.contains("calada")) {
            troca.sendResponseHeaders(200, 0);
            try (OutputStream corpo = troca.getResponseBody()) {
                while (!Thread.currentThread().isInterrupted()) {
                    corpo.write(' ');
                    corpo.flush();
                    // o ritmo do gotejo; ninguém solta esta trava
                    ritmo.await(100, TimeUnit.MILLISECONDS);
                }
            } catch (IOException e) {
                desligou.countDown();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        } else if (caminho.contains("sem-fim")) {
            troca.sendResponseHeaders(200, 0);
            byte[] bloco = new byte[64 * 1024];
            Arrays.fill(bloco, (byte) ' ');
            try (OutputStream corpo = troca.getResponseBody()) {
                while (!Thread.currentThread().isInterrupted()) {
                    corpo.write(bloco);
                }
            }
        } else {
            responder(troca, "{\"items\":[]}");
        }
    }

    private static void responder(HttpExchange troca, String corpo) throws IOException {
        byte[] bytes = corpo.getBytes(StandardCharsets.UTF_8);
        troca.sendResponseHeaders(200, bytes.length);
        try (OutputStream saida = troca.getResponseBody()) {
            saida.write(bytes);
        }
    }

    @Test
    void deve_parar_de_ler_quando_passa_do_teto() {
        // prova: o corpo não é guardado inteiro antes de medir · mata: ler tudo e conferir o tamanho depois
        ConnectionAccess semFim = new ConnectionAccess("sem-fim", acesso.credential());
        long inicio = System.nanoTime();

        assertThat(catchThrowable(() -> conector.fetchAccounts(semFim)))
                .isInstanceOf(InvalidPayloadException.class).hasNoCause();

        assertThat(Duration.ofNanos(System.nanoTime() - inicio)).isLessThan(Duration.ofSeconds(8));
    }

    private static Set<Thread> seletores() {
        return Thread.getAllStackTraces().keySet().stream()
                .filter(t -> t.getName().startsWith("HttpClient-") && t.getName().endsWith("-SelectorManager"))
                .collect(Collectors.toSet());
    }

    @Test
    void deve_fechar_a_conexao_abandonada_no_prazo_e_nao_deixar_thread_ao_fechar() throws Exception {
        // prova: o confronto; a troca abandonada é cancelada e o cliente sai com o contexto · mata: prazo que desiste
        // de esperar e deixa a troca no ar; `close` sem encerrar o cliente
        ConnectionAccess calada = new ConnectionAccess("calada", acesso.credential());

        assertThat(catchThrowable(() -> conector.fetchAccounts(calada)))
                .isInstanceOf(ProviderUnavailableException.class).hasNoCause();

        assertThat(desligou.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(doCliente).isNotEmpty();
        contexto.close();
        await().atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(doCliente).noneMatch(Thread::isAlive));
    }

    @Test
    void deve_se_limitar_a_dez_chamadas_por_segundo() {
        // prova: docs/integrations.md seção 5, o conector se limita · mata: sem limitador
        long inicio = System.nanoTime();
        for (int i = 0; i < 40; i++) {
            conector.fetchAccounts(acesso);
        }

        assertThat(Duration.ofNanos(System.nanoTime() - inicio)).isGreaterThanOrEqualTo(Duration.ofSeconds(3));
    }

    @Test
    void deve_desistir_sem_ir_ao_provedor_quando_nao_ha_vez_e_nao_abrir_o_circuito() throws Exception {
        // prova: a chamada sem vez no prazo sai como indisponível, e a recusa nossa não é falha do provedor · mata:
        // esperar sem prazo; exceção do limitador atravessando a porta; contar a recusa no circuito
        ExecutorService pool = Executors.newFixedThreadPool(150);
        int semVez = 0;
        try {
            List<Future<Throwable>> feitas = new ArrayList<>();
            for (int i = 0; i < 150; i++) {
                feitas.add(pool.submit(() -> catchThrowable(() -> conector.fetchAccounts(acesso))));
            }
            for (Future<Throwable> feita : feitas) {
                Throwable erro = feita.get(40, TimeUnit.SECONDS);
                if (erro != null) {
                    assertThat(erro).isInstanceOf(ProviderUnavailableException.class).hasNoCause();
                    semVez++;
                }
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(semVez).isPositive();
        assertThat(chamadas.get()).isLessThan(150);

        // a janela do limitador passa; o circuito, que no relógio de teste não fecharia, nunca abriu
        await().atMost(Duration.ofSeconds(10)).ignoreExceptions()
                .untilAsserted(() -> assertThat(conector.fetchAccounts(acesso)).isEmpty());
    }

    @Test
    void deve_parar_na_pagina_duzentos() {
        // prova: teto de 200 páginas por sincronização · mata: sem teto; teto em 199
        Cursor cursor = null;
        for (int pagina = 1; pagina <= 200; pagina++) {
            TransactionPage lida = conector.fetchTransactions(acesso, DESDE, cursor);
            cursor = lida.next();
            assertThat(cursor).as("cursor da página %d", pagina).isNotNull();
        }
        Cursor daDuzentos = cursor;

        assertThat(catchThrowable(() -> conector.fetchTransactions(acesso, DESDE, daDuzentos)))
                .isInstanceOf(InvalidPayloadException.class).hasNoCause();
        assertThat(paginas.get()).isEqualTo(200);
    }
}
