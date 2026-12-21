package com.fintrack.users;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.Cadastros;
import com.fintrack.testsupport.IntegrationTest;
import com.fintrack.testsupport.UserRegisteredCapturado;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * M-0006, B9 (ADR-0002 4.3): cadastros iguais ao mesmo tempo, no modo {@code OPEN}, contra o Postgres real. A unicidade
 * do e-mail é do banco (índice único parcial), não de um {@code SELECT} antes do {@code INSERT}: 20 requisições com o
 * mesmo e-mail dão exatamente um 201 e 19 vezes 409 {@code conflict}, nunca um 500 por violação de unicidade, nunca dois
 * usuários, e o que o vencedor gravou (consentimentos, auditoria, evento) existe uma vez só. 20 threads x 5 repetições.
 */
@IntegrationTest
@Import(UserRegisteredCapturado.class)
@Tag("concorrencia")
@Tag("seguranca")
class CadastroConcorrenteIT {

    private static final int THREADS = 20;
    private static final int REPETICOES = 5;
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Value("${local.server.port}")
    int porta;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    UserRegisteredCapturado eventos;

    private HttpResponse<String> cadastrar(HttpClient cliente, String email) throws Exception {
        return cliente.send(HttpRequest.newBuilder(URI.create("http://localhost:" + porta + Cadastros.ROTA))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(Cadastros.json(Cadastros.corpo(email)))).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private List<HttpResponse<String>> largarJuntas(List<String> emails) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(emails.size());
        CountDownLatch pronto = new CountDownLatch(emails.size());
        CountDownLatch largada = new CountDownLatch(1);
        HttpClient cliente = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
        try {
            List<Future<HttpResponse<String>>> futuros = new ArrayList<>();
            for (String email : emails) {
                Callable<HttpResponse<String>> tarefa = () -> {
                    pronto.countDown();
                    largada.await();
                    return cadastrar(cliente, email);
                };
                futuros.add(pool.submit(tarefa));
            }
            assertThat(pronto.await(30, TimeUnit.SECONDS)).isTrue();
            largada.countDown();
            List<HttpResponse<String>> respostas = new ArrayList<>();
            for (Future<HttpResponse<String>> f : futuros) {
                respostas.add(f.get(120, TimeUnit.SECONDS));
            }
            return respostas;
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void deve_aceitar_um_so_cadastro_e_recusar_os_outros_com_409_quando_20_threads_usam_o_mesmo_email()
            throws Exception {
        for (int rodada = 1; rodada <= REPETICOES; rodada++) {
            // dado
            String email = Cadastros.emailUnico();

            // quando
            List<HttpResponse<String>> respostas = largarJuntas(java.util.Collections.nCopies(THREADS, email));

            // então: um 201 e o resto 409; nada de 500 (violação de unicidade tratada) nem de dois 201
            List<Integer> statuses = respostas.stream().map(HttpResponse::statusCode).toList();
            assertThat(statuses).as("rodada %d: %s", rodada, statuses).containsOnly(201, 409);
            assertThat(statuses.stream().filter(s -> s == 201)).as("rodada %d: exatamente um 201", rodada).hasSize(1);
            assertThat(statuses.stream().filter(s -> s == 409)).hasSize(THREADS - 1);
            HttpResponse<String> vencedora = respostas.stream().filter(r -> r.statusCode() == 201).findFirst().orElseThrow();
            UUID id = UUID.fromString((String) JSON.readValue(vencedora.body(), Map.class).get("id"));
            respostas.stream().filter(r -> r.statusCode() == 409).forEach(r -> assertThat(r.headers()
                    .firstValue("Content-Type").orElse("")).startsWith("application/problem+json"));

            assertThat(jdbc.queryForObject("select count(*) from users where email::text = ?", Integer.class, email))
                    .isEqualTo(1);
            assertThat(jdbc.queryForObject("select count(*) from consents where user_id = ?", Integer.class, id))
                    .isEqualTo(2);
            assertThat(jdbc.queryForObject("select count(*) from audit_log where entity_id = ?", Integer.class, id))
                    .isEqualTo(1);
            assertThat(eventos.entregasDe(id)).as("um evento por usuário criado").hasSize(1);
        }
    }

    @Test
    void deve_cadastrar_20_usuarios_diferentes_ao_mesmo_tempo_sem_nenhum_admin_quando_o_modo_e_open() throws Exception {
        for (int rodada = 1; rodada <= REPETICOES; rodada++) {
            // dado
            List<String> emails = new ArrayList<>();
            for (int i = 0; i < THREADS; i++) {
                emails.add(Cadastros.emailUnico());
            }

            // quando
            List<HttpResponse<String>> respostas = largarJuntas(emails);

            // então: o travamento do primeiro ADMIN (D1) não pode serializar nem recusar o modo aberto
            assertThat(respostas.stream().map(HttpResponse::statusCode)).as("rodada %d", rodada).containsOnly(201);
            for (String email : emails) {
                assertThat(jdbc.queryForObject("select array_to_string(roles, ',') from users where email::text = ?",
                        String.class, email)).isEqualTo("USER");
            }
        }
    }
}
