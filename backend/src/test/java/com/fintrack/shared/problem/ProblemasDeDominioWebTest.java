package com.fintrack.shared.problem;

import static com.fintrack.testsupport.ProblemaMatchers.problema;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;

import com.fintrack.testsupport.FundacaoHttpDoSlice;
import com.jayway.jsonpath.JsonPath;
import exemplo.fundacaohttp.ControladorDeContrato;
import exemplo.fundacaohttp.ControladorDeDominio;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.context.MessageSourceAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * As exceções de domínio do kernel viram {@code ProblemDetail} (ADR-0001 seção 2): {@code RecursoNaoEncontradoException}
 * → 404 {@code not-found} (é também a resposta para «recurso de outro usuário»: nunca 403), {@code ConflitoException}
 * → 409 {@code conflict}, {@code LimiteExcedidoException(Duration)} → 429 {@code rate-limited} com {@code Retry-After}
 * em segundos inteiros, arredondado para cima e nunca menor que 1. Depende das classes de produção de
 * {@code com.fintrack.shared.problem}, que ainda não existem: o vermelho de hoje é de compilação.
 */
@WebMvcTest(controllers = ControladorDeContrato.class)
@Import({FundacaoHttpDoSlice.class, ControladorDeDominio.class})
@ImportAutoConfiguration(MessageSourceAutoConfiguration.class)
@Tag("contrato-http")
@WithMockUser
class ProblemasDeDominioWebTest {

    private static final String BASE = "/api/v1/exemplo-dominio";

    @Autowired
    MockMvc mvc;

    @Test
    void deve_responder_404_not_found_sem_o_id_no_detalhe_quando_o_recurso_nao_existe_ou_e_de_outro_usuario() throws Exception {
        // dado: UUIDs fixos com «403» de propósito (M-0028). Sorteados, um «403» ao acaso no instance ou no correlationId
        // derrubava o teste; fixos, procurar no corpo inteiro falha sempre, e não uma vez em cem.
        String id = "00000000-0000-403c-8000-000000000000";
        String correlationId = "11111111-1111-403c-8111-111111111111";

        // quando
        MvcResult r = mvc.perform(get(BASE + "/itens/" + id).header("X-Correlation-Id", correlationId))

                // então: o mesmo corpo para «não existe» e «é de outro» (ADR-0001: não revelar existência)
                .andExpect(problema(404, "not-found", BASE + "/itens/" + id))
                .andReturn();
        // instance e correlationId saem da busca: o matcher acima já os confere por igualdade. Todo o resto do corpo,
        // inclusive campo que não devia existir, é varrido.
        Map<String, Object> corpo = JsonPath.read(r.getResponse().getContentAsString(), "$");
        corpo.remove("instance");
        corpo.remove("correlationId");
        assertThat(corpo.toString()).doesNotContain("403", "forbidden", "outro usuário");
        assertThat(com.fintrack.testsupport.Mensagens.ptBr("problem.not-found.detail")).doesNotContain(id);
    }

    @Test
    void deve_responder_409_conflict_quando_o_dominio_lanca_conflito() throws Exception {
        mvc.perform(post(BASE + "/conflito")).andExpect(problema(409, "conflict", BASE + "/conflito"));
    }

    @Test
    void deve_responder_403_forbidden_quando_a_regra_de_negocio_proibe_e_nunca_revelar_o_motivo() throws Exception {
        // M-0006: o cadastro fechado (D1) é uma proibição de regra, não de papel nem de credencial. O kernel a traduz em
        // 403 mesmo para chamador anônimo (a exceção do Spring Security viraria 401); aqui, com usuário, o corpo é o
        // do catálogo e nada além dele. O caso anônimo é provado em CadastroWebTest e em PrimeiroUsuarioAdminIT.
        MvcResult r = mvc.perform(get(BASE + "/proibido"))
                .andExpect(problema(403, "forbidden", BASE + "/proibido")).andReturn();
        assertThat(r.getResponse().getHeader("Retry-After")).isNull();
    }

    @Test
    void deve_responder_429_rate_limited_com_retry_after_em_segundos_quando_o_limite_estoura() throws Exception {
        mvc.perform(get(BASE + "/limite/30"))
                .andExpect(problema(429, "rate-limited", BASE + "/limite/30"))
                .andExpect(header().string("Retry-After", "30"));
    }

    @Test
    void deve_arredondar_o_retry_after_para_cima_quando_a_espera_nao_e_inteira() throws Exception {
        mvc.perform(get(BASE + "/limite-ms/1500")).andExpect(header().string("Retry-After", "2"));
        mvc.perform(get(BASE + "/limite-ms/59001")).andExpect(header().string("Retry-After", "60"));
    }

    @Test
    void deve_mandar_retry_after_de_pelo_menos_1_quando_a_espera_e_zero_ou_menor_que_um_segundo() throws Exception {
        // dado: Retry-After: 0 faz o cliente repetir de imediato e estourar o limite de novo
        mvc.perform(get(BASE + "/limite/0")).andExpect(header().string("Retry-After", "1"));
        mvc.perform(get(BASE + "/limite-ms/1")).andExpect(header().string("Retry-After", "1"));
    }

    @Test
    void deve_mandar_no_store_quando_a_resposta_e_o_429() throws Exception {
        MvcResult r = mvc.perform(get(BASE + "/limite/30")).andReturn();

        assertThat(r.getResponse().getHeader("Cache-Control")).containsIgnoringCase("no-store");
    }

    @Test
    void deve_nao_mandar_retry_after_quando_o_erro_nao_e_429() throws Exception {
        MvcResult r = mvc.perform(post(BASE + "/conflito")).andReturn();

        assertThat(r.getResponse().getHeader("Retry-After")).isNull();
    }
}
