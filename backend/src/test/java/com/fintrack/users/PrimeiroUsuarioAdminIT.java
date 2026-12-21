package com.fintrack.users;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.BancoProprio;
import com.fintrack.testsupport.Cadastros;
import com.fintrack.testsupport.ChavesDeTeste;
import com.fintrack.testsupport.EncontroNaTrilha;
import com.fintrack.testsupport.ProblemaHttp;
import com.fintrack.testsupport.RelogioDeTeste;
import com.fintrack.testsupport.UserRegisteredCapturado;
import io.restassured.RestAssured;
import io.restassured.response.Response;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * M-0006, decisão D1 (Arthur, 2026-12-20): com {@code FINTRACK_SIGNUP_MODE=FIRST_USER_ONLY} (o padrão de prod) o primeiro
 * cadastro vira {@code ADMIN} e o cadastro se fecha sozinho. Banco PRÓPRIO e vazio (o primeiro só existe com
 * {@code users} vazia; o singleton da suíte já tem usuários). Prova também a corrida B9: dois ou mais cadastros ao mesmo
 * tempo com o banco vazio não geram dois {@code ADMIN}, nem 409, nem 500. Não usa {@code @IntegrationTest}: o
 * {@code @ServiceConnection} dele sobrescreveria o banco próprio.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"management.server.port=0", ChavesDeTeste.PROPRIEDADE_AUDITORIA_IP_HMAC,
            "fintrack.signup.mode=FIRST_USER_ONLY", Cadastros.PROPRIEDADE_VERSAO_DA_POLITICA})
@ActiveProfiles("test")
@Import({RelogioDeTeste.class, UserRegisteredCapturado.class, EncontroNaTrilha.class})
@Tag("concorrencia")
@Tag("seguranca")
class PrimeiroUsuarioAdminIT {

    private static PGSimpleDataSource banco;

    @DynamicPropertySource
    static void bancoVazio(DynamicPropertyRegistry registro) {
        banco = BancoProprio.registrar(registro);
    }

    @Value("${local.server.port}")
    int porta;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    UserRegisteredCapturado eventos;

    @BeforeEach
    void esvaziar() {
        // o dono da suíte esvazia: cada caso parte de "nenhum usuário" (a trilha de auditoria fica, ela é imutável)
        jdbc.update("delete from consents");
        jdbc.update("delete from users");
    }

    private Response cadastrar(String email) {
        return RestAssured.given().baseUri("http://localhost").port(porta).contentType("application/json")
                .body(Cadastros.json(Cadastros.corpo(email))).post(Cadastros.ROTA);
    }

    private int total(String tabela) {
        return jdbc.queryForObject("select count(*) from " + tabela, Integer.class);
    }

    @Test
    void deve_tornar_o_primeiro_cadastro_admin_e_fechar_o_cadastro_quando_o_modo_e_first_user_only() {
        // quando
        Response primeiro = cadastrar(Cadastros.emailUnico());

        // então: USER e ADMIN
        assertThat(primeiro.statusCode()).as(primeiro.asString()).isEqualTo(201);
        assertThat(primeiro.jsonPath().getList("roles", String.class)).containsExactlyInAnyOrder("USER", "ADMIN");
        UUID id = UUID.fromString(primeiro.jsonPath().getString("id"));
        assertThat(jdbc.queryForObject("select array_to_string(roles, ',') from users where id = ?", String.class, id))
                .isIn("USER,ADMIN", "ADMIN,USER");

        // quando: o segundo, com outro e-mail
        int auditorias = total("audit_log");
        int entregas = eventos.entregas().size();
        Response segundo = cadastrar(Cadastros.emailUnico());

        // então: 403 forbidden (D1: «se fecha sozinho»), nada gravado, nada auditado, nenhum evento
        ProblemaHttp.exige(segundo, 403, "forbidden", Cadastros.ROTA);
        assertThat(total("users")).isEqualTo(1);
        assertThat(total("consents")).isEqualTo(2);
        assertThat(total("audit_log")).isEqualTo(auditorias);
        assertThat(eventos.entregas()).hasSize(entregas);
    }

    @Test
    void deve_responder_403_e_nao_409_quando_o_cadastro_esta_fechado_e_o_email_ja_existe() {
        // dado
        String email = Cadastros.emailUnico();
        assertThat(cadastrar(email).statusCode()).isEqualTo(201);

        // quando: o mesmo e-mail, com o cadastro fechado
        Response repetido = cadastrar(email);

        // então: fechado vem antes de conflito, para o cadastro fechado não servir de oráculo de e-mails (D2)
        ProblemaHttp.exige(repetido, 403, "forbidden", Cadastros.ROTA);
        assertThat(repetido.asString()).doesNotContainIgnoringCase(email);
    }

    @Test
    void deve_continuar_fechado_quando_o_unico_usuario_foi_apagado_de_forma_logica() {
        // dado: o admin pede a exclusão da conta (soft delete) e a linha continua na tabela
        UUID admin = UUID.fromString(cadastrar(Cadastros.emailUnico()).jsonPath().getString("id"));
        jdbc.update("update users set deleted_at = now() where id = ?", admin);

        // quando
        Response outro = cadastrar(Cadastros.emailUnico());

        // então: o fechamento conta toda linha de users, apagada ou não; senão a exclusão reabriria o primeiro ADMIN
        ProblemaHttp.exige(outro, 403, "forbidden", Cadastros.ROTA);
    }

    @Test
    void deve_gerar_um_unico_admin_quando_20_cadastros_com_emails_diferentes_chegam_ao_mesmo_tempo_com_o_banco_vazio()
            throws Exception {
        for (int rodada = 1; rodada <= 5; rodada++) {
            // dado
            esvaziar();
            List<String> emails = new ArrayList<>();
            for (int i = 0; i < 20; i++) {
                emails.add(Cadastros.emailUnico());
            }

            // quando: a janela entre «não há usuário» e o commit é de milissegundos; o encontro a alarga para 600 ms, de
            // modo que duas transações no mesmo ponto sem proteção se encontram (EncontroNaTrilha)
            EncontroNaTrilha.armar(2, Duration.ofMillis(600));
            List<Integer> statuses;
            try {
                statuses = largarJuntas(emails);
            } finally {
                EncontroNaTrilha.desarmar();
            }

            // então (B9): exatamente um 201 e 19 vezes 403; nunca dois ADMIN, nunca 409 nem 500
            assertThat(statuses).as("rodada %d: %s", rodada, statuses).containsOnly(201, 403);
            assertThat(Collections.frequency(statuses, 201)).as("rodada %d: exatamente um 201", rodada).isEqualTo(1);
            assertThat(total("users")).isEqualTo(1);
            assertThat(jdbc.queryForObject("select count(*) from users where 'ADMIN' = any(roles)", Integer.class))
                    .as("rodada %d: ADMIN", rodada).isEqualTo(1);
            assertThat(total("consents")).isEqualTo(2);
        }
    }

    private List<Integer> largarJuntas(List<String> emails) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(emails.size());
        CountDownLatch pronto = new CountDownLatch(emails.size());
        CountDownLatch largada = new CountDownLatch(1);
        HttpClient cliente = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
        try {
            List<Future<Integer>> futuros = new ArrayList<>();
            for (String email : emails) {
                Callable<Integer> tarefa = () -> {
                    pronto.countDown();
                    largada.await();
                    return cliente.send(HttpRequest.newBuilder(URI.create("http://localhost:" + porta + Cadastros.ROTA))
                            .header("Content-Type", "application/json")
                            .POST(HttpRequest.BodyPublishers.ofString(Cadastros.json(Cadastros.corpo(email)))).build(),
                            HttpResponse.BodyHandlers.ofString()).statusCode();
                };
                futuros.add(pool.submit(tarefa));
            }
            assertThat(pronto.await(30, TimeUnit.SECONDS)).isTrue();
            largada.countDown();
            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> f : futuros) {
                statuses.add(f.get(120, TimeUnit.SECONDS));
            }
            return statuses;
        } finally {
            pool.shutdownNow();
        }
    }
}
