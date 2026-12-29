package com.fintrack.auth.api;

import static com.fintrack.testsupport.ProblemaMatchers.campos;
import static com.fintrack.testsupport.ProblemaMatchers.problema;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fintrack.auth.application.port.in.LimiteDoCadastro;
import com.fintrack.shared.problem.AcessoProibidoException;
import com.fintrack.shared.problem.ConflitoException;
import com.fintrack.shared.problem.LimiteExcedidoException;
import com.fintrack.testsupport.Cadastros;
import com.fintrack.testsupport.FundacaoHttpDoSlice;
import com.fintrack.testsupport.Mensagens;
import com.fintrack.users.application.port.in.ConsentPurpose;
import com.fintrack.users.application.port.in.RegisterUser;
import com.fintrack.users.application.port.in.RegisterUserCommand;
import com.fintrack.users.application.port.in.RegisteredUser;
import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.context.MessageSourceAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * M-0006, a rota {@code POST /api/v1/auth/register} numa fatia {@code @WebMvcTest} com a fundação e a segurança REAIS e
 * o caso de uso {@link RegisterUser} dublado (o outro lado é mockado no unitário). Prova o contrato HTTP: o que sai, o
 * que entra no comando, o erro como {@code ProblemDetail} (ADR-0001 seção 2, ADR-0004) e que a rota é pública só por POST.
 * Roda no {@code task test} e é o que faz o PIT e o gate PACKAGE do JaCoCo de {@code com.fintrack.auth} enxergarem o
 * controller sem Docker.
 */
@WebMvcTest(controllers = CadastroController.class)
@Import(FundacaoHttpDoSlice.class)
@ImportAutoConfiguration(MessageSourceAutoConfiguration.class)
@Tag("contrato-http")
@Tag("seguranca")
class CadastroWebTest {

    private static final String EMAIL = "test-ana@exemplo.com";

    @Autowired
    MockMvc mvc;

    @MockitoBean
    RegisterUser registrar;

    @MockitoBean
    LimiteDoCadastro limite;

    private static String json(Map<String, Object> corpo) {
        return Cadastros.json(corpo);
    }

    private static String emailDe(int tamanho) {
        // 64 + "@" + dois rótulos de 63 + ponto + o último rótulo: bem formado pela RFC, só o tamanho varia
        String local = "a".repeat(64);
        String rotulo = "b".repeat(63);
        int restante = tamanho - local.length() - 1 - 2 * (rotulo.length() + 1) - ".com".length();
        return local + "@" + rotulo + "." + rotulo + "." + "c".repeat(restante) + ".com";
    }

    private void aceitaComo(UUID id, String email, List<String> roles) {
        when(registrar.register(any())).thenReturn(new RegisteredUser(id, email, "Teste Ana", roles));
    }

    // ---- o caminho feliz --------------------------------------------------------------------------------------

    @Test
    void deve_responder_201_com_so_id_email_nome_e_papeis_quando_o_cadastro_e_valido() throws Exception {
        // dado
        UUID id = UUID.randomUUID();
        aceitaComo(id, EMAIL, List.of("USER"));

        // quando
        MvcResult r = mvc.perform(post(Cadastros.ROTA).contentType(MediaType.APPLICATION_JSON)
                .content(json(Cadastros.corpo(EMAIL))))

                // então: sem token, 201, JSON; nada de senha, hash ou token na resposta
                .andExpect(status().isCreated())
                .andExpect(header().string("Content-Type", org.hamcrest.Matchers.startsWith("application/json")))
                .andExpect(jsonPath("$.id").value(id.toString()))
                .andExpect(jsonPath("$.email").value(EMAIL))
                .andExpect(jsonPath("$.displayName").value("Teste Ana"))
                .andExpect(jsonPath("$.roles[0]").value("USER"))
                .andExpect(jsonPath("$.*", org.hamcrest.Matchers.hasSize(4)))
                .andReturn();
        assertThat(r.getResponse().getContentAsString()).doesNotContainIgnoringCase("password")
                .doesNotContainIgnoringCase("hash").doesNotContainIgnoringCase("token")
                .doesNotContain(Cadastros.SENHA);
    }

    @Test
    void deve_mandar_cache_control_no_store_e_correlation_id_quando_o_cadastro_e_aceito() throws Exception {
        // dado
        aceitaComo(UUID.randomUUID(), EMAIL, List.of("USER"));

        // quando e então: a resposta traz dado do usuário (M6)
        mvc.perform(post(Cadastros.ROTA).contentType(MediaType.APPLICATION_JSON).content(json(Cadastros.corpo(EMAIL))))
                .andExpect(status().isCreated())
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsStringIgnoringCase("no-store")))
                .andExpect(header().exists("X-Correlation-Id"));
    }

    @Test
    void deve_devolver_os_dois_papeis_na_ordem_do_caso_de_uso_quando_o_primeiro_usuario_e_admin() throws Exception {
        // dado
        aceitaComo(UUID.randomUUID(), EMAIL, List.of("USER", "ADMIN"));

        // quando e então
        mvc.perform(post(Cadastros.ROTA).contentType(MediaType.APPLICATION_JSON).content(json(Cadastros.corpo(EMAIL))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.roles[0]").value("USER"))
                .andExpect(jsonPath("$.roles[1]").value("ADMIN"));
    }

    // ---- o comando que o controller monta ---------------------------------------------------------------------

    @Test
    void deve_passar_ao_caso_de_uso_exatamente_o_que_o_corpo_trouxe_e_o_ip_da_conexao_quando_cadastra() throws Exception {
        // dado
        aceitaComo(UUID.randomUUID(), EMAIL, List.of("USER"));

        // quando: o X-Forwarded-For é ignorado (quem o põe é o cliente; só o remoteAddr é do servidor)
        mvc.perform(post(Cadastros.ROTA).contentType(MediaType.APPLICATION_JSON)
                .header("X-Forwarded-For", "198.51.100.77")
                .with(r -> {
                    r.setRemoteAddr("203.0.113.9");
                    return r;
                })
                .content(json(Cadastros.corpo(EMAIL)))).andExpect(status().isCreated());

        // então
        ArgumentCaptor<RegisterUserCommand> captor = ArgumentCaptor.forClass(RegisterUserCommand.class);
        verify(registrar).register(captor.capture());
        RegisterUserCommand comando = captor.getValue();
        assertThat(comando.email()).isEqualTo(EMAIL);
        assertThat(comando.password()).isEqualTo(Cadastros.SENHA);
        assertThat(comando.displayName()).isEqualTo("Teste Ana");
        assertThat(comando.consents()).containsExactlyInAnyOrder(ConsentPurpose.TERMS, ConsentPurpose.DATA_PROCESSING);
        assertThat(comando.ip()).isEqualTo("203.0.113.9");
    }

    // ---- validação (400 validation, com errors[] por campo) ---------------------------------------------------

    static Stream<Arguments> corposInvalidos() {
        return Stream.of(
                Arguments.of("e-mail ausente", Cadastros.corpoSem(EMAIL, "email"), "email"),
                Arguments.of("e-mail vazio", Cadastros.corpoCom(EMAIL, "email", ""), "email"),
                Arguments.of("e-mail sem arroba", Cadastros.corpoCom(EMAIL, "email", "test-sem-arroba.exemplo.com"), "email"),
                Arguments.of("e-mail com espaços nas pontas", Cadastros.corpoCom(EMAIL, "email", " " + EMAIL + " "), "email"),
                Arguments.of("e-mail com 255 caracteres", Cadastros.corpoCom(EMAIL, "email", emailDe(255)), "email"),
                Arguments.of("senha ausente", Cadastros.corpoSem(EMAIL, "password"), "password"),
                Arguments.of("senha com 11 caracteres", Cadastros.corpoCom(EMAIL, "password", "test-12345a"), "password"),
                Arguments.of("senha com 129 caracteres", Cadastros.corpoCom(EMAIL, "password", "t".repeat(129)), "password"),
                Arguments.of("nome ausente", Cadastros.corpoSem(EMAIL, "displayName"), "displayName"),
                Arguments.of("nome nulo", Cadastros.corpoCom(EMAIL, "displayName", null), "displayName"),
                Arguments.of("nome vazio", Cadastros.corpoCom(EMAIL, "displayName", ""), "displayName"),
                Arguments.of("nome em branco", Cadastros.corpoCom(EMAIL, "displayName", "   "), "displayName"),
                Arguments.of("nome com 101 caracteres", Cadastros.corpoCom(EMAIL, "displayName", "n".repeat(101)), "displayName"),
                Arguments.of("consentimentos ausentes", Cadastros.corpoSem(EMAIL, "consents"), "consents"),
                Arguments.of("consentimentos nulos", Cadastros.corpoCom(EMAIL, "consents", null), "consents"),
                Arguments.of("consentimentos vazios", Cadastros.corpoCom(EMAIL, "consents", List.of()), "consents"),
                Arguments.of("só TERMS", Cadastros.corpoCom(EMAIL, "consents", List.of("TERMS")), "consents"),
                Arguments.of("só DATA_PROCESSING", Cadastros.corpoCom(EMAIL, "consents", List.of("DATA_PROCESSING")),
                        "consents"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("corposInvalidos")
    void deve_responder_400_validation_no_campo_certo_e_nao_chamar_o_caso_de_uso_quando_o_corpo_viola_a_regra(
            String caso, Map<String, Object> corpo, String campo) throws Exception {
        // quando
        MvcResult r = mvc.perform(post(Cadastros.ROTA).contentType(MediaType.APPLICATION_JSON).content(json(corpo)))

                // então: o erro aponta o campo e o caso de uso nem é chamado
                .andExpect(problema(400, "validation", Cadastros.ROTA))
                .andReturn();
        assertThat(new HashSet<>(campos(r.getResponse().getContentAsString()))).containsExactly(campo);
        assertThat(r.getResponse().getContentAsString()).as("a senha enviada não volta no erro")
                .doesNotContain(Cadastros.SENHA);
        verifyNoInteractions(registrar);
    }

    @Test
    void deve_apontar_os_quatro_campos_quando_todos_estao_invalidos() throws Exception {
        // dado
        Map<String, Object> corpo = Cadastros.corpoCom("nao-e-email", "password", "curta");
        corpo.put("displayName", "");
        corpo.put("consents", List.of());

        // quando
        MvcResult r = mvc.perform(post(Cadastros.ROTA).contentType(MediaType.APPLICATION_JSON).content(json(corpo)))
                .andExpect(problema(400, "validation", Cadastros.ROTA)).andReturn();

        // então
        assertThat(new HashSet<>(campos(r.getResponse().getContentAsString())))
                .containsExactlyInAnyOrder("email", "password", "displayName", "consents");
        verifyNoInteractions(registrar);
    }

    static Stream<Arguments> corposNoLimite() {
        return Stream.of(
                Arguments.of("senha com 12 caracteres", Cadastros.corpoCom(EMAIL, "password", "test-1234567")),
                Arguments.of("senha com 128 caracteres", Cadastros.corpoCom(EMAIL, "password", "t".repeat(128))),
                Arguments.of("nome com 1 caractere", Cadastros.corpoCom(EMAIL, "displayName", "A")),
                Arguments.of("nome com 100 caracteres", Cadastros.corpoCom(EMAIL, "displayName", "n".repeat(100))),
                Arguments.of("e-mail com 254 caracteres", Cadastros.corpoCom(EMAIL, "email", emailDe(254))),
                Arguments.of("e-mail com sinal de mais", Cadastros.corpoCom(EMAIL, "email", "test+etiqueta@exemplo.com")),
                Arguments.of("consentimento repetido", Cadastros.corpoCom(EMAIL, "consents",
                        List.of("TERMS", "TERMS", "DATA_PROCESSING"))));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("corposNoLimite")
    void deve_aceitar_o_cadastro_quando_o_valor_esta_exatamente_no_limite(String caso, Map<String, Object> corpo)
            throws Exception {
        // dado
        aceitaComo(UUID.randomUUID(), EMAIL, List.of("USER"));

        // quando e então
        mvc.perform(post(Cadastros.ROTA).contentType(MediaType.APPLICATION_JSON).content(json(corpo)))
                .andExpect(status().isCreated());
    }

    static Stream<Arguments> corposQueNaoSaoDoContrato() {
        return Stream.of(
                Arguments.of("papéis no corpo (escalada de privilégio)", "{\"email\":\"" + EMAIL + "\",\"password\":\""
                        + Cadastros.SENHA + "\",\"displayName\":\"Teste Ana\",\"consents\":[\"TERMS\",\"DATA_PROCESSING\"],"
                        + "\"roles\":[\"ADMIN\"]}"),
                Arguments.of("status no corpo", "{\"email\":\"" + EMAIL + "\",\"password\":\"" + Cadastros.SENHA
                        + "\",\"displayName\":\"Teste Ana\",\"consents\":[\"TERMS\",\"DATA_PROCESSING\"],"
                        + "\"status\":\"ACTIVE\"}"),
                Arguments.of("id no corpo", "{\"email\":\"" + EMAIL + "\",\"password\":\"" + Cadastros.SENHA
                        + "\",\"displayName\":\"Teste Ana\",\"consents\":[\"TERMS\",\"DATA_PROCESSING\"],"
                        + "\"id\":\"" + UUID.randomUUID() + "\"}"),
                Arguments.of("finalidade fora do cadastro", "{\"email\":\"" + EMAIL + "\",\"password\":\""
                        + Cadastros.SENHA + "\",\"displayName\":\"Teste Ana\","
                        + "\"consents\":[\"TERMS\",\"DATA_PROCESSING\",\"BANK_SHARING\"]}"),
                Arguments.of("finalidade desconhecida", "{\"email\":\"" + EMAIL + "\",\"password\":\"" + Cadastros.SENHA
                        + "\",\"displayName\":\"Teste Ana\",\"consents\":[\"TERMS\",\"DATA_PROCESSING\",\"OUTRA\"]}"),
                Arguments.of("JSON malformado", "{\"email\":"),
                Arguments.of("corpo vazio", ""),
                Arguments.of("e-mail com tipo errado", "{\"email\":123,\"password\":\"" + Cadastros.SENHA
                        + "\",\"displayName\":\"Teste Ana\",\"consents\":[\"TERMS\",\"DATA_PROCESSING\"]}"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("corposQueNaoSaoDoContrato")
    void deve_responder_400_validation_e_nao_chamar_o_caso_de_uso_quando_o_corpo_traz_o_que_o_contrato_nao_tem(
            String caso, String corpo) throws Exception {
        // quando e então: campo desconhecido não é ignorado em silêncio (ADR-0002 M5)
        mvc.perform(post(Cadastros.ROTA).contentType(MediaType.APPLICATION_JSON).content(corpo))
                .andExpect(problema(400, "validation", Cadastros.ROTA));
        verifyNoInteractions(registrar);
    }

    // ---- M-0043: o nome segue a regra do PATCH /users/me ------------------------------------------------------

    private String nomeRecebido() {
        ArgumentCaptor<RegisterUserCommand> captor = ArgumentCaptor.forClass(RegisterUserCommand.class);
        verify(registrar).register(captor.capture());
        return captor.getValue().displayName();
    }

    private void cadastrar(Object nome) throws Exception {
        aceitaComo(UUID.randomUUID(), EMAIL, List.of("USER"));
        mvc.perform(post(Cadastros.ROTA).contentType(MediaType.APPLICATION_JSON)
                .content(json(Cadastros.corpoCom(EMAIL, "displayName", nome))))
                .andExpect(status().isCreated());
    }

    private void nomeRecusado(String corpo, String mensagem) throws Exception {
        aceitaComo(UUID.randomUUID(), EMAIL, List.of("USER"));
        MvcResult r = mvc.perform(post(Cadastros.ROTA).contentType(MediaType.APPLICATION_JSON).content(corpo))
                .andExpect(problema(400, "validation", Cadastros.ROTA)).andReturn();
        String resposta = r.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(campos(resposta)).as("um erro só, no nome").containsExactly("displayName");
        assertThat(JsonPath.<List<String>>read(resposta, "$.errors[*].message")).containsExactly(mensagem);
        verifyNoInteractions(registrar, limite);
    }

    /** O corpo do cadastro com o nome escapado caractere a caractere: surrogate solto chega como foi escrito. */
    private static String corpoComNome(String nome) {
        StringBuilder escapado = new StringBuilder();
        nome.chars().forEach(c -> escapado.append(String.format("\\u%04x", c)));
        return json(Cadastros.corpoCom(EMAIL, "displayName", "NOME")).replace("NOME", escapado);
    }

    @ParameterizedTest
    @MethodSource({"com.fintrack.testsupport.NomesDeExibicao#invalidos",
        "com.fintrack.testsupport.NomesDeExibicao#emBranco"})
    void deve_recusar_no_cadastro_o_nome_que_o_perfil_recusa(String nome) throws Exception {
        // prova: M-0043, mesma lista do EditarPerfilWebTest, um erro só · mata: só @Size/@NotBlank; regra copiada pela
        // metade; @NotBlank ou @Size mantidos ao lado (dois erros ou outra mensagem); validar depois de gastar o limite
        boolean surrogateSolto = nome.codePoints().anyMatch(c -> c == 0 || c >= 0xD800 && c <= 0xDFFF);
        // U+0000 e surrogate solto já param no leitor do JSON (M-0033), com a mensagem dele
        nomeRecusado(corpoComNome(nome), Mensagens.ptBr(surrogateSolto ? "validation.tipo" : "validation.nome"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"123", "1.5", "true"})
    void deve_recusar_no_cadastro_o_nome_que_nao_e_texto_sem_converter(String valor) throws Exception {
        // prova: M-0043, só string, como no PATCH · mata: a coerção padrão de número e booleano para texto
        nomeRecusado(json(Cadastros.corpo(EMAIL)).replace("\"Teste Ana\"", valor),
                Mensagens.ptBr("validation.tipo"));
    }

    static Stream<Arguments> nomesComPontas() {
        return Stream.of(
                Arguments.of("espaços", "  Teste Ana  ", "Teste Ana"),
                Arguments.of("quebra de linha e tabulação", "\t Teste Ana\r\n", "Teste Ana"),
                Arguments.of("espaço ideográfico", Character.toString(0x3000) + "Teste Ana", "Teste Ana"),
                Arguments.of("100 depois de aparar", "  " + "a".repeat(100) + " ", "a".repeat(100)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("nomesComPontas")
    void deve_aparar_as_pontas_do_nome_antes_de_medir_e_de_entregar(String caso, String enviado, String entregue)
            throws Exception {
        // prova: M-0043, o mesmo strip do PATCH · mata: validar sem aparar; aparar só para validar; trim() (deixa o
        // U+3000); medir antes de aparar
        cadastrar(enviado);

        assertThat(nomeRecebido()).isEqualTo(entregue);
    }

    @ParameterizedTest
    @MethodSource({"com.fintrack.testsupport.NomesDeExibicao#validos",
        "com.fintrack.testsupport.NomesDeExibicao#comAcompanhante"})
    void deve_entregar_como_veio_o_nome_legitimo(String nome) throws Exception {
        // fixa o comportamento atual (verde já) · mata: regra mais dura no cadastro que no PATCH (ZWJ, marca, emoji,
        // teto em pontos de código menor); normalizar o acento decomposto
        cadastrar(nome);

        assertThat(nomeRecebido()).isEqualTo(nome);
    }

    // ---- erros que vêm do caso de uso -------------------------------------------------------------------------

    @Test
    void deve_responder_409_conflict_quando_o_caso_de_uso_diz_que_o_email_ja_existe() throws Exception {
        // dado
        when(registrar.register(any())).thenThrow(new ConflitoException());

        // quando
        MvcResult r = mvc.perform(post(Cadastros.ROTA).contentType(MediaType.APPLICATION_JSON)
                .content(json(Cadastros.corpo(EMAIL))))

                // então: o corpo do erro não repete o e-mail
                .andExpect(problema(409, "conflict", Cadastros.ROTA)).andReturn();
        assertThat(r.getResponse().getContentAsString()).doesNotContain(EMAIL);
    }

    @Test
    void deve_responder_403_forbidden_quando_o_caso_de_uso_diz_que_o_cadastro_esta_fechado() throws Exception {
        // dado: quem chama o cadastro é anônimo; a exceção do Spring Security viraria 401 (o handler a devolve ao filtro
        // quando não há usuário), por isso a regra de negócio lança a do kernel
        when(registrar.register(any())).thenThrow(new AcessoProibidoException());

        // quando e então
        mvc.perform(post(Cadastros.ROTA).contentType(MediaType.APPLICATION_JSON).content(json(Cadastros.corpo(EMAIL))))
                .andExpect(problema(403, "forbidden", Cadastros.ROTA));
    }

    @Test
    void deve_responder_500_internal_sem_vazar_o_que_o_caso_de_uso_disse_quando_ele_falha() throws Exception {
        // dado
        when(registrar.register(any())).thenThrow(new IllegalStateException("falha com a senha " + Cadastros.SENHA));

        // quando
        MvcResult r = mvc.perform(post(Cadastros.ROTA).contentType(MediaType.APPLICATION_JSON)
                .content(json(Cadastros.corpo(EMAIL))))
                .andExpect(problema(500, "internal", Cadastros.ROTA)).andReturn();

        // então
        assertThat(r.getResponse().getContentAsString()).doesNotContain(Cadastros.SENHA);
    }

    // ---- a rota, o método e o formato --------------------------------------------------------------------------

    @Test
    void deve_responder_415_unsupported_media_type_quando_o_corpo_nao_e_json() throws Exception {
        mvc.perform(post(Cadastros.ROTA).contentType(MediaType.TEXT_PLAIN).content("email=" + EMAIL))
                .andExpect(problema(415, "unsupported-media-type", Cadastros.ROTA))
                .andExpect(header().exists("Accept"));
        verifyNoInteractions(registrar);
    }

    @Test
    @WithMockUser
    void deve_responder_405_method_not_allowed_com_allow_post_quando_o_metodo_nao_e_post() throws Exception {
        mvc.perform(get(Cadastros.ROTA))
                .andExpect(problema(405, "method-not-allowed", Cadastros.ROTA))
                .andExpect(header().string("Allow", org.hamcrest.Matchers.containsString("POST")));
    }

    @Test
    void deve_responder_401_unauthenticated_quando_um_get_sem_token_chama_a_rota_de_cadastro() throws Exception {
        // então: só o POST é público (a matriz é por método e rota); o resto de /auth continua negado por padrão
        mvc.perform(get(Cadastros.ROTA)).andExpect(problema(401, "unauthenticated", Cadastros.ROTA));
        mvc.perform(post("/api/v1/auth/rota-que-nao-existe").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(problema(401, "unauthenticated", "/api/v1/auth/rota-que-nao-existe"));
        verifyNoInteractions(registrar);
    }

    @Test
    void deve_aceitar_o_cadastro_sem_nenhum_cabecalho_de_autenticacao_quando_a_rota_e_publica() throws Exception {
        // dado
        aceitaComo(UUID.randomUUID(), EMAIL, List.of("USER"));

        // quando e então: sem @WithMockUser e sem Authorization
        mvc.perform(post(Cadastros.ROTA).contentType(MediaType.APPLICATION_JSON).content(json(Cadastros.corpo(EMAIL))))
                .andExpect(status().isCreated());
    }

    // ---- M-0010: limite por IP ------------------------------------------------------------------------------

    @Test
    void deve_responder_429_com_retry_after_sem_chamar_o_cadastro_quando_o_ip_estourou() throws Exception {
        // prova: o limite vem antes do caso de uso (Argon2 e a resposta 409) · mata: limitar depois de cadastrar
        doThrow(new LimiteExcedidoException(Duration.ofMillis(359_001))).when(limite).exigir(any());

        mvc.perform(post(Cadastros.ROTA).contentType(MediaType.APPLICATION_JSON).content(json(Cadastros.corpo(EMAIL))))
                .andExpect(problema(429, "rate-limited", Cadastros.ROTA))
                .andExpect(header().string("Retry-After", "360"));

        verifyNoInteractions(registrar);
    }

    @Test
    void deve_cobrar_o_limite_do_ip_da_conexao_e_nao_do_x_forwarded_for_quando_cadastra() throws Exception {
        // prova: só o remoteAddr (o XFF é da M-0021) · mata: chave pelo cabeçalho
        aceitaComo(UUID.randomUUID(), EMAIL, List.of("USER"));

        mvc.perform(post(Cadastros.ROTA).contentType(MediaType.APPLICATION_JSON)
                .header("X-Forwarded-For", "198.51.100.77")
                .with(pedido -> {
                    pedido.setRemoteAddr("203.0.113.7");
                    return pedido;
                })
                .content(json(Cadastros.corpo(EMAIL)))).andExpect(status().isCreated());

        verify(limite).exigir("203.0.113.7");
    }

    @Test
    void deve_nao_gastar_o_limite_quando_o_corpo_e_invalido() throws Exception {
        // prova: erro de digitação não consome os 10 por hora · mata: limite antes da validação
        mvc.perform(post(Cadastros.ROTA).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(limite);
    }
}
