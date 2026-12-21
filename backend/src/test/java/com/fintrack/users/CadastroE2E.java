package com.fintrack.users;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.ApiClient;
import com.fintrack.testsupport.Cadastros;
import com.fintrack.testsupport.ChavesDeTeste;
import com.fintrack.testsupport.E2ETest;
import com.fintrack.testsupport.ProblemaHttp;
import com.fintrack.testsupport.TestClock;
import com.fintrack.testsupport.UserRegisteredCapturado;
import com.fintrack.users.infrastructure.Argon2PasswordHasher;
import io.restassured.response.Response;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

/**
 * M-0006, o cadastro de ponta a ponta contra a aplicação real, o Postgres real e o contrato {@code docs/artifacts/api.yml}
 * (cada resposta é validada contra ele). Modo {@code OPEN} (o do perfil test), banco compartilhado: todo e-mail é único.
 * Prova o que a regra promete (decisões D1, D2 e D3 do Arthur, ADR-0001 seções 1, 2 e 3, ADR-0002 4.2): usuário com hash
 * Argon2id e nada de senha em lugar nenhum, dois consentimentos com a versão da política da CONFIGURAÇÃO, e-mail
 * repetido é 409, trilha de auditoria sem dado pessoal e IP só como HMAC, {@code UserRegistered} só depois do commit.
 */
@E2ETest
@Import(UserRegisteredCapturado.class)
@TestPropertySource(properties = Cadastros.PROPRIEDADE_VERSAO_DA_POLITICA)
@ExtendWith(OutputCaptureExtension.class)
@Tag("seguranca")
@Tag("lgpd")
class CadastroE2E {

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TestClock relogio;

    @Autowired
    UserRegisteredCapturado eventos;

    private static Response cadastrar(ApiClient api, Map<String, Object> corpo) {
        return api.requisicao().contentType("application/json").body(Cadastros.json(corpo)).post(Cadastros.ROTA);
    }

    /**
     * O pedido INVÁLIDO vai por um cliente sem o filtro do contrato: o validador do OpenAPI recusa, no próprio cliente, o
     * corpo que o servidor também deve recusar (e-mail malformado, senha curta, campo desconhecido, tipo de mídia); o que
     * se mede aqui é o servidor.
     */
    private static Response cadastrarForaDoContrato(ApiClient api, Map<String, Object> corpo) {
        return ApiClient.semContrato(api.porta()).requisicao().contentType("application/json")
                .body(Cadastros.json(corpo)).post(Cadastros.ROTA);
    }

    private static Instant instante(Object valor) {
        return valor instanceof java.sql.Timestamp t ? t.toInstant() : ((OffsetDateTime) valor).toInstant();
    }

    private static byte[] hmac(String ip) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(ChavesDeTeste.AUDITORIA_IP_HMAC.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return mac.doFinal(ip.getBytes(StandardCharsets.UTF_8));
    }

    private int usuariosCom(String email) {
        return jdbc.queryForObject("select count(*) from users where email::text = ?", Integer.class, email);
    }

    private int totalDe(String tabela) {
        return jdbc.queryForObject("select count(*) from " + tabela, Integer.class);
    }

    private int auditoriasDeCadastro() {
        return jdbc.queryForObject("select count(*) from audit_log where action = 'USER_REGISTERED'", Integer.class);
    }

    // ---- o caminho feliz --------------------------------------------------------------------------------------

    @Test
    void deve_responder_201_com_o_usuario_e_sem_nenhum_segredo_quando_o_cadastro_e_valido(ApiClient api) {
        // dado
        String email = Cadastros.emailUnico();

        // quando
        Response r = cadastrar(api, Cadastros.corpo(email));

        // então
        assertThat(r.statusCode()).as(r.asString()).isEqualTo(201);
        assertThat(r.contentType()).startsWith("application/json");
        assertThat(r.jsonPath().getMap("$").keySet()).containsExactlyInAnyOrder("id", "email", "displayName", "roles");
        UUID id = UUID.fromString(r.jsonPath().getString("id"));
        assertThat(id.version()).as("UUID v7 (ADR-0001 seção 1)").isEqualTo(7);
        assertThat(r.jsonPath().getString("email")).isEqualTo(email);
        assertThat(r.jsonPath().getString("displayName")).isEqualTo("Teste Ana");
        assertThat(r.jsonPath().getList("roles", String.class)).containsExactly("USER");
        assertThat(r.asString()).doesNotContain(Cadastros.SENHA).doesNotContainIgnoringCase("argon2")
                .doesNotContainIgnoringCase("password");
        assertThat(r.header("Cache-Control")).containsIgnoringCase("no-store");
        assertThat(r.header("X-Correlation-Id")).isNotBlank();
    }

    @Test
    void deve_gravar_o_usuario_com_hash_argon2id_e_os_padroes_do_adr_quando_cadastra(ApiClient api) {
        // dado
        String email = Cadastros.emailUnico();
        Instant antes = relogio.instant();

        // quando
        Response r = cadastrar(api, Cadastros.corpo(email));

        // então
        Instant depois = relogio.instant();
        assertThat(r.statusCode()).isEqualTo(201);
        UUID id = UUID.fromString(r.jsonPath().getString("id"));
        Map<String, Object> u = jdbc.queryForMap("select u.*, u.email::text as email_texto from users u where id = ?", id);
        assertThat(u.get("email_texto")).isEqualTo(email);
        String hash = (String) u.get("password_hash");
        assertThat(hash).matches("^\\$argon2id\\$v=19\\$m=19456,t=2,p=1\\$[A-Za-z0-9+/]{22}\\$[A-Za-z0-9+/]{43}$");
        assertThat(hash).doesNotContain(Cadastros.SENHA);
        assertThat(new Argon2PasswordHasher().matches(Cadastros.SENHA, hash)).isTrue();
        assertThat(jdbc.queryForObject("select array_to_string(roles, ',') from users where id = ?", String.class, id))
                .isEqualTo("USER");
        assertThat(u.get("display_name")).isEqualTo("Teste Ana");
        assertThat(u.get("status")).isEqualTo("ACTIVE");
        assertThat(u.get("locale")).isEqualTo("pt-BR");
        assertThat(u.get("timezone")).isEqualTo("America/Sao_Paulo");
        assertThat(u.get("email_verified_at")).isNull();
        assertThat(u.get("deleted_at")).isNull();
        assertThat(u.get("created_by")).as("nulo = sistema/integração (ADR-0001 seção 3)").isNull();
        assertThat(((Number) u.get("version")).longValue()).isZero();
        for (String coluna : List.of("created_at", "updated_at")) {
            Instant quando = instante(u.get(coluna));
            assertThat(quando).as(coluna + " vem do Clock da aplicação").isAfter(antes).isBefore(depois);
        }
    }

    @Test
    void deve_gravar_hashes_diferentes_quando_dois_usuarios_usam_a_mesma_senha(ApiClient api) {
        // quando
        UUID a = UUID.fromString(cadastrar(api, Cadastros.corpo(Cadastros.emailUnico())).jsonPath().getString("id"));
        UUID b = UUID.fromString(cadastrar(api, Cadastros.corpo(Cadastros.emailUnico())).jsonPath().getString("id"));

        // então: sal novo por usuário
        String hashA = jdbc.queryForObject("select password_hash from users where id = ?", String.class, a);
        String hashB = jdbc.queryForObject("select password_hash from users where id = ?", String.class, b);
        assertThat(hashA).isNotEqualTo(hashB);
    }

    @Test
    void deve_gravar_os_dois_consentimentos_com_a_versao_da_configuracao_quando_cadastra(ApiClient api) {
        // dado
        Instant antes = relogio.instant();

        // quando
        UUID id = UUID.fromString(cadastrar(api, Cadastros.corpo(Cadastros.emailUnico())).jsonPath().getString("id"));

        // então: TERMS e DATA_PROCESSING, a versão é a da propriedade (nunca um literal do código)
        Instant depois = relogio.instant();
        List<Map<String, Object>> linhas = jdbc.queryForList("select * from consents where user_id = ?", id);
        assertThat(linhas).hasSize(2);
        assertThat(linhas).extracting(l -> l.get("purpose")).containsExactlyInAnyOrder("TERMS", "DATA_PROCESSING");
        assertThat(linhas).extracting(l -> l.get("policy_version")).containsOnly(Cadastros.VERSAO_DA_POLITICA);
        assertThat(linhas).extracting(l -> l.get("revoked_at")).containsOnlyNulls();
        assertThat(linhas).allSatisfy(l -> {
            Instant concedido = instante(l.get("granted_at"));
            assertThat(concedido).isAfter(antes).isBefore(depois);
            assertThat(l.get("created_at")).isNotNull();
            assertThat(l.get("updated_at")).isNotNull();
            assertThat(((Number) l.get("version")).longValue()).isZero();
        });
    }

    @Test
    void deve_gravar_o_email_em_minusculas_sem_depender_do_locale_quando_o_email_vem_em_maiusculas(ApiClient api) {
        // dado: a suíte roda com user.language=tr; toLowerCase() sem Locale.ROOT transforma "I" em "ı" (sem ponto)
        String sufixo = UUID.randomUUID().toString();
        String enviado = "TEST-INES-" + sufixo.toUpperCase(Locale.ROOT) + "@EXEMPLO.COM";
        String esperado = "test-ines-" + sufixo.toLowerCase(Locale.ROOT) + "@exemplo.com";

        // quando
        Response r = cadastrar(api, Cadastros.corpo(enviado));

        // então
        assertThat(r.statusCode()).as(r.asString()).isEqualTo(201);
        assertThat(r.jsonPath().getString("email")).isEqualTo(esperado);
        assertThat(jdbc.queryForObject("select email::text from users where id = ?::uuid", String.class,
                r.jsonPath().getString("id"))).isEqualTo(esperado);
    }

    // ---- e-mail repetido (D2): 409 conflict --------------------------------------------------------------------

    static Stream<Arguments> variacoesDoMesmoEmail() {
        return Stream.of(
                Arguments.of("o mesmo texto", (java.util.function.UnaryOperator<String>) e -> e),
                Arguments.of("em maiúsculas", (java.util.function.UnaryOperator<String>) e -> e.toUpperCase(Locale.ROOT)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("variacoesDoMesmoEmail")
    void deve_responder_409_conflict_e_nada_gravar_quando_o_email_ja_esta_cadastrado(String caso,
            java.util.function.UnaryOperator<String> variacao, ApiClient api) {
        // dado
        String email = Cadastros.emailUnico();
        UUID primeiro = UUID.fromString(cadastrar(api, Cadastros.corpo(email)).jsonPath().getString("id"));
        int auditorias = auditoriasDeCadastro();
        int eventosAntes = eventos.entregas().size();
        int consentimentos = totalDe("consents");

        // quando
        Response r = cadastrar(api, Cadastros.corpo(variacao.apply(email)));

        // então: 409 do catálogo, sem repetir o e-mail nem o id do dono; nenhuma linha, auditoria ou evento a mais
        ProblemaHttp.exige(r, 409, "conflict", Cadastros.ROTA);
        assertThat(r.asString()).doesNotContainIgnoringCase(email).doesNotContain(primeiro.toString());
        assertThat(usuariosCom(email)).isEqualTo(1);
        assertThat(totalDe("consents")).isEqualTo(consentimentos);
        assertThat(auditoriasDeCadastro()).isEqualTo(auditorias);
        assertThat(eventos.entregas()).hasSize(eventosAntes);
    }

    @Test
    void deve_permitir_novo_cadastro_do_email_quando_o_dono_dele_foi_apagado_de_forma_logica(ApiClient api) {
        // dado: a unicidade é "onde deleted_at IS NULL" (ADR-0001 seção 3)
        String email = Cadastros.emailUnico();
        UUID antigo = UUID.fromString(cadastrar(api, Cadastros.corpo(email)).jsonPath().getString("id"));
        jdbc.update("update users set deleted_at = ? where id = ?", relogio.instant().atOffset(java.time.ZoneOffset.UTC), antigo);

        // quando
        Response r = cadastrar(api, Cadastros.corpo(email));

        // então
        assertThat(r.statusCode()).as(r.asString()).isEqualTo(201);
        assertThat(r.jsonPath().getString("id")).isNotEqualTo(antigo.toString());
    }

    // ---- validação: nada é gravado -----------------------------------------------------------------------------

    static Stream<Arguments> corposInvalidos() {
        String email = "test-invalido@exemplo.com";
        return Stream.of(
                Arguments.of("e-mail inválido", Cadastros.corpoCom(email, "email", "test-sem-arroba"), "email"),
                Arguments.of("senha curta", Cadastros.corpoCom(email, "password", "test-curta"), "password"),
                Arguments.of("nome em branco", Cadastros.corpoCom(email, "displayName", "  "), "displayName"),
                Arguments.of("sem DATA_PROCESSING", Cadastros.corpoCom(email, "consents", List.of("TERMS")), "consents"),
                Arguments.of("sem consentimentos", Cadastros.corpoSem(email, "consents"), "consents"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("corposInvalidos")
    void deve_responder_400_validation_e_nao_gravar_nada_quando_o_corpo_e_invalido(String caso,
            Map<String, Object> corpo, String campo, ApiClient api) {
        // dado
        int usuarios = totalDe("users");
        int consentimentos = totalDe("consents");
        int auditorias = auditoriasDeCadastro();
        int eventosAntes = eventos.entregas().size();

        // quando
        Response r = cadastrarForaDoContrato(api, corpo);

        // então
        ProblemaHttp.exige(r, 400, "validation", Cadastros.ROTA);
        assertThat(new HashSet<>(ProblemaHttp.campos(r))).containsExactly(campo);
        assertThat(r.asString()).doesNotContain(Cadastros.SENHA);
        assertThat(totalDe("users")).isEqualTo(usuarios);
        assertThat(totalDe("consents")).isEqualTo(consentimentos);
        assertThat(auditoriasDeCadastro()).isEqualTo(auditorias);
        assertThat(eventos.entregas()).hasSize(eventosAntes);
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"roles", "status", "id", "emailVerifiedAt", "version"})
    void deve_responder_400_e_nao_criar_ninguem_quando_o_corpo_tenta_definir_um_campo_do_servidor(String campo,
            ApiClient api) {
        // dado: mass assignment (ADR-0002 4.2): o corpo não escolhe papel, status, id nem versão
        String email = Cadastros.emailUnico();
        Object valor = campo.equals("roles") ? List.of("ADMIN") : campo.equals("version") ? 5 : "ADMIN";

        // quando
        Response r = cadastrarForaDoContrato(api, Cadastros.corpoCom(email, campo, valor));

        // então
        ProblemaHttp.exige(r, 400, "validation", Cadastros.ROTA);
        assertThat(usuariosCom(email)).isZero();
    }

    @Test
    void deve_responder_415_unsupported_media_type_quando_o_corpo_nao_e_json(ApiClient api) {
        // quando
        Response r = ApiClient.semContrato(api.porta()).requisicao().contentType("text/plain")
                .body("email=test@exemplo.com").post(Cadastros.ROTA);

        // então
        ProblemaHttp.exige(r, 415, "unsupported-media-type", Cadastros.ROTA);
        assertThat(r.header("Accept")).contains("application/json");
    }

    // ---- a trilha de auditoria e o evento ---------------------------------------------------------------------

    @Test
    void deve_auditar_o_cadastro_com_correlation_id_e_ip_so_como_hmac_e_sem_dado_pessoal(ApiClient api) throws Exception {
        // dado
        String email = Cadastros.emailUnico();
        String correlacao = UUID.randomUUID().toString();

        // quando: o X-Forwarded-For é do cliente e não conta (só o IP da conexão, até a M-0010 decidir proxy: Q2)
        Response r = api.requisicao().contentType("application/json").header("X-Correlation-Id", correlacao)
                .header("X-Forwarded-For", "198.51.100.77").body(Cadastros.json(Cadastros.corpo(email)))
                .post(Cadastros.ROTA);

        // então
        assertThat(r.statusCode()).isEqualTo(201);
        assertThat(r.header("X-Correlation-Id")).isEqualTo(correlacao);
        UUID id = UUID.fromString(r.jsonPath().getString("id"));
        List<Map<String, Object>> linhas = jdbc.queryForList("select * from audit_log where entity_id = ?", id);
        assertThat(linhas).hasSize(1);
        Map<String, Object> linha = linhas.get(0);
        assertThat(linha.get("action")).isEqualTo("USER_REGISTERED");
        assertThat(linha.get("entity_type")).isEqualTo("user");
        assertThat(linha.get("actor_user_id")).as("o próprio usuário é o ator do auto-cadastro").isEqualTo(id);
        assertThat(linha.get("correlation_id")).isEqualTo(correlacao);
        byte[] gravado = (byte[]) linha.get("ip_hash");
        assertThat(gravado).as("HMAC do IP da conexão (IPv4 ou IPv6 de loopback)")
                .isIn(hmac("127.0.0.1"), hmac("0:0:0:0:0:0:0:1"));
        assertThat(gravado).isNotEqualTo(hmac("198.51.100.77"));
        String linhaInteira = jdbc.queryForObject("select a::text from audit_log a where entity_id = ?", String.class, id);
        assertThat(linhaInteira).doesNotContain(email).doesNotContain("Teste Ana").doesNotContain(Cadastros.SENHA)
                .doesNotContain("127.0.0.1").doesNotContain("0:0:0:0:0:0:0:1").doesNotContain("198.51.100.77")
                .doesNotContain("argon2");
    }

    @Test
    void deve_publicar_user_registered_uma_vez_e_so_depois_do_commit_quando_cadastra(ApiClient api) {
        // dado
        Instant antes = relogio.instant();

        // quando
        UUID id = UUID.fromString(cadastrar(api, Cadastros.corpo(Cadastros.emailUnico())).jsonPath().getString("id"));

        // então: um evento, com o instante do Clock, entregue quando o usuário já era visível a outra conexão
        Instant depois = relogio.instant();
        List<UserRegisteredCapturado.Entrega> entregas = eventos.entregasDe(id);
        assertThat(entregas).hasSize(1);
        assertThat(entregas.get(0).usuarioVisivelNoBanco())
                .as("o evento saiu de dentro da transação, antes do commit").isTrue();
        assertThat(entregas.get(0).evento().occurredAt()).isAfter(antes).isBefore(depois);
    }

    // ---- segredo fora do log -----------------------------------------------------------------------------------

    @Test
    void deve_manter_senha_hash_e_email_fora_do_log_quando_o_cadastro_sucede_e_quando_falha(ApiClient api,
            CapturedOutput saida) {
        // dado
        String email = Cadastros.emailUnico();

        // quando: sucesso, conflito e validação
        cadastrar(api, Cadastros.corpo(email));
        cadastrar(api, Cadastros.corpo(email));
        cadastrarForaDoContrato(api, Cadastros.corpoCom(Cadastros.emailUnico(), "password", "test-curta"));

        // então: ADR-0001 seção 2 (logs): nem a senha, nem o hash, nem o e-mail em claro
        assertThat(saida.getAll()).doesNotContain(Cadastros.SENHA).doesNotContain("$argon2id").doesNotContain(email);
    }

    @Test
    void deve_aceitar_um_email_com_sinal_de_mais_e_guarda_lo_inteiro_quando_cadastra(ApiClient api) {
        // dado
        String email = "test+etiqueta-" + UUID.randomUUID() + "@exemplo.com";

        // quando
        Response r = cadastrar(api, Cadastros.corpo(email));

        // então
        assertThat(r.statusCode()).as(r.asString()).isEqualTo(201);
        assertThat(usuariosCom(email)).isEqualTo(1);
        Set<String> papeis = new HashSet<>(r.jsonPath().getList("roles", String.class));
        assertThat(papeis).containsExactly("USER");
    }
}
