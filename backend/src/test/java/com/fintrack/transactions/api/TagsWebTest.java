package com.fintrack.transactions.api;

import static com.fintrack.testsupport.ProblemaMatchers.problema;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fintrack.auth.application.port.in.Authenticate;
import com.fintrack.auth.application.port.in.AuthenticatedUser;
import com.fintrack.shared.money.Money;
import com.fintrack.shared.paging.Pagina;
import com.fintrack.shared.paging.PedidoDePagina;
import com.fintrack.testsupport.FundacaoHttpDoSlice;
import com.fintrack.transactions.application.port.in.CategorizeTransaction;
import com.fintrack.transactions.application.port.in.CreateTransaction;
import com.fintrack.transactions.application.port.in.DeleteTransaction;
import com.fintrack.transactions.application.port.in.FindTransaction;
import com.fintrack.transactions.application.port.in.ListTags;
import com.fintrack.transactions.application.port.in.SearchTransactions;
import com.fintrack.transactions.application.port.in.Transaction;
import com.fintrack.transactions.application.port.in.UpdateTransaction;
import com.fintrack.transactions.domain.Direction;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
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
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** M-0053: {@code tags} nos corpos, o filtro {@code tag} e {@code GET /tags} na fatia. */
@WebMvcTest(controllers = {TransactionController.class, TagController.class})
@Import(FundacaoHttpDoSlice.class)
@ImportAutoConfiguration(MessageSourceAutoConfiguration.class)
@Tag("contrato-http")
@Tag("seguranca")
class TagsWebTest {

    private static final String ROTA = "/api/v1/transactions";
    private static final String TAGS = "/api/v1/tags";
    private static final String BOM = "test-bearer.de-mentira.bom";
    private static final UUID DONO = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-000000000001");
    private static final UUID ID = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-000000000002");
    private static final UUID CONTA = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-000000000003");
    private static final String UMA = ROTA + "/" + ID;

    @Autowired
    MockMvc mvc;

    @MockitoBean Authenticate autenticar;
    @MockitoBean CreateTransaction criar;
    @MockitoBean FindTransaction ler;
    @MockitoBean UpdateTransaction editar;
    @MockitoBean DeleteTransaction excluir;
    @MockitoBean SearchTransactions buscar;
    @MockitoBean CategorizeTransaction categorizar;
    @MockitoBean ListTags listar;

    private static Transaction transacao(List<String> tags) {
        return new Transaction(ID, CONTA, Money.of("10.00", "BRL"), Direction.DEBIT, Transaction.Status.POSTED,
                Instant.parse("2026-01-10T13:00:00Z"), "Teste", null, null, Transaction.CategorySource.NONE,
                Transaction.Origin.MANUAL, null, false, Instant.parse("2026-01-15T12:00:00Z"), 7, tags,
                        null, null, null);
    }

    @BeforeEach
    void entrar() {
        when(autenticar.authenticate(BOM)).thenReturn(Optional.of(new AuthenticatedUser(DONO, List.of("USER"),
                UUID.randomUUID(), Instant.parse("2026-01-15T12:15:00Z"))));
        when(criar.create(any())).thenReturn(transacao(List.of("Alfa", "beta")));
        when(editar.update(any())).thenReturn(transacao(List.of()));
        when(buscar.search(any())).thenReturn(Pagina.de(List.of(transacao(List.of("Alfa"))),
                PedidoDePagina.de(0, 20, null, Set.of()), 1));
        when(listar.list(any(), any())).thenReturn(Pagina.de(List.of("Alfa", "beta"),
                PedidoDePagina.de(0, 20, null, Set.of()), 2));
    }

    private static MockHttpServletRequestBuilder comToken(MockHttpServletRequestBuilder pedido) {
        return pedido.header("Authorization", "Bearer " + BOM);
    }

    private static MockHttpServletRequestBuilder criacao(String tags) {
        String corpo = "{\"accountId\":\"" + CONTA + "\",\"amount\":{\"amount\":\"10.00\",\"currency\":\"BRL\"},"
                + "\"direction\":\"DEBIT\",\"bookedAt\":\"2026-01-10T12:00:00Z\",\"description\":\"Teste\""
                + (tags == null ? "" : ",\"tags\":" + tags) + "}";
        return comToken(post(ROTA)).contentType(MediaType.APPLICATION_JSON).content(corpo);
    }

    private static MockHttpServletRequestBuilder edicao(String corpo) {
        return comToken(patch(UMA)).header("If-Match", "\"7\"").contentType(MediaType.APPLICATION_JSON).content(corpo);
    }

    private static String textos(List<String> tags) {
        return tags.stream().map(t -> "\"" + t + "\"").collect(Collectors.joining(",", "[", "]"));
    }

    private List<String> naCriacao(String tags) throws Exception {
        mvc.perform(criacao(tags)).andExpect(status().isCreated());
        ArgumentCaptor<CreateTransaction.Command> comando = ArgumentCaptor.forClass(CreateTransaction.Command.class);
        verify(criar).create(comando.capture());
        org.mockito.Mockito.clearInvocations(criar);
        return comando.getValue().tags();
    }

    private List<String> naEdicao(String corpo) throws Exception {
        mvc.perform(edicao(corpo)).andExpect(status().isOk());
        ArgumentCaptor<UpdateTransaction.Command> comando = ArgumentCaptor.forClass(UpdateTransaction.Command.class);
        verify(editar).update(comando.capture());
        org.mockito.Mockito.clearInvocations(editar);
        return comando.getValue().tags();
    }

    @Test
    void deve_entregar_na_criacao_as_tags_aparadas_em_nfc_e_tratar_ausente_e_nulo_como_nenhuma() throws Exception {
        // prova: o comando · mata: sem strip; sem NFC; ordem ou repetição mexida aqui (quem junta é o banco); null
        // em NullPointerException
        assertThat(naCriacao("[\"  Viagem \",\"Cafe\\u0301\",\"a  b\",\"viagem\"]"))
                .containsExactly("Viagem", "Café", "a  b", "viagem");
        assertThat(naCriacao(null)).isEmpty();
        assertThat(naCriacao("null")).isEmpty();
        assertThat(naCriacao("[]")).isEmpty();
    }

    @Test
    void deve_separar_na_edicao_o_ausente_do_vazio_e_do_nulo() throws Exception {
        // prova: ausente não muda; [] e null limpam; só tags é edição válida · mata: ausente virando lista vazia;
        // null ignorado; {"tags":[]} recusado como corpo sem campos
        assertThat(naEdicao("{\"notes\":\"Teste\"}")).isNull();
        assertThat(naEdicao("{\"tags\":[]}")).isNotNull().isEmpty();
        assertThat(naEdicao("{\"tags\":null}")).isNotNull().isEmpty();
        assertThat(naEdicao("{\"tags\":[\" x \"]}")).containsExactly("x");
    }

    static List<String> aceitas() {
        return List.of(textos(List.of("a".repeat(40))), textos(List.of("😀".repeat(40))),
                textos(List.of("e\\u0301".repeat(40))), textos(List.of(" " + "a".repeat(40) + " ")),
                textos(IntStream.range(0, 10).mapToObj(i -> "t" + i).toList()), "[\"%_\\\\'\"]",
                "[\"👨\\u200d👩\"]");
    }

    @ParameterizedTest
    @MethodSource("aceitas")
    void deve_aceitar_no_limite(String tags) throws Exception {
        // prova: 40 code points depois de aparar e compor, e 10 itens · mata: contar unidades UTF-16; contar antes do
        // strip ou do NFC; teto de 9; recusar ZWJ ou pontuação
        mvc.perform(criacao(tags)).andExpect(status().isCreated());
        mvc.perform(edicao("{\"tags\":" + tags + "}")).andExpect(status().isOk());
    }

    static List<String> recusadas() {
        return List.of(textos(List.of("a".repeat(41))), textos(List.of("😀".repeat(41))), "[\"\"]", "[\"   \"]",
                "[\"boa\",\"\\u200b\"]", "[\"a\\u0000b\"]", "[\"\\u0000\"]", "[\"a\\ud800\"]", "[\"a\\nb\"]",
                "[\"a\\tb\"]", "[\"a\\u202eb\"]", "[\"a\\u2028b\"]", "[null]", "[\"boa\",null]", "[1]", "[true]",
                "[[\"a\"]]", "[{}]", "\"viagem\"", "7", "{}",
                textos(IntStream.range(0, 11).mapToObj(i -> "t" + i).toList()),
                textos(java.util.Collections.nCopies(11, "a")));
    }

    @ParameterizedTest
    @MethodSource("recusadas")
    void deve_recusar_no_campo_tags_sem_criar_nem_editar(String tags) throws Exception {
        // prova: cada forma e cada texto hostil, nos dois corpos, num erro só no campo «tags» · mata: número virando
        // texto; texto solto virando lista; [null] em 500; U+0000 chegando ao banco; 11 repetidas passando
        mvc.perform(criacao(tags)).andExpect(problema(400, "validation", ROTA))
                .andExpect(jsonPath("$.errors.length()").value(1))
                .andExpect(jsonPath("$.errors[0].field").value("tags"));
        mvc.perform(edicao("{\"tags\":" + tags + "}")).andExpect(problema(400, "validation", UMA))
                .andExpect(jsonPath("$.errors[0].field").value("tags"));

        verifyNoInteractions(criar, editar);
    }

    @Test
    void deve_mostrar_tags_sempre_mesmo_vazias() throws Exception {
        // prova: a forma da resposta · mata: campo omitido quando vazio; ordem mexida na resposta
        mvc.perform(criacao(null)).andExpect(jsonPath("$.tags[0]").value("Alfa"))
                .andExpect(jsonPath("$.tags[1]").value("beta"));
        mvc.perform(edicao("{\"tags\":[]}")).andExpect(jsonPath("$.tags").isArray())
                .andExpect(jsonPath("$.tags").isEmpty());
        mvc.perform(comToken(get(ROTA))).andExpect(jsonPath("$.content[0].tags[0]").value("Alfa"));
    }

    private String filtro(String tag) throws Exception {
        mvc.perform(comToken(get(ROTA)).param("tag", tag)).andExpect(status().isOk());
        ArgumentCaptor<SearchTransactions.Query> consulta = ArgumentCaptor.forClass(SearchTransactions.Query.class);
        verify(buscar).search(consulta.capture());
        org.mockito.Mockito.clearInvocations(buscar);
        return consulta.getValue().tag();
    }

    @Test
    void deve_entregar_o_filtro_tag_aparado_em_nfc_e_ignorar_o_em_branco() throws Exception {
        // prova: o filtro vira o que a gravação guarda · mata: parâmetro ignorado; sem strip ou NFC; em branco
        // filtrando; caixa baixada aqui
        assertThat(filtro(" Cafe\u0301 ")).isEqualTo("Café");
        assertThat(filtro("%_")).isEqualTo("%_");
        assertThat(filtro("")).isNull();
        assertThat(filtro("   ")).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"a\u0000", "\u0000", "a\nb", "a\u202eb", "\u200b",
        "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"})
    void deve_recusar_o_filtro_tag_que_nenhuma_tag_pode_ser(String tag) throws Exception {
        // prova: o parâmetro não passa pela regra do corpo JSON · mata: U+0000 chegando ao banco (500); sem teto
        mvc.perform(comToken(get(ROTA)).param("tag", tag)).andExpect(problema(400, "validation", ROTA))
                .andExpect(jsonPath("$.errors[0].field").value("tag"));

        verifyNoInteractions(buscar);
    }

    @Test
    void deve_listar_as_tags_do_dono_do_token_em_paginas() throws Exception {
        // prova: o pedido ao caso de uso e a forma Pagina · mata: dono de parâmetro; padrão desc ou outro size; lista
        // solta; item como texto
        mvc.perform(comToken(get(TAGS)).param("userId", UUID.randomUUID().toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.content[0].name").value("Alfa"))
                .andExpect(jsonPath("$.content[1].name").value("beta"))
                .andExpect(jsonPath("$.page.totalElements").value(2));
        verify(listar).list(DONO, new PedidoDePagina(0, 20, "name", PedidoDePagina.Direcao.ASC));

        mvc.perform(comToken(get(TAGS)).param("page", "2").param("size", "100").param("sort", "name,desc"))
                .andExpect(status().isOk());
        verify(listar).list(DONO, new PedidoDePagina(2, 100, "name", PedidoDePagina.Direcao.DESC));
    }

    @ParameterizedTest
    @ValueSource(strings = {"size=101", "size=0", "page=-1", "sort=id", "sort=name,up"})
    void deve_recusar_a_pagina_fora_do_contrato(String par) throws Exception {
        // prova: os limites de PedidoDePagina · mata: size sem teto; ordem livre
        String[] partes = par.split("=");
        mvc.perform(comToken(get(TAGS)).param(partes[0], partes[1])).andExpect(problema(400, "validation", TAGS))
                .andExpect(jsonPath("$.errors[0].field").value(partes[0]));

        verifyNoInteractions(listar);
    }

    @Test
    void deve_manter_o_texto_das_tags_fora_do_to_string() {
        // prova: tag é dado da pessoa · mata: toString gerado pelo record, na resposta, no comando ou na consulta
        List<String> tags = List.of("test-tag-reservada");
        String textos = transacao(tags).toString() + TransactionResponse.de(transacao(tags))
                + new CreateTransaction.Command(DONO, CONTA, Money.of("1.00", "BRL"), Direction.DEBIT, Instant.EPOCH,
                        "Teste", null, null, null, false, tags, null, null, "203.0.113.7")
                + new UpdateTransaction.Command(DONO, ID, 0, null, null, null, null, null, null, null, null, null,
                        Set.of(), tags, "203.0.113.7")
                + new SearchTransactions.Query(DONO, PedidoDePagina.de(0, 20, null, Set.of()), null, null, null, null,
                        null, null, null, null, null, "test-tag-reservada");

        assertThat(textos).doesNotContain("test-tag-reservada");
    }
}
