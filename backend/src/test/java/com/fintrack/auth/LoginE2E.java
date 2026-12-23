package com.fintrack.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.ApiClient;
import com.fintrack.testsupport.Cadastros;
import com.fintrack.testsupport.ChaveJwtDeTeste;
import com.fintrack.testsupport.E2ETest;
import com.fintrack.testsupport.JwtForge;
import com.fintrack.testsupport.ProblemaHttp;
import com.fintrack.testsupport.TestClock;
import io.restassured.response.Response;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.LinkedHashMap;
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
 * M-0007, o login de ponta a ponta: aplicação real, Postgres real e o contrato {@code docs/artifacts/api.yml}. Prova o
 * que a regra promete: access ES256 no corpo, refresh só no cookie e só como SHA-256 no banco, recusa igual para quem
 * não existe, errou a senha, está bloqueado ou foi excluído, trilha que sobrevive à recusa e nada sensível no log.
 */
@E2ETest
@ExtendWith(OutputCaptureExtension.class)
@Tag("seguranca")
@Tag("lgpd")
class LoginE2E {

    private static final String ROTA = "/api/v1/auth/login";

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TestClock relogio;

    private static Map<String, Object> corpo(String email, String senha) {
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("email", email);
        c.put("password", senha);
        return c;
    }

    private static Response entrar(ApiClient api, String email, String senha) {
        return api.requisicao().contentType("application/json").body(Cadastros.json(corpo(email, senha))).post(ROTA);
    }

    private static UUID cadastrar(ApiClient api, String email) {
        Response r = api.requisicao().contentType("application/json").body(Cadastros.json(Cadastros.corpo(email)))
                .post(Cadastros.ROTA);
        assertThat(r.statusCode()).as(r.asString()).isEqualTo(201);
        return UUID.fromString(r.jsonPath().getString("id"));
    }

    private static String refreshDe(Response r) {
        String cookie = r.header("Set-Cookie");
        assertThat(cookie).startsWith("fintrack_rt=");
        return cookie.substring("fintrack_rt=".length(), cookie.indexOf(';'));
    }

    private static byte[] sha256(String texto) throws Exception {
        return MessageDigest.getInstance("SHA-256").digest(texto.getBytes(StandardCharsets.UTF_8));
    }

    private static Instant instante(Object valor) {
        return valor instanceof java.sql.Timestamp t ? t.toInstant() : ((OffsetDateTime) valor).toInstant();
    }

    private int refreshDoUsuario(UUID id) {
        return jdbc.queryForObject("select count(*) from refresh_tokens where user_id = ?", Integer.class, id);
    }

    @Test
    void deve_emitir_um_access_es256_verificavel_com_a_chave_publica_quando_o_cadastrado_entra(ApiClient api) {
        // prova: a chave da configuração assina; sub e papéis vêm do banco · mata: chave efêmera; sub trocado
        String email = Cadastros.emailUnico();
        UUID id = cadastrar(api, email);
        Instant antes = relogio.instant();

        Response r = entrar(api, email, Cadastros.SENHA);

        assertThat(r.statusCode()).as(r.asString()).isEqualTo(200);
        assertThat(r.header("Cache-Control")).containsIgnoringCase("no-store");
        assertThat(r.jsonPath().getMap("$").keySet())
                .containsExactlyInAnyOrder("accessToken", "tokenType", "expiresIn");
        assertThat(r.jsonPath().getInt("expiresIn")).isEqualTo(900);
        String jwt = r.jsonPath().getString("accessToken");
        assertThat(JwtForge.verificaEs256(ChaveJwtDeTeste.PAR, jwt)).isTrue();
        assertThat(ChaveJwtDeTeste.cabecalho(jwt).get("kid")).isEqualTo(ChaveJwtDeTeste.KID);
        Map<?, ?> claims = ChaveJwtDeTeste.claims(jwt);
        assertThat(claims.get("sub")).isEqualTo(id.toString());
        assertThat(claims.get("roles")).isEqualTo(List.of("USER"));
        long iat = ((Number) claims.get("iat")).longValue();
        assertThat(iat).isBetween(antes.getEpochSecond(), relogio.instant().getEpochSecond());
        assertThat(((Number) claims.get("exp")).longValue() - iat).isEqualTo(900);
    }

    @Test
    void deve_guardar_so_o_hash_do_refresh_com_familia_nova_e_14_dias_quando_entra(ApiClient api) throws Exception {
        // prova: o token não existe no banco; o que a M-0008 precisa · mata: gravar em claro; família reusada
        String email = Cadastros.emailUnico();
        UUID id = cadastrar(api, email);
        Instant antes = relogio.instant();

        Response a = entrar(api, email, Cadastros.SENHA);
        Response b = entrar(api, email, Cadastros.SENHA);

        Instant depois = relogio.instant();
        String refresh = refreshDe(a);
        assertThat(a.header("Set-Cookie")).contains("Max-Age=1209600", "Path=/api/v1/auth", "HttpOnly", "Secure",
                "SameSite=Strict");
        assertThat(a.asString()).doesNotContain(refresh);
        Map<String, Object> linha = jdbc.queryForMap("select * from refresh_tokens where token_hash = ?",
                (Object) sha256(refresh));
        assertThat(linha.get("user_id")).isEqualTo(id);
        assertThat(linha.get("parent_id")).isNull();
        assertThat(linha.get("used_at")).isNull();
        assertThat(linha.get("revoked_at")).isNull();
        assertThat(linha.get("revoked_reason")).isNull();
        Instant criado = instante(linha.get("created_at"));
        assertThat(criado).isAfter(antes).isBefore(depois);
        assertThat(Duration.between(criado, instante(linha.get("expires_at")))).isEqualTo(Duration.ofDays(14));
        assertThat(jdbc.queryForObject("select count(distinct family_id) from refresh_tokens where user_id = ?",
                Integer.class, id)).isEqualTo(2);
        assertThat(refreshDe(b)).isNotEqualTo(refresh);
        assertThat(jdbc.queryForObject("select count(*) from refresh_tokens t where t::text like ?", Integer.class,
                "%" + refresh + "%")).isZero();
    }

    @Test
    void deve_entrar_sem_olhar_a_caixa_quando_o_email_vem_em_maiusculas(ApiClient api) {
        // prova: a suíte roda em locale turco; o I não pode virar ı · mata: toLowerCase sem Locale.ROOT; comparação por texto
        String sufixo = UUID.randomUUID().toString();
        UUID id = cadastrar(api, "test-ines-" + sufixo + "@exemplo.com");

        Response r = entrar(api, "TEST-INES-" + sufixo.toUpperCase(Locale.ROOT) + "@EXEMPLO.COM", Cadastros.SENHA);

        assertThat(r.statusCode()).as(r.asString()).isEqualTo(200);
        assertThat(ChaveJwtDeTeste.claims(r.jsonPath().getString("accessToken")).get("sub")).isEqualTo(id.toString());
    }

    @Test
    void deve_entrar_quando_a_senha_do_cadastro_e_so_de_espacos(ApiClient api) {
        // prova: tudo que o cadastro aceita entra · mata: @NotBlank na senha do login; strip em qualquer camada
        String email = Cadastros.emailUnico();
        String senha = " ".repeat(12);
        api.requisicao().contentType("application/json")
                .body(Cadastros.json(Cadastros.corpoCom(email, "password", senha))).post(Cadastros.ROTA)
                .then().statusCode(201);

        Response r = entrar(api, email, senha);

        assertThat(r.statusCode()).as(r.asString()).isEqualTo(200);
    }

    @Test
    void deve_responder_400_sem_chegar_ao_banco_quando_o_email_traz_u0000(ApiClient api) {
        // prova: o Postgres não aceita U+0000 em texto; a rota é pública e não pode dar 500 · mata: LoginRequest sem @Email
        String correlacao = UUID.randomUUID().toString();

        // sem o validador de contrato: o pedido é inválido de propósito
        Response r = ApiClient.semContrato(api.porta()).requisicao().contentType("application/json")
                .header("X-Correlation-Id", correlacao)
                .body(Cadastros.json(corpo("test-ana\0@exemplo.com", Cadastros.SENHA))).post(ROTA);

        ProblemaHttp.exige(r, 400, "validation", ROTA);
        assertThat(ProblemaHttp.campos(r)).containsOnly("email");
        assertThat(jdbc.queryForObject("select count(*) from audit_log where correlation_id = ?", Integer.class,
                correlacao)).isZero();
    }

    private static Map<String, Object> semCorrelacao(Response r) {
        Map<String, Object> m = new HashMap<>(r.jsonPath().getMap("$"));
        assertThat(m.remove("correlationId")).isNotNull();
        return m;
    }

    @Test
    void deve_responder_o_mesmo_401_quando_o_email_nao_existe_e_quando_a_senha_esta_errada(ApiClient api) {
        // prova: anti-enumeração (ADR-0002 4.2) · mata: detail ou status diferente por caso
        String email = Cadastros.emailUnico();
        UUID id = cadastrar(api, email);

        Response senhaErrada = entrar(api, email, "test-senha-errada-12345");
        Response semUsuario = entrar(api, Cadastros.emailUnico(), Cadastros.SENHA);

        ProblemaHttp.exige(senhaErrada, 401, "unauthenticated", ROTA);
        ProblemaHttp.exige(semUsuario, 401, "unauthenticated", ROTA);
        assertThat(semCorrelacao(semUsuario)).isEqualTo(semCorrelacao(senhaErrada));
        assertThat(senhaErrada.header("Set-Cookie")).isNull();
        assertThat(semUsuario.header("Set-Cookie")).isNull();
        assertThat(refreshDoUsuario(id)).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"status = 'LOCKED'", "status = 'PENDING_DELETION'", "deleted_at = created_at"})
    void deve_responder_401_sem_abrir_sessao_quando_o_usuario_esta_bloqueado_ou_excluido(String mudanca,
            ApiClient api) {
        // prova: só usuário ativo e não apagado entra · mata: SQL sem deleted_at; status ignorado
        String email = Cadastros.emailUnico();
        UUID id = cadastrar(api, email);
        jdbc.update("update users set " + mudanca + " where id = ?", id);

        Response r = entrar(api, email, Cadastros.SENHA);

        ProblemaHttp.exige(r, 401, "unauthenticated", ROTA);
        assertThat(r.header("Set-Cookie")).isNull();
        assertThat(refreshDoUsuario(id)).isZero();
    }

    @Test
    void deve_auditar_o_login_que_vale_e_o_que_e_recusado_sem_dado_pessoal_quando_entra(ApiClient api) {
        // prova: a recusa deixa linha apesar do 401 (P3 da M-0005) · mata: auditoria dentro de transação desfeita
        String email = Cadastros.emailUnico();
        UUID id = cadastrar(api, email);
        String ok = UUID.randomUUID().toString();
        String recusa = UUID.randomUUID().toString();

        api.requisicao().contentType("application/json").header("X-Correlation-Id", ok)
                .body(Cadastros.json(corpo(email, Cadastros.SENHA))).post(ROTA).then().statusCode(200);
        api.requisicao().contentType("application/json").header("X-Correlation-Id", recusa)
                .body(Cadastros.json(corpo(email, "test-senha-errada-12345"))).post(ROTA).then().statusCode(401);

        Map<String, Object> boa = jdbc.queryForMap("select * from audit_log where correlation_id = ?", ok);
        assertThat(boa.get("action")).isEqualTo("LOGIN_SUCCEEDED");
        assertThat(boa.get("actor_user_id")).isEqualTo(id);
        assertThat(boa.get("entity_id")).isEqualTo(id);
        Map<String, Object> ruim = jdbc.queryForMap("select * from audit_log where correlation_id = ?", recusa);
        assertThat(ruim.get("action")).isEqualTo("LOGIN_FAILED");
        assertThat(ruim.get("actor_user_id")).isNull();
        assertThat(ruim.get("entity_id")).isNull();
        assertThat(ruim.get("ip_hash")).isNotNull();
        assertThat(jdbc.queryForList("select a::text from audit_log a where correlation_id in (?, ?)", String.class,
                ok, recusa)).allSatisfy(linha -> assertThat(linha).doesNotContain(email)
                        .doesNotContain(Cadastros.SENHA));
    }

    @Test
    void deve_manter_senha_tokens_e_email_fora_do_log_quando_entra_e_quando_e_recusado(ApiClient api,
            CapturedOutput saida) {
        // prova: nada sensível no log · mata: logar o pedido, o resultado ou o cookie
        String email = Cadastros.emailUnico();
        cadastrar(api, email);

        Response r = entrar(api, email, Cadastros.SENHA);
        entrar(api, email, "test-senha-errada-12345");

        assertThat(r.statusCode()).isEqualTo(200);
        assertThat(saida.getAll()).doesNotContain(Cadastros.SENHA).doesNotContain("test-senha-errada-12345")
                .doesNotContain(email).doesNotContain(r.jsonPath().getString("accessToken"))
                .doesNotContain(refreshDe(r));
    }
}
