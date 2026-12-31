package com.fintrack.accounts.api;

import static com.fintrack.testsupport.ProblemaMatchers.problema;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fintrack.accounts.application.port.in.AccountView;
import com.fintrack.accounts.application.port.in.CreateAccount;
import com.fintrack.accounts.application.port.in.CreateAccountCommand;
import com.fintrack.accounts.application.port.in.DeleteAccount;
import com.fintrack.accounts.application.port.in.FindAccount;
import com.fintrack.accounts.application.port.in.Institution;
import com.fintrack.accounts.application.port.in.ListAccounts;
import com.fintrack.accounts.application.port.in.ListInstitutions;
import com.fintrack.accounts.application.port.in.UpdateAccount;
import com.fintrack.accounts.application.port.in.UpdateAccountCommand;
import com.fintrack.accounts.domain.AccountType;
import com.fintrack.auth.application.port.in.Authenticate;
import com.fintrack.auth.application.port.in.AuthenticatedUser;
import com.fintrack.shared.money.Money;
import com.fintrack.shared.paging.Pagina;
import com.fintrack.shared.paging.PedidoDePagina;
import com.fintrack.testsupport.FundacaoHttpDoSlice;
import com.jayway.jsonpath.JsonPath;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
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

/** M-0047: {@code /api/v1/accounts} e {@code /api/v1/institutions} na fatia: o que a rota entrega e o que recusa. */
@WebMvcTest(controllers = {AccountController.class, InstitutionController.class})
@Import(FundacaoHttpDoSlice.class)
@ImportAutoConfiguration(MessageSourceAutoConfiguration.class)
@Tag("contrato-http")
@Tag("seguranca")
class ContasWebTest {

    private static final String ROTA = "/api/v1/accounts";
    private static final String BOM = "test-bearer.de-mentira.bom";
    private static final UUID DONO = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-000000000001");
    private static final UUID CONTA = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-000000000002");
    private static final String UMA = ROTA + "/" + CONTA;
    private static final Instant CRIADA = Instant.parse("2026-01-15T12:00:00Z");
    private static final String BASE =
            "\"type\":\"CHECKING\",\"name\":\"Teste\",\"openingBalance\":{\"amount\":\"1.00\",\"currency\":\"BRL\"}";

    @Autowired
    MockMvc mvc;

    @MockitoBean Authenticate autenticar;
    @MockitoBean CreateAccount criar;
    @MockitoBean FindAccount ler;
    @MockitoBean ListAccounts listar;
    @MockitoBean UpdateAccount editar;
    @MockitoBean DeleteAccount excluir;
    @MockitoBean ListInstitutions instituicoes;

    private static AccountView conta() {
        return new AccountView(CONTA, AccountType.CHECKING, "Teste", null, null, Money.of("1.00", "BRL"),
                Money.of("-2.50", "BRL"), null, null, null, CRIADA, 7);
    }

    @BeforeEach
    void entrar() {
        when(autenticar.authenticate(BOM)).thenReturn(Optional.of(new AuthenticatedUser(DONO, List.of("USER"),
                UUID.randomUUID(), Instant.parse("2026-01-15T12:15:00Z"))));
        when(criar.create(any())).thenReturn(conta());
        when(editar.update(any())).thenReturn(conta());
        when(ler.find(DONO, CONTA)).thenReturn(Optional.of(conta()));
        when(listar.list(any(), any(), any())).thenAnswer(
                i -> Pagina.de(List.of(conta()), i.getArgument(2), 1));
        when(instituicoes.list(any())).thenAnswer(
                i -> Pagina.de(List.of(new Institution(CONTA, "Teste Banco")), i.getArgument(0), 1));
    }

    private static MockHttpServletRequestBuilder comToken(MockHttpServletRequestBuilder pedido) {
        return pedido.header("Authorization", "Bearer " + BOM).with(r -> {
            r.setRemoteAddr("203.0.113.7");
            return r;
        });
    }

    private static MockHttpServletRequestBuilder criacao(String corpo) {
        return comToken(post(ROTA)).contentType(MediaType.APPLICATION_JSON).content(corpo);
    }

    private static MockHttpServletRequestBuilder edicao(String corpo) {
        return comToken(patch(UMA)).header("If-Match", "\"7\"").contentType(MediaType.APPLICATION_JSON).content(corpo);
    }

    private UpdateAccountCommand editado(String corpo) throws Exception {
        mvc.perform(edicao(corpo)).andExpect(status().isOk());
        ArgumentCaptor<UpdateAccountCommand> comando = ArgumentCaptor.forClass(UpdateAccountCommand.class);
        verify(editar).update(comando.capture());
        return comando.getValue();
    }

    @Test
    void deve_criar_com_o_dono_do_token_o_nome_aparado_e_omitir_o_que_nao_tem_valor() throws Exception {
        // prova: o comando e a forma do 201 · mata: userId de fora do token; nome sem strip; campo nulo publicado como
        // null; saldo trocado pela abertura; dinheiro como número
        String corpo = mvc.perform(criacao("{" + BASE.replace("\"Teste\"", "\"  Teste  \"")
                        + ",\"numberLast4\":\"0042\",\"closingDay\":1,\"dueDay\":31}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();

        ArgumentCaptor<CreateAccountCommand> comando = ArgumentCaptor.forClass(CreateAccountCommand.class);
        verify(criar).create(comando.capture());
        assertThat(comando.getValue()).isEqualTo(new CreateAccountCommand(DONO, AccountType.CHECKING, "Teste",
                Money.of("1.00", "BRL"), null, "0042", null, 1, 31, "203.0.113.7"));
        assertThat((Map<String, Object>) JsonPath.read(corpo, "$")).isEqualTo(Map.of("id", CONTA.toString(),
                "type", "CHECKING", "name", "Teste", "openingBalance", Map.of("amount", "1.00", "currency", "BRL"),
                "balance", Map.of("amount", "-2.50", "currency", "BRL"), "version", 7,
                "createdAt", "2026-01-15T12:00:00Z"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"id\":\"0198a1b2-c3d4-7e5f-8a9b-000000000009\"", "\"userId\":\"x\"", "\"version\":9",
        "\"balance\":{\"amount\":\"9.00\",\"currency\":\"BRL\"}", "\"createdAt\":\"2026-01-01T00:00:00Z\"",
        "\"currency\":\"USD\""})
    void deve_recusar_o_campo_que_a_pessoa_nao_manda_sem_criar_nem_editar(String campo) throws Exception {
        // prova: mass assignment (M5) nos dois corpos · mata: campo ignorado em silêncio
        mvc.perform(criacao("{" + BASE + "," + campo + "}")).andExpect(problema(400, "validation", ROTA));
        mvc.perform(edicao("{\"name\":\"Teste\"," + campo + "}")).andExpect(problema(400, "validation", UMA));

        verifyNoInteractions(criar, editar);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "type|\"checking\"", "type|\"BANK\"", "type|0", "type|null", "name|\"\"", "name|\"   \"", "name|null",
        "name|123", "name|\"a\\u0000b\"", "name|\"a\\u202Eb\"", "name|\"a\\nb\"",
        "openingBalance|null", "openingBalance|1.00", "numberLast4|\"123\"", "numberLast4|\"12345\"",
        "numberLast4|\"12a4\"", "numberLast4|\"4111111111111111\"", "numberLast4|\"١٢٣٤\"", "numberLast4|1234",
        "closingDay|0", "closingDay|32", "closingDay|1.5", "closingDay|\"10\"", "dueDay|0", "dueDay|32",
        "institutionId|\"abc\""})
    void deve_recusar_o_valor_invalido_no_proprio_campo_sem_criar(String campo, String valor) throws Exception {
        // prova: cada limite, nos dois lados, e sem coerção de tipo · mata: faixa 0..31 ou 1..30; número inteiro do
        // cartão aceito; dígito não ASCII; número virando texto, texto ou fração virando inteiro; ordinal do enum
        String resto = BASE.replaceAll("\"" + campo + "\":(\"[^\"]*\"|\\{[^}]*}),?", "").replaceAll(",$", "");
        String corpo = "{" + resto + ",\"" + campo + "\":" + valor + "}";

        mvc.perform(criacao(corpo)).andExpect(problema(400, "validation", ROTA))
                .andExpect(jsonPath("$.errors[0].field").value(campo));

        verifyNoInteractions(criar);
    }

    @ParameterizedTest
    @ValueSource(strings = {"type", "name", "openingBalance"})
    void deve_exigir_o_campo_obrigatorio_na_criacao(String campo) throws Exception {
        // prova: ausente é 400 no campo · mata: tipo ou abertura com padrão inventado; NullPointerException em 500
        String corpo = "{" + BASE.replaceAll("\"" + campo + "\":(\"[^\"]*\"|\\{[^}]*}),?", "").replaceAll(",$", "")
                + "}";

        mvc.perform(criacao(corpo)).andExpect(problema(400, "validation", ROTA))
                .andExpect(jsonPath("$.errors[0].field").value(campo));

        verifyNoInteractions(criar);
    }

    @Test
    void deve_devolver_a_etag_na_leitura_e_na_edicao_e_404_no_id_que_nao_e_do_dono() throws Exception {
        // prova: a versão viaja na ETag e o 404 é da rota · mata: ETag sem aspas ou ausente; 200 vazio; 403
        mvc.perform(comToken(get(UMA))).andExpect(status().isOk()).andExpect(header().string("ETag", "\"7\""));
        mvc.perform(edicao("{\"name\":\"Teste\"}")).andExpect(header().string("ETag", "\"7\""));
        String outra = ROTA + "/" + DONO;
        mvc.perform(comToken(get(outra))).andExpect(problema(404, "not-found", outra));
    }

    @Test
    void deve_separar_o_campo_ausente_do_nulo_explicito_na_edicao() throws Exception {
        // prova: ausente fica, null limpa o opcional · mata: null tratado como ausente; ausente tratado como limpar;
        // If-Match ignorado
        UpdateAccountCommand comando = editado("{\"name\":\" Nova \",\"institutionId\":null,\"numberLast4\":null,"
                + "\"creditLimit\":null,\"closingDay\":null,\"dueDay\":null}");

        assertThat(comando).isEqualTo(new UpdateAccountCommand(DONO, CONTA, 7, "Nova", null, null, null, null, null,
                null, Set.of("institutionId", "numberLast4", "creditLimit", "closingDay", "dueDay"), "203.0.113.7"));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"{}|body", "{\"name\":null}|name",
        "{\"openingBalance\":null}|openingBalance", "{\"type\":\"CASH\"}|body", "{\"closingDay\":32}|closingDay",
        "{\"numberLast4\":\"12\"}|numberLast4"})
    void deve_recusar_a_edicao_invalida_sem_gravar(String corpo, String campo) throws Exception {
        // prova: obrigatório não se limpa, tipo não muda, corpo vazio não sobe versão · mata: null em name virando
        // «não mudar»; PATCH vazio aceito; type ignorado
        var resposta = mvc.perform(edicao(corpo)).andExpect(problema(400, "validation", UMA));
        if (!corpo.contains("type")) {
            resposta.andExpect(jsonPath("$.errors[0].field").value(campo));
        }

        verifyNoInteractions(editar);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "7", "W/\"7\"", "\"abc\"", "*"})
    void deve_exigir_o_if_match_na_forma_da_etag(String etag) throws Exception {
        // prova: sem pré-condição válida nada muda · mata: If-Match opcional; curinga aceito
        MockHttpServletRequestBuilder pedido = comToken(patch(UMA)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Teste\"}");
        if (!etag.isEmpty()) {
            pedido.header("If-Match", etag);
        }

        mvc.perform(pedido).andExpect(problema(400, "validation", UMA))
                .andExpect(jsonPath("$.errors[0].field").value("If-Match"));

        verifyNoInteractions(editar);
    }

    @Test
    void deve_excluir_com_204_usando_o_dono_do_token() throws Exception {
        // prova: o que chega ao caso de uso · mata: userId e id trocados; 200 com corpo
        mvc.perform(comToken(delete(UMA))).andExpect(status().isNoContent());

        verify(excluir).delete(DONO, CONTA, "203.0.113.7");
    }

    @Test
    void deve_listar_por_nome_sem_filtro_por_padrao_e_repassar_o_que_vier() throws Exception {
        // prova: os padrões, o filtro e os dois campos ordenáveis · mata: ordem padrão por criação; filtro descartado;
        // type vazio virando 400; version fora do item
        mvc.perform(comToken(get(ROTA))).andExpect(status().isOk()).andExpect(jsonPath("$.content[0].version").value(7))
                .andExpect(jsonPath("$.page.totalElements").value(1));
        verify(listar).list(DONO, null, new PedidoDePagina(0, 20, "name", PedidoDePagina.Direcao.ASC));

        mvc.perform(comToken(get(ROTA)).param("type", "CREDIT_CARD").param("sort", "createdAt,desc").param("page", "2")
                .param("size", "100")).andExpect(status().isOk());
        verify(listar).list(DONO, AccountType.CREDIT_CARD,
                new PedidoDePagina(2, 100, "createdAt", PedidoDePagina.Direcao.DESC));

        mvc.perform(comToken(get(ROTA)).param("type", "").param("sort", "name,desc")).andExpect(status().isOk());
        verify(listar).list(DONO, null, new PedidoDePagina(0, 20, "name", PedidoDePagina.Direcao.DESC));
    }

    @ParameterizedTest
    @CsvSource({"size, 101", "size, 0", "page, -1", "sort, balance", "sort, version", "type, cash", "type, BANK"})
    void deve_recusar_o_parametro_fora_do_contrato_sem_consultar(String parametro, String valor) throws Exception {
        // prova: limites, lista branca e tipo exato · mata: sort livre no ORDER BY; clamp silencioso; 500
        mvc.perform(comToken(get(ROTA)).param(parametro, valor)).andExpect(problema(400, "validation", ROTA))
                .andExpect(jsonPath("$.errors[0].field").value(parametro));

        verifyNoInteractions(listar);
    }

    @Test
    void deve_listar_as_instituicoes_por_nome_so_com_id_e_nome() throws Exception {
        // prova: a ordem padrão e a forma do item · mata: ispb ou logoUrl publicados; lista sem paginação
        String corpo = mvc.perform(comToken(get("/api/v1/institutions"))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        verify(instituicoes).list(new PedidoDePagina(0, 20, "name", PedidoDePagina.Direcao.ASC));
        assertThat((List<Map<String, Object>>) JsonPath.read(corpo, "$.content"))
                .containsExactly(Map.of("id", CONTA.toString(), "name", "Teste Banco"));
    }

    @Test
    void deve_publicar_a_conexao_so_na_conta_conectada() throws Exception {
        // prova: a mudança aditiva do contrato · mata: campo ausente na conectada; null publicado na manual
        UUID conexao = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-000000000009");
        mvc.perform(comToken(get(UMA))).andExpect(status().isOk())
                .andExpect(jsonPath("$.bankConnectionId").doesNotExist());
        when(ler.find(DONO, CONTA)).thenReturn(Optional.of(new AccountView(CONTA, AccountType.CHECKING, "Teste", null,
                null, Money.of("1.00", "BRL"), Money.of("1.00", "BRL"), null, null, null, CRIADA, 7, conexao)));

        mvc.perform(comToken(get(UMA))).andExpect(status().isOk())
                .andExpect(jsonPath("$.bankConnectionId").value(conexao.toString()));
    }
}
