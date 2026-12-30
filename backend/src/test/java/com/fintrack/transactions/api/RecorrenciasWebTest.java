package com.fintrack.transactions.api;

import static com.fintrack.testsupport.ProblemaMatchers.problema;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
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

import com.fintrack.auth.application.port.in.Authenticate;
import com.fintrack.auth.application.port.in.AuthenticatedUser;
import com.fintrack.shared.money.Money;
import com.fintrack.shared.paging.Pagina;
import com.fintrack.shared.paging.PedidoDePagina;
import com.fintrack.testsupport.FundacaoHttpDoSlice;
import com.fintrack.transactions.application.port.in.CreateRecurrence;
import com.fintrack.transactions.application.port.in.DeleteRecurrence;
import com.fintrack.transactions.application.port.in.ListRecurrences;
import com.fintrack.transactions.application.port.in.Recurrence;
import com.fintrack.transactions.application.port.in.UpdateRecurrence;
import com.fintrack.transactions.domain.Direction;
import com.fintrack.transactions.domain.Frequency;
import com.fintrack.transactions.domain.Schedule;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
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
import org.springframework.test.web.servlet.ResultActions;

/** M-0056: o formato das quatro rotas de recorrência. */
@WebMvcTest(controllers = RecurrenceController.class)
@Import(FundacaoHttpDoSlice.class)
@ImportAutoConfiguration(MessageSourceAutoConfiguration.class)
@Tag("contrato-http")
@Tag("seguranca")
class RecorrenciasWebTest {

    private static final String ROTA = "/api/v1/recurrences";
    private static final String BOM = "test-bearer.de-mentira.bom";
    private static final UUID DONO = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-000000000001");
    private static final UUID ID = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-000000000002");
    private static final UUID CONTA = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-000000000003");
    private static final String UMA = ROTA + "/" + ID;
    private static final String BASE = "{\"accountId\":\"" + CONTA + "\",\"amount\":{\"amount\":\"30.00\","
            + "\"currency\":\"BRL\"},\"direction\":\"DEBIT\",\"description\":\"test-descricao-reservada\","
            + "\"frequency\":\"MONTHLY\",\"startDate\":\"2026-02-10\"}";

    @Autowired
    MockMvc mvc;

    @MockitoBean Authenticate autenticar;
    @MockitoBean CreateRecurrence criar;
    @MockitoBean ListRecurrences listar;
    @MockitoBean UpdateRecurrence editar;
    @MockitoBean DeleteRecurrence excluir;

    private static Recurrence recorrencia(String proxima, String fim) {
        return new Recurrence(ID, CONTA, Money.of("30.00", "BRL"), Direction.DEBIT, "test-descricao-reservada", null,
                null, Schedule.of(Frequency.MONTHLY, LocalDate.parse(proxima)), LocalDate.parse(proxima),
                fim == null ? null : LocalDate.parse(fim), Instant.parse("2026-01-15T12:00:00Z"), 3);
    }

    @BeforeEach
    void entrar() {
        when(autenticar.authenticate(BOM)).thenReturn(Optional.of(new AuthenticatedUser(DONO, List.of("USER"),
                UUID.randomUUID(), Instant.parse("2026-01-15T12:15:00Z"))));
        when(criar.create(any())).thenReturn(recorrencia("2026-02-10", null));
        when(editar.update(any())).thenReturn(recorrencia("2026-02-10", "2026-12-10"));
    }

    private ResultActions criacao(String corpo) throws Exception {
        return mvc.perform(post(ROTA).header("Authorization", "Bearer " + BOM).contentType(MediaType.APPLICATION_JSON)
                .content(corpo));
    }

    private ResultActions edicao(String corpo, String etag) throws Exception {
        var pedido = patch(UMA).header("Authorization", "Bearer " + BOM).contentType(MediaType.APPLICATION_JSON)
                .content(corpo);
        return mvc.perform(etag == null ? pedido : pedido.header("If-Match", etag));
    }

    private static String com(String campo, String valor) {
        String sem = BASE.replaceFirst(",?\"" + campo + "\":(\\{[^}]*}|\"[^\"]*\")", "").replace("{,", "{");
        return valor == null ? sem : sem.substring(0, sem.length() - 1) + ",\"" + campo + "\":" + valor + "}";
    }

    @Test
    void deve_entregar_o_pedido_e_responder_sem_os_campos_vazios() throws Exception {
        // prova: campos, omissão e nada além · mata: campo trocado; null no JSON; user_id ou dia interno na resposta
        criacao(BASE).andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(ID.toString()))
                .andExpect(jsonPath("$.accountId").value(CONTA.toString()))
                .andExpect(jsonPath("$.amount.amount").value("30.00"))
                .andExpect(jsonPath("$.direction").value("DEBIT"))
                .andExpect(jsonPath("$.description").value("test-descricao-reservada"))
                .andExpect(jsonPath("$.frequency").value("MONTHLY"))
                .andExpect(jsonPath("$.nextDate").value("2026-02-10"))
                .andExpect(jsonPath("$.version").value(3))
                .andExpect(jsonPath("$.createdAt").value("2026-01-15T12:00:00Z"))
                .andExpect(jsonPath("$.length()").value(9));

        ArgumentCaptor<CreateRecurrence.Command> c = ArgumentCaptor.forClass(CreateRecurrence.Command.class);
        verify(criar).create(c.capture());
        assertThat(c.getValue().userId()).isEqualTo(DONO);
        assertThat(c.getValue().startDate()).isEqualTo(LocalDate.parse("2026-02-10"));
        assertThat(c.getValue().endDate()).isNull();
        assertThat(c.getValue().frequency()).isEqualTo(Frequency.MONTHLY);
        assertThat(c.getValue().toString()).doesNotContain("test-descricao-reservada", "30.00");
    }

    @Test
    void deve_omitir_a_proxima_data_da_recorrencia_encerrada() throws Exception {
        // prova: depois do fim não há próxima · mata: publicar uma data que nunca acontece; omitir a do dia do fim
        when(criar.create(any())).thenReturn(recorrencia("2026-02-10", "2026-02-09"));
        criacao(BASE).andExpect(jsonPath("$.nextDate").doesNotExist())
                .andExpect(jsonPath("$.endDate").value("2026-02-09"));

        when(criar.create(any())).thenReturn(recorrencia("2026-02-10", "2026-02-10"));
        criacao(BASE).andExpect(jsonPath("$.nextDate").value("2026-02-10"));
    }

    @ParameterizedTest
    @CsvSource(delimiter = ';', value = {
        "startDate;\"2026-02-30\"", "startDate;\"2026-2-1\"", "startDate;\"+12026-02-01\"",
        "startDate;\"2026-02-01T00:00:00Z\"", "startDate;\"\"", "startDate;20260201", "startDate;[2026,2,1]",
        "startDate;null", "endDate;\"31/12/2026\"", "endDate;1", "frequency;\"monthly\"", "frequency;\"DAILY\"",
        "frequency;1", "frequency;null", "direction;\"debit\"", "direction;0", "description;\"  \"",
        "description;null", "description;1", "amount;null", "accountId;null"})
    void deve_recusar_a_forma_errada_no_campo(String campo, String valor) throws Exception {
        // prova: entrada estrita · mata: conversão do Jackson (número, array, índice do enum); campo trocado
        criacao(com(campo, valor)).andExpect(problema(400, "validation", ROTA)).andExpect(jsonPath("$.errors[0].field")
                .value(org.hamcrest.Matchers.startsWith(campo)));
        verifyNoInteractions(criar);
    }

    @ParameterizedTest
    @ValueSource(strings = {"nextDate", "userId", "version", "installments", "notes"})
    void deve_recusar_o_campo_que_a_pessoa_nao_manda(String campo) throws Exception {
        // prova: nada de campo extra · mata: campo desconhecido ignorado
        criacao(com(campo, "1")).andExpect(problema(400, "validation", ROTA));
        edicao("{\"" + campo + "\":1}", "\"3\"").andExpect(problema(400, "validation", UMA));
        verifyNoInteractions(criar, editar);
    }

    @Test
    void deve_distinguir_o_ausente_do_null_na_edicao_e_devolver_a_etag() throws Exception {
        // prova: PATCH parcial · mata: null igual a ausente; versão do If-Match perdida; sem ETag
        edicao("{\"endDate\":null,\"categoryId\":null,\"frequency\":\"WEEKLY\"}", "\"3\"").andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"3\""))
                .andExpect(jsonPath("$.endDate").value("2026-12-10"));

        ArgumentCaptor<UpdateRecurrence.Command> c = ArgumentCaptor.forClass(UpdateRecurrence.Command.class);
        verify(editar).update(c.capture());
        assertThat(c.getValue().id()).isEqualTo(ID);
        assertThat(c.getValue().expectedVersion()).isEqualTo(3);
        assertThat(c.getValue().cleared()).isEqualTo(Set.of("endDate", "categoryId"));
        assertThat(c.getValue().frequency()).isEqualTo(Frequency.WEEKLY);
        assertThat(c.getValue().amount()).isNull();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', nullValues = "-", value = {
        "{\"description\":\"Nova\"}|-", "{\"description\":\"Nova\"}|3", "{\"description\":\"Nova\"}|W/\"3\"",
        "{}|\"3\"", "{\"amount\":null}|\"3\"", "{\"accountId\":null}|\"3\"", "{\"direction\":null}|\"3\"",
        "{\"frequency\":null}|\"3\"", "{\"description\":null}|\"3\"", "{\"startDate\":\"2026-02-01\"}|\"3\"",
        "{\"endDate\":\"2026-13-01\"}|\"3\""})
    void deve_recusar_a_edicao_mal_formada(String corpo, String etag) throws Exception {
        // prova: If-Match, corpo vazio e obrigatório nulo · mata: editar sem versão; ETag fraca; null aceito
        edicao(corpo, etag).andExpect(problema(400, "validation", UMA));
        verifyNoInteractions(editar);
    }

    @Test
    void deve_paginar_pela_proxima_data_por_padrao_e_recusar_ordem_desconhecida() throws Exception {
        // prova: página e ordem · mata: padrão por id; ordem por valor aceita
        when(listar.list(eq(DONO), any())).thenReturn(Pagina.de(List.of(recorrencia("2026-02-10", null)),
                PedidoDePagina.de(0, 20, "nextDate,asc", Set.of("nextDate")), 1));

        mvc.perform(get(ROTA).header("Authorization", "Bearer " + BOM)).andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].version").value(3))
                .andExpect(jsonPath("$.page.totalElements").value(1));
        ArgumentCaptor<PedidoDePagina> pagina = ArgumentCaptor.forClass(PedidoDePagina.class);
        verify(listar).list(eq(DONO), pagina.capture());
        assertThat(pagina.getValue().campo()).isEqualTo("nextDate");
        assertThat(pagina.getValue().direcao()).isEqualTo(PedidoDePagina.Direcao.ASC);

        mvc.perform(get(ROTA + "?sort=amount").header("Authorization", "Bearer " + BOM))
                .andExpect(problema(400, "validation", ROTA));
    }

    @Test
    void deve_responder_204_na_exclusao_e_401_sem_token() throws Exception {
        // prova: DELETE sem If-Match; dono do token · mata: exigir versão; rota pública
        mvc.perform(delete(UMA).header("Authorization", "Bearer " + BOM)).andExpect(status().isNoContent());
        verify(excluir).delete(eq(DONO), eq(ID), any());

        mvc.perform(get(ROTA)).andExpect(problema(401, "unauthenticated", ROTA));
    }
}
