package com.fintrack.users.api;

import static com.fintrack.testsupport.ProblemaMatchers.problema;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fintrack.auth.application.port.in.Authenticate;
import com.fintrack.auth.application.port.in.AuthenticatedUser;
import com.fintrack.testsupport.FundacaoHttpDoSlice;
import com.fintrack.users.application.port.in.FindProfile;
import com.fintrack.users.application.port.in.UpdateProfile;
import com.fintrack.users.application.port.in.UserProfile;
import com.jayway.jsonpath.JsonPath;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.context.MessageSourceAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/** M-0029, {@code GET /api/v1/users/me} na fatia: o que sai, de quem é e o que acontece sem o usuário. */
@WebMvcTest(controllers = MeController.class)
@Import(FundacaoHttpDoSlice.class)
@ImportAutoConfiguration(MessageSourceAutoConfiguration.class)
@Tag("contrato-http")
@Tag("seguranca")
class MeWebTest {

    private static final String ROTA = "/api/v1/users/me";
    private static final String BOM = "test-bearer.de-mentira.bom";
    private static final UUID ANA = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b");
    private static final UUID BIA = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-000000000002");
    private static final UserProfile PERFIL = new UserProfile(ANA, "test-ana@exemplo.com", "Teste Ana",
            List.of("USER"), "pt-BR", "America/Sao_Paulo", 7);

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
    }

    @Test
    void deve_mandar_a_versao_como_ETag_forte_no_get() throws Exception {
        // prova: o cliente tem o que pôr no If-Match (M-0012) · mata: sem ETag; ETag fraca; versão no corpo
        anaEntrou();
        when(perfis.find(any())).thenReturn(Optional.of(PERFIL));

        mvc.perform(get(ROTA).header("Authorization", "Bearer " + BOM))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"7\""));
    }

    @Test
    void deve_devolver_exatamente_os_seis_campos_do_perfil_sem_cache_quando_o_bearer_vale() throws Exception {
        // prova: forma do corpo e no-store · mata: campo a mais (status, version, hash); campo trocado
        anaEntrou();
        when(perfis.find(any())).thenReturn(Optional.of(PERFIL));

        MvcResult r = mvc.perform(get(ROTA).header("Authorization", "Bearer " + BOM))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
                .andReturn();

        Map<String, Object> corpo = JsonPath.read(r.getResponse().getContentAsString(), "$");
        assertThat(corpo).containsExactlyInAnyOrderEntriesOf(Map.of("id", ANA.toString(), "email",
                "test-ana@exemplo.com", "displayName", "Teste Ana", "roles", List.of("USER"), "locale", "pt-BR",
                "timezone", "America/Sao_Paulo"));
        verify(perfis).find(ANA);
    }

    @Test
    void deve_usar_o_id_do_token_quando_o_pedido_traz_outro_id() throws Exception {
        // prova: o usuário só vê a si mesmo · mata: id lido de parâmetro ou cabeçalho
        anaEntrou();
        when(perfis.find(any())).thenReturn(Optional.of(PERFIL));

        mvc.perform(get(ROTA).param("id", BIA.toString()).param("userId", BIA.toString())
                .header("X-User-Id", BIA.toString()).header("Authorization", "Bearer " + BOM))
                .andExpect(status().isOk());

        verify(perfis).find(ANA);
    }

    @Test
    void deve_responder_401_quando_o_usuario_some_entre_a_autenticacao_e_a_leitura() throws Exception {
        // prova: nunca 500 nem 404 · mata: Optional.get() sem olhar
        anaEntrou();
        when(perfis.find(any())).thenReturn(Optional.empty());

        mvc.perform(get(ROTA).header("Authorization", "Bearer " + BOM))
                .andExpect(problema(401, "unauthenticated", ROTA));
    }

    @Test
    void deve_responder_401_sem_ler_o_perfil_quando_nao_ha_bearer() throws Exception {
        // prova: rota USER · mata: rota no permitAll
        mvc.perform(get(ROTA)).andExpect(problema(401, "unauthenticated", ROTA));
        verifyNoInteractions(perfis);
    }

    @Test
    void deve_deixar_email_e_nome_fora_do_to_string_quando_o_perfil_e_impresso() {
        // prova: LGPD, o record não vaza em log · mata: toString gerado
        assertThat(PERFIL.toString()).doesNotContain("test-ana").doesNotContain("Teste Ana");
    }
}
