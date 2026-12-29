package com.fintrack.users;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.ApiClient;
import com.fintrack.testsupport.Cadastros;
import com.fintrack.testsupport.E2ETest;
import com.fintrack.testsupport.ProblemaHttp;
import com.fintrack.testsupport.TestClock;
import com.fintrack.users.application.port.in.ProcessDataExports;
import com.fintrack.users.infrastructure.ExpurgoDeContas;
import io.restassured.response.Response;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * M-0015, a exclusão da conta de ponta a ponta (ADR-0002 B16): o pedido, a carência no {@link TestClock} e o expurgo. O
 * cron é «-» nos testes; quem expurga é o job, chamado aqui.
 */
@E2ETest
@Tag("seguranca")
@Tag("lgpd")
class LgpdExclusaoE2E {

    private static final String ROTA = "/api/v1/users/me";
    private static final String LOGIN = "/api/v1/auth/login";
    private static final Duration CARENCIA = Duration.ofDays(30);
    private static final List<String> TABELAS = List.of("consents", "refresh_tokens", "password_reset_tokens",
            "data_exports");

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    StringRedisTemplate redis;

    @Autowired
    TestClock relogio;

    @Autowired
    ProcessDataExports exportacoes;

    @Autowired
    ExpurgoDeContas job;

    private record Conta(UUID id, String email) {
    }

    private record Sessao(String access, String refresh) {
    }

    private static Response postar(ApiClient api, String rota, Map<String, Object> corpo) {
        return api.requisicao().contentType("application/json").body(Cadastros.json(corpo)).post(rota);
    }

    private static Conta cadastrar(ApiClient api, String email) {
        Response r = postar(api, Cadastros.ROTA, Cadastros.corpo(email));
        assertThat(r.statusCode()).as(r.asString()).isEqualTo(201);
        return new Conta(UUID.fromString(r.jsonPath().getString("id")), email);
    }

    private static Conta cadastrar(ApiClient api) {
        return cadastrar(api, Cadastros.emailUnico());
    }

    private static Response login(ApiClient api, String email, String senha) {
        return postar(api, LOGIN, Map.of("email", email, "password", senha));
    }

    private static Sessao sessao(ApiClient api, Conta conta) {
        Response r = login(api, conta.email(), Cadastros.SENHA);
        assertThat(r.statusCode()).as(r.asString()).isEqualTo(200);
        String cookie = r.header("Set-Cookie");
        return new Sessao(r.jsonPath().getString("accessToken"),
                cookie.substring("fintrack_rt=".length(), cookie.indexOf(';')));
    }

    private static Response excluir(ApiClient api, String access, String senha) {
        return api.requisicao().header("Authorization", "Bearer " + access).contentType("application/json")
                .body(Cadastros.json(Map.of("currentPassword", senha))).delete(ROTA);
    }

    private static void excluida(ApiClient api, Sessao s) {
        Response r = excluir(api, s.access(), Cadastros.SENHA);
        assertThat(r.statusCode()).as(r.asString()).isEqualTo(202);
    }

    private static Response eu(ApiClient api, String access) {
        return api.requisicao().header("Authorization", "Bearer " + access).get(ROTA);
    }

    private static Response renovar(ApiClient api, String refresh) {
        return api.requisicao().cookie("fintrack_rt", refresh).post("/api/v1/auth/refresh");
    }

    /** Uma linha em cada tabela da conta: sessão, consentimentos, link de redefinição e exportação pronta. */
    private Sessao comDados(ApiClient api, Conta conta) {
        Sessao s = sessao(api, conta);
        assertThat(api.requisicao().header("Authorization", "Bearer " + s.access()).contentType("application/json")
                .body(Cadastros.json(Map.of("currentPassword", Cadastros.SENHA)))
                .post(ROTA + "/data-exports").statusCode()).isEqualTo(202);
        exportacoes.process();
        jdbc.update("insert into password_reset_tokens (id, user_id, token_hash, expires_at) "
                + "values (?, ?, sha256(convert_to(?, 'UTF8')), '2030-01-01T00:00:00Z')", UUID.randomUUID(),
                conta.id(), "test-link-" + conta.id());
        return s;
    }

    private int linhas(String tabela, UUID usuario) {
        return jdbc.queryForObject("select count(*) from " + tabela + " where user_id = ?", Integer.class, usuario);
    }

    private int conta(UUID usuario) {
        return jdbc.queryForObject("select count(*) from users where id = ?", Integer.class, usuario);
    }

    private List<String> trilhaDe(UUID usuario) {
        return jdbc.queryForList("select row_to_json(a)::text from audit_log a where actor_user_id = ? or "
                + "(entity_type = 'user' and entity_id = ?) order by id", String.class, usuario, usuario);
    }

    /** As chaves do Redis que dependem do e-mail: bloqueio do login e cota do «esqueci» por e-mail. */
    private Set<String> chavesPorEmail() {
        Set<String> chaves = new HashSet<>(redis.keys("fintrack:bloqueio:*"));
        chaves.addAll(redis.keys("fintrack:limite:ESQUECI_POR_EMAIL:*"));
        return chaves;
    }

    /** Uma tentativa de login e um «esqueci» criam as duas chaves; devolve só as que nasceram aqui. */
    private Set<String> criarChaves(ApiClient api, String email) {
        Set<String> antes = chavesPorEmail();
        login(api, email, "test-senha-errada-de-teste-9");
        assertThat(postar(api, "/api/v1/auth/password/forgot", Map.of("email", email)).statusCode()).isEqualTo(202);
        Set<String> novas = chavesPorEmail();
        novas.removeAll(antes);
        assertThat(novas).as("chaves deste e-mail").hasSize(2);
        return novas;
    }

    @Test
    void deve_responder_202_marcar_a_conta_e_derrubar_todo_acesso_na_hora(ApiClient api) {
        // prova: PENDING_DELETION com deleted_at, sessões e links mortos, sem expurgo ainda · mata: só apagar o
        // access do pedido; sessões vivas; exportação guardada; expurgo imediato; rota sem efeito no banco
        Conta ana = cadastrar(api);
        Sessao s = comDados(api, ana);
        Sessao outra = sessao(api, ana);
        jdbc.update("insert into data_exports (id, user_id, status, requested_at) values (?, ?, 'PENDING', ?)",
                UUID.randomUUID(), ana.id(), java.sql.Timestamp.from(relogio.instant()));
        java.time.Instant antes = relogio.instant();

        Response r = excluir(api, s.access(), Cadastros.SENHA);

        assertThat(r.statusCode()).as(r.asString()).isEqualTo(202);
        assertThat(r.asString()).isEmpty();
        assertThat(r.header("Set-Cookie")).startsWith("fintrack_rt=;").contains("Max-Age=0");
        assertThat(jdbc.queryForObject("select status from users where id = ?", String.class, ana.id()))
                .isEqualTo("PENDING_DELETION");
        assertThat(jdbc.queryForObject("select deleted_at from users where id = ?", java.sql.Timestamp.class, ana.id())
                .toInstant()).isBetween(antes, relogio.instant());
        ProblemaHttp.exige(eu(api, s.access()), 401, "unauthenticated", ROTA);
        ProblemaHttp.exige(eu(api, outra.access()), 401, "unauthenticated", ROTA);
        assertThat(renovar(api, outra.refresh()).statusCode()).isEqualTo(401);
        assertThat(login(api, ana.email(), Cadastros.SENHA).statusCode()).isEqualTo(401);
        assertThat(jdbc.queryForObject("select count(*) from refresh_tokens where user_id = ? and revoked_at is null",
                Integer.class, ana.id())).isZero();
        assertThat(jdbc.queryForObject("select count(*) from password_reset_tokens where user_id = ? "
                + "and used_at is null", Integer.class, ana.id())).isZero();
        assertThat(linhas("data_exports", ana.id())).isZero();
        assertThat(linhas("consents", ana.id())).isEqualTo(2);
        assertThat(jdbc.queryForList("select action from audit_log where actor_user_id = ? and ip_hash is not null "
                + "and action like 'ACCOUNT%'", String.class, ana.id()))
                .containsExactly("ACCOUNT_DELETION_REQUESTED");
    }

    @Test
    void deve_manter_a_conta_com_senha_errada_e_bloquear_sem_bloquear_o_login(ApiClient api) {
        // prova: access token roubado não apaga a conta · mata: senha ignorada; sem limite; contagem junto com a do login
        Conta ana = cadastrar(api);
        Sessao s = sessao(api, ana);

        for (int i = 0; i < 5; i++) {
            Response r = excluir(api, s.access(), "test-senha-errada-de-teste-9");
            ProblemaHttp.exige(r, 400, "validation", ROTA);
            assertThat(ProblemaHttp.campos(r)).isEqualTo(List.of("currentPassword"));
        }
        Response bloqueado = excluir(api, s.access(), Cadastros.SENHA);

        ProblemaHttp.exige(bloqueado, 429, "rate-limited", ROTA);
        assertThat(bloqueado.header("Retry-After")).isNotBlank();
        assertThat(eu(api, s.access()).statusCode()).isEqualTo(200);
        assertThat(login(api, ana.email(), Cadastros.SENHA).statusCode()).isEqualTo(200);
        assertThat(jdbc.queryForList("select action from audit_log where actor_user_id = ? and action like "
                + "'ACCOUNT%' order by id", String.class, ana.id()))
                .containsOnly("ACCOUNT_DELETION_FAILED", "ACCOUNT_DELETION_BLOCKED").hasSize(6);
    }

    @Test
    void deve_expurgar_so_depois_da_carencia_deixando_a_trilha_sem_dado_pessoal(ApiClient api) {
        // prova: B16 pela API · mata: expurgo antes do prazo; tabela esquecida; chave do Redis mantida; trilha apagada ou
        // alterada; e-mail, nome ou IP em claro na trilha; levar a conta ou as chaves de outro
        Conta ana = cadastrar(api);
        Conta bia = cadastrar(api);
        comDados(api, bia);
        excluida(api, comDados(api, ana));
        Set<String> daBia = criarChaves(api, bia.email());
        Set<String> daAna = criarChaves(api, ana.email());
        List<String> trilhaAntes = trilhaDe(ana.id());
        assertThat(trilhaAntes).isNotEmpty();

        relogio.avancar(CARENCIA.minusMinutes(1));
        job.expurgar();

        assertThat(conta(ana.id())).as("um minuto antes do prazo").isEqualTo(1);
        assertThat(linhas("consents", ana.id())).isEqualTo(2);
        assertThat(chavesPorEmail()).containsAll(daAna);

        relogio.avancar(Duration.ofMinutes(2));
        job.expurgar();

        assertThat(conta(ana.id())).isZero();
        TABELAS.forEach(t -> assertThat(linhas(t, ana.id())).as(t).isZero());
        assertThat(chavesPorEmail()).doesNotContainAnyElementsOf(daAna).containsAll(daBia);
        assertThat(conta(bia.id())).isEqualTo(1);
        TABELAS.forEach(t -> assertThat(linhas(t, bia.id())).as("de outra conta: " + t).isPositive());
        List<String> trilhaDepois = trilhaDe(ana.id());
        assertThat(trilhaDepois).startsWith(trilhaAntes.toArray(String[]::new)).hasSize(trilhaAntes.size() + 1);
        assertThat(trilhaDepois.get(trilhaDepois.size() - 1)).contains("\"action\":\"ACCOUNT_PURGED\"")
                .contains("\"actor_user_id\":null", "\"ip_hash\":null");
        assertThat(String.join("\n", trilhaDepois)).doesNotContain(ana.email(), "Teste Ana", "127.0.0.1", "$argon2");
    }

    @Test
    void deve_deixar_recadastrar_na_carencia_sem_o_expurgo_antigo_tocar_na_conta_nova(ApiClient api) {
        // prova: e-mail livre na carência e chaves da conta nova preservadas · mata: recadastro recusado; esquecer as
        // chaves do e-mail mesmo com outra conta; apagar por e-mail em vez de por id
        Conta antiga = cadastrar(api);
        excluida(api, sessao(api, antiga));
        Conta nova = cadastrar(api, antiga.email());
        comDados(api, nova);
        Set<String> daNova = criarChaves(api, nova.email());

        relogio.avancar(CARENCIA.plusMinutes(1));
        job.expurgar();

        assertThat(conta(antiga.id())).isZero();
        assertThat(conta(nova.id())).isEqualTo(1);
        TABELAS.forEach(t -> assertThat(linhas(t, nova.id())).as(t).isPositive());
        assertThat(chavesPorEmail()).containsAll(daNova);
        assertThat(login(api, nova.email(), Cadastros.SENHA).statusCode()).isEqualTo(200);
    }

    @Test
    void deve_manter_inteira_a_conta_cujo_expurgo_falha_e_expurgar_as_outras(ApiClient api) {
        // prova: tudo ou nada por conta, sem travar a fila · mata: auth apagando em transação própria (os tokens somem e a
        // conta fica); um erro que para o lote
        Conta ana = cadastrar(api);
        excluida(api, comDados(api, ana));
        Conta bia = cadastrar(api);
        excluida(api, comDados(api, bia));
        String nome = "test_recusa_" + UUID.randomUUID().toString().replace("-", "");
        relogio.avancar(CARENCIA.plusMinutes(1));
        jdbc.execute("create function " + nome + "() returns trigger language plpgsql as "
                + "'begin raise exception ''test-recusa''; end'");
        try {
            jdbc.execute("create trigger " + nome + " before delete on users for each row when (old.id = '"
                    + ana.id() + "') execute function " + nome + "()");

            job.expurgar();
        } finally {
            jdbc.execute("drop function " + nome + "() cascade");
        }

        assertThat(conta(ana.id())).isEqualTo(1);
        assertThat(linhas("consents", ana.id())).isEqualTo(2);
        assertThat(linhas("refresh_tokens", ana.id())).isPositive();
        assertThat(linhas("password_reset_tokens", ana.id())).isPositive();
        assertThat(trilhaDe(ana.id())).noneMatch(l -> l.contains("ACCOUNT_PURGED"));
        assertThat(conta(bia.id())).isZero();

        job.expurgar();

        assertThat(conta(ana.id())).as("na rodada seguinte").isZero();
    }
}
