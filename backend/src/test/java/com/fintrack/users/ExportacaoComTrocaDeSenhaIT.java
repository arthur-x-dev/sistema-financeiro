package com.fintrack.users;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.Awaits;
import com.fintrack.testsupport.BancoProprio;
import com.fintrack.testsupport.Cadastros;
import com.fintrack.testsupport.ChavesDeTeste;
import com.fintrack.testsupport.RelogioDeTeste;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * M-0034, B9: o pedido de exportação contra a troca e a redefinição de senha em curso. Cada caso prende o primeiro pedido
 * antes do commit, por um gatilho de teste num banco próprio, e só então dispara o segundo.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"management.server.port=0", ChavesDeTeste.PROPRIEDADE_AUDITORIA_IP_HMAC, "fintrack.signup.mode=OPEN"})
@ActiveProfiles("test")
@Import(RelogioDeTeste.class)
// justificativa (ADR-0002 seção 7): banco próprio; em cache, o pool dele soma ao dos outros
@DirtiesContext
@Tag("concorrencia")
@Tag("seguranca")
class ExportacaoComTrocaDeSenhaIT {

    private static final int TRAVA_DO_TESTE = 880_034;
    private static final String ANTES_DE_GRAVAR_USUARIO = "before update on users for each row";
    private static final String ANTES_DE_GRAVAR_PEDIDO = "before insert on data_exports for each row";

    private static PGSimpleDataSource banco;

    @DynamicPropertySource
    static void bancoProprio(DynamicPropertyRegistry registro) {
        banco = BancoProprio.registrar(registro);
    }

    @Value("${local.server.port}")
    int porta;

    private final HttpClient cliente = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

    private record Conta(String email, String access, String refresh) {
    }

    private HttpResponse<String> pedir(String metodo, String rota, String corpo, String access, String refresh)
            throws Exception {
        HttpRequest.Builder pedido = HttpRequest.newBuilder(URI.create("http://localhost:" + porta + rota))
                .method(metodo, corpo == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(corpo));
        if (corpo != null) {
            pedido.header("Content-Type", "application/json");
        }
        if (access != null) {
            pedido.header("Authorization", "Bearer " + access);
        }
        if (refresh != null) {
            pedido.header("Cookie", "fintrack_rt=" + refresh);
        }
        return cliente.send(pedido.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> login(String email) throws Exception {
        return pedir("POST", "/api/v1/auth/login",
                Cadastros.json(Map.of("email", email, "password", Cadastros.SENHA)), null, null);
    }

    private HttpResponse<String> exportar(Conta conta) throws Exception {
        return pedir("POST", "/api/v1/users/me/data-exports",
                Cadastros.json(Map.of("currentPassword", Cadastros.SENHA)), conta.access(), null);
    }

    private HttpResponse<String> trocar(Conta conta, String nova) throws Exception {
        return pedir("PUT", "/api/v1/users/me/password",
                Cadastros.json(Map.of("currentPassword", Cadastros.SENHA, "newPassword", nova)), conta.access(), null);
    }

    private int pedidos(String email) {
        return new JdbcTemplate(banco).queryForObject("select count(*) from data_exports d join users u "
                + "on u.id = d.user_id where u.email = ?::citext", Integer.class, email);
    }

    private void semPedido(HttpResponse<String> exportacao, String email) {
        assertThat(exportacao.statusCode()).as(exportacao.body()).isEqualTo(400);
        assertThat(exportacao.body()).contains("urn:fintrack:problem:validation", "\"field\":\"currentPassword\"");
        assertThat(pedidos(email)).isZero();
        assertThat(new JdbcTemplate(banco).queryForObject("select count(*) from audit_log a join users u "
                + "on u.id = a.actor_user_id where u.email = ?::citext and a.action = 'DATA_EXPORT_REQUESTED'",
                Integer.class, email)).isZero();
    }

    @Test
    void deve_recusar_o_export_com_a_senha_antiga_quando_a_redefinicao_estava_no_meio() throws Exception {
        // prova: quem redefine a senha não tem os dados pedidos por quem tinha a antiga · mata: não reconferir a senha
        Conta conta = conta();
        String token = "test-link-" + UUID.randomUUID();
        new JdbcTemplate(banco).update("insert into password_reset_tokens (id, user_id, token_hash, expires_at) "
                + "select ?, id, sha256(convert_to(?, 'UTF8')), '2030-01-01T00:00:00Z' from users "
                + "where email = ?::citext", UUID.randomUUID(), token, conta.email());

        List<HttpResponse<String>> r = juntos(ANTES_DE_GRAVAR_USUARIO,
                () -> pedir("POST", "/api/v1/auth/password/reset", Cadastros.json(Map.of("token", token,
                        "password", "test-senha-nova-da-redefinicao-1")), null, null),
                () -> exportar(conta));

        assertThat(r.get(0).statusCode()).as(r.get(0).body()).isEqualTo(204);
        semPedido(r.get(1), conta.email());
    }

    @Test
    void deve_recusar_o_export_com_a_senha_antiga_quando_a_troca_estava_no_meio() throws Exception {
        // prova: a troca em curso vale mais que a senha conferida antes dela · mata: reconferir sem travar a linha (lê a
        // senha velha, ainda confirmada, e grava o pedido)
        Conta conta = conta();

        List<HttpResponse<String>> r = juntos(ANTES_DE_GRAVAR_USUARIO,
                () -> trocar(conta, "test-senha-nova-da-troca-1234"), () -> exportar(conta));

        assertThat(r.get(0).statusCode()).as(r.get(0).body()).isEqualTo(200);
        semPedido(r.get(1), conta.email());
    }

    @Test
    void deve_fazer_a_troca_esperar_o_pedido_que_ja_conferiu_a_senha() throws Exception {
        // prova: a linha fica travada da reconferência ao commit · mata: reconferir sem FOR SHARE (a troca confirma no
        // meio e o pedido sai com a senha antiga depois dela); travar numa transação separada
        Conta conta = conta();
        String nova = "test-senha-nova-da-troca-5678";

        List<HttpResponse<String>> r = juntos(ANTES_DE_GRAVAR_PEDIDO, () -> exportar(conta),
                () -> trocar(conta, nova), () -> assertThat(loginCom(conta.email(), nova))
                        .as("a troca não confirma enquanto o pedido está aberto").isEqualTo(401));

        assertThat(r.get(0).statusCode()).as(r.get(0).body()).isEqualTo(202);
        assertThat(r.get(1).statusCode()).as(r.get(1).body()).isEqualTo(200);
        assertThat(pedidos(conta.email())).isEqualTo(1);
    }

    @Test
    void deve_fazer_a_exclusao_esperar_o_pedido_aberto_e_nao_deixar_export_na_conta_excluida() throws Exception {
        // prova: pedido e exclusão juntos não dão impasse nem deixam export para trás · mata: travar numa transação
        // separada (a exclusão confirma no meio e o pedido é gravado depois de ela apagar os exports)
        Conta conta = conta();

        List<HttpResponse<String>> r = juntos(ANTES_DE_GRAVAR_PEDIDO, () -> exportar(conta),
                () -> pedir("DELETE", "/api/v1/users/me",
                        Cadastros.json(Map.of("currentPassword", Cadastros.SENHA)), conta.access(), null),
                () -> assertThat(loginCom(conta.email(), Cadastros.SENHA))
                        .as("a exclusão não confirma enquanto o pedido está aberto").isEqualTo(200));

        assertThat(r.get(0).statusCode()).as(r.get(0).body()).isEqualTo(202);
        assertThat(r.get(1).statusCode()).as(r.get(1).body()).isEqualTo(202);
        assertThat(pedidos(conta.email())).isZero();
    }

    private interface Sonda {
        void conferir() throws Exception;
    }

    private int loginCom(String email, String senha) throws Exception {
        return pedir("POST", "/api/v1/auth/login", Cadastros.json(Map.of("email", email, "password", senha)), null,
                null).statusCode();
    }

    private List<HttpResponse<String>> juntos(String gatilho, Callable<HttpResponse<String>> primeiro,
            Callable<HttpResponse<String>> segundo) throws Exception {
        return juntos(gatilho, primeiro, segundo, () -> {
        });
    }

    private static String refreshDe(HttpResponse<String> r) {
        String cookie = r.headers().firstValue("Set-Cookie").orElseThrow();
        return cookie.substring("fintrack_rt=".length(), cookie.indexOf(';'));
    }

    private Conta conta() throws Exception {
        String email = Cadastros.emailUnico();
        assertThat(pedir("POST", Cadastros.ROTA, Cadastros.json(Cadastros.corpo(email)), null, null).statusCode())
                .isEqualTo(201);
        HttpResponse<String> r = login(email);
        return new Conta(email, r.body().split("\"accessToken\":\"")[1].split("\"")[0], refreshDe(r));
    }

    private static void sql(Connection c, String comando) throws SQLException {
        try (Statement s = c.createStatement()) {
            s.execute(comando);
        }
    }

    private int esperandoTrava() {
        return new JdbcTemplate(banco).queryForObject("select count(*) from pg_stat_activity "
                + "where datname = current_database() and wait_event_type = 'Lock'", Integer.class);
    }

    /** Dispara {@code primeiro}, preso no gatilho; depois {@code segundo}, até ele também travar; e solta os dois. */
    private List<HttpResponse<String>> juntos(String gatilho, Callable<HttpResponse<String>> primeiro,
            Callable<HttpResponse<String>> segundo, Sonda comOsDoisDentro) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try (Connection trava = banco.getConnection()) {
            String tabela = gatilho.contains(" on users ") ? "users" : "data_exports";
            sql(trava, "create or replace function test_segura() returns trigger language plpgsql as "
                    + "$f$ begin perform pg_advisory_xact_lock(" + TRAVA_DO_TESTE + "); return new; end $f$");
            sql(trava, "create or replace trigger test_segura " + gatilho + " execute function test_segura()");
            sql(trava, "select pg_advisory_lock(" + TRAVA_DO_TESTE + ")");
            try {
                Future<HttpResponse<String>> a = pool.submit(primeiro);
                Awaits.PADRAO.until(() -> a.isDone() || esperandoTrava() >= 1);
                assertThat(a.isDone()).as("o primeiro para no gatilho").isFalse();
                Future<HttpResponse<String>> b = pool.submit(segundo);
                Awaits.PADRAO.until(() -> b.isDone() || esperandoTrava() >= 2);
                comOsDoisDentro.conferir();
                sql(trava, "select pg_advisory_unlock(" + TRAVA_DO_TESTE + ")");
                return List.of(a.get(30, TimeUnit.SECONDS), b.get(30, TimeUnit.SECONDS));
            } finally {
                sql(trava, "select pg_advisory_unlock_all()");
                sql(trava, "drop trigger test_segura on " + tabela);
            }
        } finally {
            pool.shutdownNow();
        }
    }
}
