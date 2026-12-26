package com.fintrack.users.api;

import static com.fintrack.testsupport.ProblemaMatchers.problema;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fintrack.auth.application.port.in.Authenticate;
import com.fintrack.auth.application.port.in.AuthenticatedUser;
import com.fintrack.shared.problem.ConflitoException;
import com.fintrack.shared.problem.NaoAutenticadoException;
import com.fintrack.testsupport.FundacaoHttpDoSlice;
import com.fintrack.testsupport.ProblemaMatchers;
import com.fintrack.users.application.port.in.FindProfile;
import com.fintrack.users.application.port.in.UpdateProfile;
import com.fintrack.users.application.port.in.UpdateProfileCommand;
import com.fintrack.users.application.port.in.UserProfile;
import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.context.MessageSourceAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** M-0012, {@code PATCH /api/v1/users/me} na fatia: o que entra, o que é recusado e o que chega ao caso de uso. */
@WebMvcTest(controllers = MeController.class)
@Import(FundacaoHttpDoSlice.class)
@ImportAutoConfiguration(MessageSourceAutoConfiguration.class)
@Tag("contrato-http")
@Tag("seguranca")
class EditarPerfilWebTest {

    private static final String ROTA = "/api/v1/users/me";
    private static final String BOM = "test-bearer.de-mentira.bom";
    private static final UUID ANA = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b");
    private static final UserProfile DEPOIS = new UserProfile(ANA, "test-ana@exemplo.com", "Teste Nova",
            List.of("USER"), "pt-BR", "America/Recife", 8);
    /** U+202E (inverte a escrita) e U+2066 (isolamento bidi), montados por código para não sujar o fonte. */
    private static final String RLO = Character.toString(0x202E);

    @Autowired
    MockMvc mvc;

    @MockitoBean
    Authenticate autenticar;

    @MockitoBean
    FindProfile perfis;

    @MockitoBean
    UpdateProfile edicao;

    private void anaEntrou() {
        when(autenticar.authenticate(BOM)).thenReturn(Optional.of(new AuthenticatedUser(ANA, List.of("USER"),
                UUID.randomUUID(), Instant.parse("2026-01-15T12:15:00Z"))));
        when(edicao.update(any())).thenReturn(DEPOIS);
    }

    private static MockHttpServletRequestBuilder editar(String corpo) {
        return patch(ROTA).header("Authorization", "Bearer " + BOM).header("If-Match", "\"7\"")
                .contentType("application/json").content(corpo.getBytes(StandardCharsets.UTF_8));
    }

    /** O JSON de um campo de texto, com o valor escapado caractere a caractere. */
    private static String corpo(String campo, String valor) {
        StringBuilder json = new StringBuilder("{\"").append(campo).append("\":\"");
        for (char c : valor.toCharArray()) {
            if (c >= 0x20 && c < 0x7f && c != '"' && c != '\\') {
                json.append(c);
            } else {
                json.append(String.format("\\u%04x", (int) c));
            }
        }
        return json.append("\"}").toString();
    }

    private UpdateProfileCommand recebido() {
        ArgumentCaptor<UpdateProfileCommand> captura = ArgumentCaptor.forClass(UpdateProfileCommand.class);
        verify(edicao).update(captura.capture());
        return captura.getValue();
    }

    private void recusado(String corpo, String campo) throws Exception {
        anaEntrou();
        MvcResult r = mvc.perform(editar(corpo)).andExpect(problema(400, "validation", ROTA)).andReturn();
        assertThat(ProblemaMatchers.campos(r.getResponse().getContentAsString())).as(corpo).containsExactly(campo);
        verifyNoInteractions(edicao);
    }

    @Test
    void deve_responder_200_com_o_perfil_novo_e_a_etag_nova_levando_ao_caso_de_uso_o_dono_e_a_versao()
            throws Exception {
        // prova: o id é o do bearer, a versão é a do If-Match, a resposta é o perfil gravado · mata: id do corpo; ETag
        // velha; campo a mais (version no corpo); no-store perdido
        anaEntrou();

        MvcResult r = mvc.perform(editar("""
                        {"displayName": "Teste Nova", "locale": "pt-BR", "timezone": "America/Recife"}"""))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"8\""))
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
                .andReturn();

        Map<String, Object> resposta = JsonPath.read(r.getResponse().getContentAsString(), "$");
        assertThat(resposta).containsOnlyKeys("id", "email", "displayName", "roles", "locale", "timezone")
                .containsEntry("displayName", "Teste Nova").containsEntry("timezone", "America/Recife");
        assertThat(recebido()).isEqualTo(
                new UpdateProfileCommand(ANA, 7, "Teste Nova", "pt-BR", "America/Recife", "127.0.0.1"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"displayName\":\"Teste Nova\"}", "{\"locale\":\"pt-BR\"}",
        "{\"timezone\":\"America/Recife\"}"})
    void deve_deixar_nulo_o_campo_que_nao_veio(String corpo) throws Exception {
        // prova: PATCH parcial · mata: exigir os três; preencher o ausente com padrão
        anaEntrou();

        mvc.perform(editar(corpo)).andExpect(status().isOk());

        UpdateProfileCommand c = recebido();
        assertThat(Stream.of(c.displayName(), c.locale(), c.timezone()).filter(v -> v != null)).hasSize(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"displayName", "locale", "timezone"})
    void deve_recusar_o_null_explicito(String campo) throws Exception {
        // prova: null não é «não mexer» · mata: tratar null como ausente
        recusado("{\"" + campo + "\": null}", campo);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "", "null", "[]", "[{\"displayName\":\"Teste\"}]", "\"Teste\"", "7",
        "{\"displayName\":", "{\"displayName\": \"Teste\"} lixo", "<xml/>"})
    void deve_recusar_o_corpo_que_nao_e_um_objeto_com_ao_menos_um_campo(String corpo) throws Exception {
        // prova: M5 e JSON hostil é 400 · mata: 200 sem efeito; NPE virando 500
        anaEntrou();

        mvc.perform(editar(corpo)).andExpect(problema(400, "validation", ROTA));

        verifyNoInteractions(edicao);
    }

    @Test
    void deve_recusar_o_json_aninhado_demais_sem_500() throws Exception {
        // prova: profundidade hostil é 400 · mata: StackOverflowError
        anaEntrou();

        mvc.perform(editar("{\"displayName\":" + "[".repeat(100_000) + "]".repeat(100_000) + "}"))
                .andExpect(problema(400, "validation", ROTA));
    }

    @ParameterizedTest
    @ValueSource(strings = {"roles", "status", "id", "version", "email", "emailVerifiedAt", "password",
        "passwordHash", "deletedAt", "DisplayName"})
    void deve_recusar_campo_que_nao_se_edita_mesmo_junto_de_um_valido(String campo) throws Exception {
        // prova: M5, mass assignment barrado · mata: ignorar campo desconhecido
        recusado("{\"displayName\": \"Teste\", \"" + campo + "\": \"ADMIN\"}", campo);
    }

    static Stream<String> tiposErrados() {
        return Stream.of("123", "1.5", "true", "[\"a\"]", "{\"a\": 1}");
    }

    @ParameterizedTest
    @MethodSource("tiposErrados")
    void deve_recusar_o_tipo_errado_sem_converter_para_texto(String valor) throws Exception {
        // prova: só string · mata: a coerção padrão de número e booleano para texto
        for (String campo : List.of("displayName", "locale", "timezone")) {
            anaEntrou();
            MvcResult r = mvc.perform(editar("{\"" + campo + "\": " + valor + "}"))
                    .andExpect(problema(400, "validation", ROTA)).andReturn();
            assertThat(ProblemaMatchers.campos(r.getResponse().getContentAsString())).containsExactly(campo);
        }
        verifyNoInteractions(edicao);
    }

    static Stream<String> nomesInvalidos() {
        return Stream.of("", "   ", "a".repeat(101), "Ana\u0000", "Ana\nBia", "Ana\tBia", "Ana\u007f", "Ana\u0085",
                "Ana" + RLO + "gpj.exe", "Ana" + Character.toString(0x2066), "Ana" + Character.toString(0x200F),
                "Ana" + Character.toString(0x061C), "Ana" + Character.toString(0x2028) + "Bia", "Ana\ud800", "\udc00Ana",
                "\u00a0\u00a0", "\u200b\u200d", "\u3000");
    }

    @ParameterizedTest
    @MethodSource("nomesInvalidos")
    void deve_recusar_o_nome_vazio_longo_de_controle_bidi_ou_invisivel(String nome) throws Exception {
        // prova: lixo de fora não chega ao banco · mata: sem strip; sem teto; U+0000 (500 no Postgres); surrogate solto
        recusado(corpo("displayName", nome), "displayName");
    }

    /** Só caracteres que não se desenham: preenchedores, marca solta (Mn, Mc, Me), uso privado e não atribuído. */
    static Stream<String> nomesEmBranco() {
        return IntStream.of(0x3164, 0x115F, 0x1160, 0xFFA0, 0x2800, 0x034F, 0xFE0F, 0x0903, 0x20DD, 0xE000, 0x0378)
                .mapToObj(Character::toString);
    }

    @ParameterizedTest
    @MethodSource("nomesEmBranco")
    void deve_recusar_o_nome_sem_nenhum_caractere_que_se_desenhe(String nome) throws Exception {
        // prova (emenda): nome em branco não passa · mata: «visível» como «não é espaço nem formato»
        recusado(corpo("displayName", nome), "displayName");
    }

    /** O que não se desenha continua aceito ao lado do que se desenha. */
    static Stream<String> nomesComAcompanhante() {
        return Stream.of("e" + Character.toString(0x0301), "Jose" + Character.toString(0x0301),
                Character.toString(0x2764) + Character.toString(0xFE0F), "Ana" + Character.toString(0x3164),
                "Ana" + Character.toString(0x2800) + "Bia", "A" + Character.toString(0xE000));
    }

    @ParameterizedTest
    @MethodSource("nomesComAcompanhante")
    void deve_aceitar_marca_variacao_e_preenchedor_junto_de_um_caractere_visivel(String nome) throws Exception {
        // prova (emenda): a regra é «ao menos um visível», não «todos» · mata: recusar qualquer marca ou preenchedor
        // (acento decomposto e emoji com U+FE0F deixariam de entrar)
        anaEntrou();

        mvc.perform(editar(corpo("displayName", nome))).andExpect(status().isOk());

        assertThat(recebido().displayName()).isEqualTo(nome);
    }

    static Stream<String> nomesValidos() {
        return Stream.of("A", "a".repeat(100), "Ana D'Ávila-Souza Jr.", "José  da Silva",
                "\ud83d\udc69\u200d\ud83d\udcbb", "\ud83d\ude00".repeat(50), "\u0639\u0644\u064a", "<b>Ana</b>");
    }

    @ParameterizedTest
    @MethodSource("nomesValidos")
    void deve_aceitar_o_nome_legitimo_como_veio(String nome) throws Exception {
        // prova: emoji composto (ZWJ), outros alfabetos e limite de 100 · mata: banir toda a categoria Cf; teto 99
        anaEntrou();

        mvc.perform(editar(corpo("displayName", nome))).andExpect(status().isOk());

        assertThat(recebido().displayName()).isEqualTo(nome);
    }

    @Test
    void deve_aparar_os_espacos_das_pontas_do_nome() throws Exception {
        // prova: strip antes de medir e de gravar · mata: gravar com espaço; medir antes de aparar
        anaEntrou();

        mvc.perform(editar(corpo("displayName", "  " + "a".repeat(100) + " "))).andExpect(status().isOk());

        assertThat(recebido().displayName()).isEqualTo("a".repeat(100));
    }

    @ParameterizedTest
    @ValueSource(strings = {"en-US", "pt", "pt-br", "pt_BR", "pt-BR ", "", "*", "pt-BR,en"})
    void deve_recusar_o_locale_que_a_aplicacao_nao_tem(String locale) throws Exception {
        // prova: lista exata · mata: aceitar qualquer BCP 47; comparar sem caixa
        recusado(corpo("locale", locale), "locale");
    }

    @ParameterizedTest
    @ValueSource(strings = {"+03:00", "-3", "Z", "GMT+3", "UTC+3", "UT", "America/Inexistente", "america/recife",
        "America/Recife ", "", "../etc/passwd", "America/Recife\u0000"})
    void deve_recusar_o_fuso_que_nao_e_um_id_da_base_iana(String fuso) throws Exception {
        // prova: nada de offset nem de grafia solta · mata: ZoneId.of (aceita offset); comparar sem caixa
        recusado(corpo("timezone", fuso), "timezone");
    }

    @ParameterizedTest
    @ValueSource(strings = {"America/Sao_Paulo", "America/Argentina/Buenos_Aires", "Europe/Lisbon", "Asia/Kathmandu",
        "UTC", "Etc/UTC"})
    void deve_aceitar_o_id_iana(String fuso) throws Exception {
        // prova: região, três níveis e UTC · mata: exigir uma só barra; recusar UTC
        anaEntrou();

        mvc.perform(editar(corpo("timezone", fuso))).andExpect(status().isOk());

        assertThat(recebido().timezone()).isEqualTo(fuso);
    }

    @Test
    void deve_exigir_o_If_Match() throws Exception {
        // prova: sem versão não há edição · mata: gravar por cima quando o cabeçalho falta
        anaEntrou();

        MvcResult r = mvc.perform(patch(ROTA).header("Authorization", "Bearer " + BOM).contentType("application/json")
                        .content("{\"displayName\":\"Teste\"}"))
                .andExpect(problema(400, "validation", ROTA)).andReturn();

        assertThat(ProblemaMatchers.campos(r.getResponse().getContentAsString())).containsExactly("If-Match");
        verifyNoInteractions(edicao);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "7", "*", "W/\"7\"", "\"\"", "\"abc\"", "\"-1\"", "\"+7\"", "\"07\"", "\"7.0\"",
        "\"7\", \"8\"", "\"9999999999999999999999999\"", "\"7", "\"\u00b2\"", "\" 7 \""})
    void deve_recusar_o_If_Match_malformado_com_400(String etag) throws Exception {
        // prova: cabeçalho hostil não vira 500 nem passa por cima do lock · mata: parseLong sem tratar; aceitar «*»
        anaEntrou();

        MvcResult r = mvc.perform(patch(ROTA).header("Authorization", "Bearer " + BOM).header("If-Match", etag)
                        .contentType("application/json").content("{\"displayName\":\"Teste\"}"))
                .andExpect(problema(400, "validation", ROTA)).andReturn();

        assertThat(ProblemaMatchers.campos(r.getResponse().getContentAsString())).containsExactly("If-Match");
        verifyNoInteractions(edicao);
    }

    @Test
    void deve_responder_409_quando_a_versao_ficou_para_tras_e_401_quando_a_conta_deixou_de_valer() throws Exception {
        // prova: contrato de erro · mata: 412 (request-rejected); 500
        anaEntrou();
        when(edicao.update(any())).thenThrow(new ConflitoException());
        mvc.perform(editar("{\"displayName\":\"Teste\"}")).andExpect(problema(409, "conflict", ROTA));

        org.mockito.Mockito.reset(edicao);
        when(edicao.update(any())).thenThrow(new NaoAutenticadoException());
        mvc.perform(editar("{\"displayName\":\"Teste\"}")).andExpect(problema(401, "unauthenticated", ROTA));
    }

    @Test
    void deve_responder_401_sem_bearer_sem_chamar_nada() throws Exception {
        // prova: rota protegida · mata: PATCH no permitAll
        mvc.perform(patch(ROTA).header("If-Match", "\"7\"").contentType("application/json")
                        .content("{\"displayName\":\"Teste\"}"))
                .andExpect(problema(401, "unauthenticated", ROTA));

        verifyNoInteractions(edicao);
    }

    @Test
    void deve_recusar_outro_tipo_de_conteudo_com_415() throws Exception {
        // prova: só JSON · mata: rota sem consumes
        anaEntrou();

        mvc.perform(patch(ROTA).header("Authorization", "Bearer " + BOM).header("If-Match", "\"7\"")
                        .contentType("text/plain").content("Teste"))
                .andExpect(problema(415, "unsupported-media-type", ROTA));
    }
}
