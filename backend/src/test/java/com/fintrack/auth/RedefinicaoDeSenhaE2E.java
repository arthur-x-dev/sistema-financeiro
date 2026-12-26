package com.fintrack.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.ApiClient;
import com.fintrack.testsupport.Awaits;
import com.fintrack.testsupport.CaixaDeEmail;
import com.fintrack.testsupport.CaixaDeEmail.Mensagem;
import com.fintrack.testsupport.Cadastros;
import com.fintrack.testsupport.E2ETest;
import com.fintrack.testsupport.ProblemaHttp;
import com.fintrack.testsupport.TestClock;
import io.restassured.response.Response;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * M-0011, esqueci minha senha de ponta a ponta: aplicação, Postgres, Redis e Mailpit reais, contra o contrato. O e-mail
 * sai fora da resposta, por isso o teste espera a mensagem chegar.
 */
@E2ETest
@ExtendWith(OutputCaptureExtension.class)
@Tag("seguranca")
@Tag("lgpd")
class RedefinicaoDeSenhaE2E {

    private static final String ESQUECI = "/api/v1/auth/password/forgot";
    private static final String REDEFINIR = "/api/v1/auth/password/reset";
    private static final String LOGIN = "/api/v1/auth/login";
    private static final String REFRESH = "/api/v1/auth/refresh";
    private static final String NOVA = "test-senha-nova-de-teste-123";

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TestClock relogio;

    private record Conta(UUID id, String email) {
    }

    private static Response postar(ApiClient api, String rota, Map<String, Object> corpo) {
        return api.requisicao().contentType("application/json").body(Cadastros.json(corpo)).post(rota);
    }

    private static Conta cadastrar(ApiClient api) {
        String email = Cadastros.emailUnico();
        Response r = postar(api, Cadastros.ROTA, Cadastros.corpo(email));
        assertThat(r.statusCode()).as(r.asString()).isEqualTo(201);
        return new Conta(UUID.fromString(r.jsonPath().getString("id")), email);
    }

    private static int login(ApiClient api, String email, String senha) {
        return postar(api, LOGIN, Map.of("email", email, "password", senha)).statusCode();
    }

    private static String sessao(ApiClient api, String email) {
        Response r = postar(api, LOGIN, Map.of("email", email, "password", Cadastros.SENHA));
        assertThat(r.statusCode()).as(r.asString()).isEqualTo(200);
        String cookie = r.header("Set-Cookie");
        return cookie.substring("fintrack_rt=".length(), cookie.indexOf(';'));
    }

    private static Response renovar(ApiClient api, String refresh) {
        return api.requisicao().header("Cookie", "fintrack_rt=" + refresh).post(REFRESH);
    }

    private static Response esqueci(ApiClient api, String email) {
        return postar(api, ESQUECI, Map.of("email", email));
    }

    private static String pedirToken(ApiClient api, String email) {
        int antes = CaixaDeEmail.para(email).size();
        assertThat(esqueci(api, email).statusCode()).isEqualTo(202);
        return CaixaDeEmail.aguardar(email, antes + 1).get(0).token();
    }

    private static Response redefinir(ApiClient api, String token, String senha) {
        return postar(api, REDEFINIR, Map.of("token", token, "password", senha));
    }

    private static void recusado(Response r) {
        ProblemaHttp.exige(r, 400, "validation", REDEFINIR);
        assertThat(ProblemaHttp.campos(r)).containsExactly("token");
    }

    private static byte[] sha256(String texto) throws Exception {
        return MessageDigest.getInstance("SHA-256").digest(texto.getBytes(StandardCharsets.UTF_8));
    }

    private int tokens(UUID usuario) {
        return jdbc.queryForObject("select count(*) from password_reset_tokens where user_id = ?", Integer.class,
                usuario);
    }

    private String hashDaSenha(UUID usuario) {
        return jdbc.queryForObject("select password_hash from users where id = ?", String.class, usuario);
    }

    @Test
    void deve_trocar_a_senha_e_encerrar_todas_as_sessoes_quando_o_link_do_email_e_usado(ApiClient api)
            throws Exception {
        // prova: o fluxo inteiro e a D8 · mata: guardar o token; não revogar; revogar as sessões de outra pessoa;
        // senha antiga viva; revoked_reason fora do CHECK
        Conta conta = cadastrar(api);
        Conta outra = cadastrar(api);
        String uma = sessao(api, conta.email());
        String duas = sessao(api, conta.email());
        String alheia = sessao(api, outra.email());
        long versao = jdbc.queryForObject("select version from users where id = ?", Long.class, conta.id());

        String token = pedirToken(api, conta.email());

        Mensagem m = CaixaDeEmail.para(conta.email()).get(0);
        assertThat(m.destinatarios()).containsExactly(conta.email());
        assertThat(m.base()).isEqualTo("http://localhost:8088");
        assertThat(m.remetente()).contains("@");
        assertThat(token).hasSize(43);
        Map<String, Object> linha = jdbc.queryForMap("select * from password_reset_tokens where user_id = ?",
                conta.id());
        assertThat((byte[]) linha.get("token_hash")).isEqualTo(sha256(token));
        assertThat(linha.get("used_at")).isNull();
        assertThat(jdbc.queryForObject("select count(*) from password_reset_tokens t where t::text like ?",
                Integer.class, "%" + token + "%")).isZero();

        Response r = redefinir(api, token, NOVA);

        assertThat(r.statusCode()).as(r.asString()).isEqualTo(204);
        assertThat(r.header("Set-Cookie")).isNull();
        assertThat(login(api, conta.email(), Cadastros.SENHA)).isEqualTo(401);
        assertThat(login(api, conta.email(), NOVA)).isEqualTo(200);
        assertThat(hashDaSenha(conta.id())).startsWith("$argon2id$");
        assertThat(jdbc.queryForObject("select version from users where id = ?", Long.class, conta.id()))
                .isGreaterThan(versao);
        ProblemaHttp.exige(renovar(api, uma), 401, "unauthenticated", REFRESH);
        ProblemaHttp.exige(renovar(api, duas), 401, "unauthenticated", REFRESH);
        assertThat(renovar(api, alheia).statusCode()).isEqualTo(200);
        assertThat(jdbc.queryForList("select distinct revoked_reason from refresh_tokens where user_id = ? "
                + "and used_at is null and revoked_at is not null", String.class, conta.id())).containsExactly("LOGOUT");
    }

    @ParameterizedTest
    @ValueSource(strings = {"status = 'LOCKED'", "status = 'PENDING_DELETION'", "deleted_at = created_at"})
    void deve_responder_igual_e_nao_enviar_nada_quando_o_usuario_nao_esta_ativo_ou_nao_existe(String mudanca,
            ApiClient api) {
        // prova: o 202 não revela nada; só a conta ativa recebe · mata: 404 ou corpo diferente; e-mail para conta
        // bloqueada; token para quem não existe
        Conta inativa = cadastrar(api);
        jdbc.update("update users set " + mudanca + " where id = ?", inativa.id());
        String ninguem = Cadastros.emailUnico();
        Conta ativa = cadastrar(api);

        Response semConta = esqueci(api, ninguem);
        Response naoAtiva = esqueci(api, inativa.email());
        Response comConta = esqueci(api, ativa.email());

        for (Response r : List.of(semConta, naoAtiva, comConta)) {
            assertThat(r.statusCode()).isEqualTo(202);
            assertThat(r.asString()).isEmpty();
            assertThat(r.headers().asList().stream().map(h -> h.getName().toLowerCase(Locale.ROOT)).toList())
                    .containsExactlyInAnyOrderElementsOf(comConta.headers().asList().stream()
                            .map(h -> h.getName().toLowerCase(Locale.ROOT)).toList());
        }
        CaixaDeEmail.aguardar(ativa.email(), 1);
        assertThat(CaixaDeEmail.para(ninguem)).isEmpty();
        assertThat(CaixaDeEmail.para(inativa.email())).isEmpty();
        assertThat(tokens(inativa.id())).isZero();
    }

    @Test
    void deve_enviar_ao_endereco_do_cadastro_quando_o_pedido_vem_em_outra_grafia(ApiClient api) {
        // prova: o citext acha a conta, e a mensagem vai ao endereço guardado, nunca ao digitado · mata: usar o texto
        // do pedido como destinatário (roubo de conta por caixa Unicode)
        Conta conta = cadastrar(api);

        assertThat(esqueci(api, conta.email().toUpperCase(Locale.ROOT)).statusCode()).isEqualTo(202);

        assertThat(CaixaDeEmail.aguardar(conta.email(), 1).get(0).destinatarios()).containsExactly(conta.email());
    }

    @Test
    void deve_montar_o_link_da_base_configurada_quando_o_pedido_traz_outro_host(ApiClient api) {
        // prova: envenenamento de link · mata: base tirada do Host, do Forwarded ou do Origin
        Conta conta = cadastrar(api);

        Response r = ApiClient.semContrato(api.porta()).requisicao().contentType("application/json")
                .header("Host", "mau.exemplo.com").header("X-Forwarded-Host", "mau.exemplo.com")
                .header("X-Forwarded-Proto", "https").header("Forwarded", "host=mau.exemplo.com")
                .body(Cadastros.json(Map.of("email", conta.email()))).post(ESQUECI);

        assertThat(r.statusCode()).isEqualTo(202);
        Mensagem m = CaixaDeEmail.aguardar(conta.email(), 1).get(0);
        assertThat(m.base()).isEqualTo("http://localhost:8088");
        assertThat(m.texto()).doesNotContain("mau.exemplo.com");
    }

    @Test
    void deve_valer_so_o_ultimo_link_quando_ha_um_novo_pedido(ApiClient api) {
        // prova: o pedido novo invalida o anterior · mata: dois links vivos
        Conta conta = cadastrar(api);
        String primeiro = pedirToken(api, conta.email());
        String segundo = pedirToken(api, conta.email());
        String antes = hashDaSenha(conta.id());

        recusado(redefinir(api, primeiro, NOVA));
        assertThat(hashDaSenha(conta.id())).isEqualTo(antes);
        assertThat(redefinir(api, segundo, NOVA).statusCode()).isEqualTo(204);
    }

    @Test
    void deve_recusar_o_token_quando_ele_ja_foi_usado(ApiClient api) {
        // prova: uso único · mata: não marcar used_at; marcar e não olhar
        Conta conta = cadastrar(api);
        String token = pedirToken(api, conta.email());
        assertThat(redefinir(api, token, NOVA).statusCode()).isEqualTo(204);
        String depois = hashDaSenha(conta.id());

        recusado(redefinir(api, token, "test-outra-senha-de-teste-9"));

        assertThat(hashDaSenha(conta.id())).isEqualTo(depois);
    }

    @Test
    void deve_valer_ate_os_30_minutos_e_nao_depois(ApiClient api) {
        // prova: validade pelo Clock · mata: sem validade; validade pelo now() do banco; outra duração
        Conta conta = cadastrar(api);
        String cedo = pedirToken(api, conta.email());
        relogio.avancar(Duration.ofMinutes(29));
        assertThat(redefinir(api, cedo, NOVA).statusCode()).isEqualTo(204);
        String tarde = pedirToken(api, conta.email());
        String antes = hashDaSenha(conta.id());
        relogio.avancar(Duration.ofMinutes(30));

        recusado(redefinir(api, tarde, "test-outra-senha-de-teste-9"));

        assertThat(hashDaSenha(conta.id())).isEqualTo(antes);
    }

    @ParameterizedTest
    @ValueSource(strings = {"test-token-que-nunca-existiu", "x", "%%%", "a.b.c"})
    void deve_recusar_sem_efeito_quando_o_token_nao_foi_emitido(String token, ApiClient api) {
        // prova: lixo é 400, nunca 500, e não toca conta nem trilha · mata: decodificar sem tratar
        String correlacao = UUID.randomUUID().toString();

        Response r = api.requisicao().contentType("application/json").header("X-Correlation-Id", correlacao)
                .body(Cadastros.json(Map.of("token", token, "password", NOVA))).post(REDEFINIR);

        recusado(r);
        assertThat(jdbc.queryForObject("select count(*) from audit_log where correlation_id = ?", Integer.class,
                correlacao)).isZero();
    }

    @Test
    void deve_recusar_sem_mexer_em_senha_nem_sessao_quando_a_conta_foi_bloqueada_depois_do_pedido(ApiClient api) {
        // prova: o link não destrava conta bloqueada · mata: trocar a senha sem olhar o status
        Conta conta = cadastrar(api);
        String refresh = sessao(api, conta.email());
        String token = pedirToken(api, conta.email());
        String antes = hashDaSenha(conta.id());
        jdbc.update("update users set status = 'LOCKED' where id = ?", conta.id());

        recusado(redefinir(api, token, NOVA));

        assertThat(hashDaSenha(conta.id())).isEqualTo(antes);
        assertThat(jdbc.queryForObject("select count(*) from refresh_tokens where user_id = ? and revoked_at is null",
                Integer.class, conta.id())).isEqualTo(1);
        assertThat(refresh).isNotBlank();
    }

    @Test
    void deve_liberar_o_bloqueio_do_login_quando_a_senha_e_redefinida(ApiClient api) {
        // prova: quem foi travado por tentativas alheias recupera o acesso · mata: não liberar o bloqueio da M-0010
        Conta conta = cadastrar(api);
        for (int i = 0; i < 5; i++) {
            assertThat(login(api, conta.email(), "test-senha-errada-12345")).isEqualTo(401);
        }
        assertThat(login(api, conta.email(), Cadastros.SENHA)).isEqualTo(429);

        assertThat(redefinir(api, pedirToken(api, conta.email()), NOVA).statusCode()).isEqualTo(204);

        assertThat(login(api, conta.email(), NOVA)).isEqualTo(200);
    }

    @Test
    void deve_responder_429_no_4o_pedido_do_mesmo_email_com_e_sem_conta(ApiClient api) {
        // prova: não se inunda a caixa de ninguém, e o 429 não revela a conta · mata: limite só para quem existe; corpo
        // ou espera diferentes; limite pela caixa
        Conta conta = cadastrar(api);
        String ninguem = Cadastros.emailUnico();
        for (int i = 0; i < 3; i++) {
            assertThat(esqueci(api, conta.email()).statusCode()).isEqualTo(202);
            assertThat(esqueci(api, ninguem).statusCode()).isEqualTo(202);
        }

        Response a = esqueci(api, conta.email().toUpperCase(Locale.ROOT));
        Response b = esqueci(api, ninguem);

        for (Response r : List.of(a, b)) {
            ProblemaHttp.exige(r, 429, "rate-limited", ESQUECI);
            assertThat(Integer.parseInt(r.header("Retry-After"))).isBetween(1, 1200);
        }
        Map<String, Object> corpoA = new HashMap<>(a.jsonPath().getMap("$"));
        Map<String, Object> corpoB = new HashMap<>(b.jsonPath().getMap("$"));
        corpoA.remove("correlationId");
        corpoB.remove("correlationId");
        assertThat(corpoB).isEqualTo(corpoA);
        assertThat(CaixaDeEmail.aguardar(conta.email(), 3)).hasSize(3);
    }

    @Test
    void deve_auditar_pedido_e_redefinicao_sem_token_hash_nem_email(ApiClient api) throws Exception {
        // prova: trilha com o correlationId do pedido, mesmo gravada fora da thread dele · mata: MDC perdido na tarefa;
        // não auditar; token, hash ou e-mail nos detalhes; auditar o e-mail que não existe
        Conta conta = cadastrar(api);
        String doPedido = UUID.randomUUID().toString();
        String daTroca = UUID.randomUUID().toString();
        String deNinguem = UUID.randomUUID().toString();

        api.requisicao().contentType("application/json").header("X-Correlation-Id", deNinguem)
                .body(Cadastros.json(Map.of("email", Cadastros.emailUnico()))).post(ESQUECI).then().statusCode(202);
        api.requisicao().contentType("application/json").header("X-Correlation-Id", doPedido)
                .body(Cadastros.json(Map.of("email", conta.email()))).post(ESQUECI).then().statusCode(202);
        String token = CaixaDeEmail.aguardar(conta.email(), 1).get(0).token();
        api.requisicao().contentType("application/json").header("X-Correlation-Id", daTroca)
                .body(Cadastros.json(Map.of("token", token, "password", NOVA))).post(REDEFINIR).then().statusCode(204);

        Awaits.PADRAO.until(() -> jdbc.queryForObject("select count(*) from audit_log where correlation_id = ?",
                Integer.class, doPedido) == 1);
        Map<String, Object> pedido = jdbc.queryForMap("select * from audit_log where correlation_id = ?", doPedido);
        assertThat(pedido.get("action")).isEqualTo("PASSWORD_RESET_REQUESTED");
        assertThat(pedido.get("entity_id")).isEqualTo(conta.id());
        assertThat(pedido.get("actor_user_id")).isNull();
        assertThat(pedido.get("ip_hash")).isNotNull();
        Map<String, Object> troca = jdbc.queryForMap("select * from audit_log where correlation_id = ?", daTroca);
        assertThat(troca.get("action")).isEqualTo("PASSWORD_RESET");
        assertThat(troca.get("entity_id")).isEqualTo(conta.id());
        assertThat(troca.get("actor_user_id")).isEqualTo(conta.id());
        assertThat(jdbc.queryForList("select a::text from audit_log a where correlation_id in (?, ?)", String.class,
                doPedido, daTroca)).allSatisfy(l -> assertThat(l).doesNotContain(token).doesNotContain(NOVA)
                        .doesNotContain(conta.email()).doesNotContain(HexFormat.of().formatHex(sha256(token))));
        assertThat(jdbc.queryForObject("select count(*) from audit_log where correlation_id = ?", Integer.class,
                deNinguem)).isZero();
    }

    @Test
    void deve_manter_token_email_e_senha_fora_do_log_quando_pede_e_redefine(ApiClient api, CapturedOutput saida) {
        // prova: nada sensível no log · mata: logar o comando, o corpo do e-mail ou o link; depuração do JavaMail
        Conta conta = cadastrar(api);
        String token = pedirToken(api, conta.email());
        assertThat(redefinir(api, token, NOVA).statusCode()).isEqualTo(204);
        recusado(redefinir(api, token, NOVA));

        assertThat(saida.getAll()).doesNotContain(token).doesNotContain(conta.email()).doesNotContain(NOVA);
    }
}
