package com.fintrack.users.api;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fintrack.auth.application.port.in.Authenticate;
import com.fintrack.auth.application.port.in.AuthenticatedUser;
import com.fintrack.testsupport.FundacaoHttpDoSlice;
import com.fintrack.users.application.port.in.DataExport;
import com.fintrack.users.application.port.in.DataExportStatus;
import com.fintrack.users.application.port.in.FindDataExport;
import java.time.Instant;
import java.util.List;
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

/** M-0034, {@code GET /api/v1/users/me/data-exports/{id}} na fatia: continua só com o bearer, pelo dono dele. */
@WebMvcTest(controllers = DataExportController.class)
@Import(FundacaoHttpDoSlice.class)
@ImportAutoConfiguration(MessageSourceAutoConfiguration.class)
@Tag("contrato-http")
@Tag("lgpd")
class LeituraDeExportacaoWebTest {

    private static final String BOM = "test-bearer.de-mentira.bom";
    private static final UUID ANA = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b");
    private static final UUID ID = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5c");
    private static final Instant PEDIDO = Instant.parse("2026-01-15T12:00:00Z");

    @Autowired
    MockMvc mvc;

    @MockitoBean
    Authenticate autenticar;

    @MockitoBean
    FindDataExport leitura;

    @Test
    void deve_entregar_o_export_pronto_do_dono_do_bearer_com_os_dados_como_json() throws Exception {
        // prova: a leitura segue só com o bearer e busca pelo dono · mata: corpo vazio; id de fora do Principal; dados
        // como texto escapado
        when(autenticar.authenticate(BOM)).thenReturn(Optional.of(new AuthenticatedUser(ANA, List.of("USER"),
                UUID.randomUUID(), Instant.parse("2026-01-15T12:15:00Z"))));
        when(leitura.find(ANA, ID)).thenReturn(new DataExport(ID, DataExportStatus.READY, PEDIDO,
                PEDIDO.plusSeconds(60), PEDIDO.plusSeconds(120), "{\"users\":[]}"));

        mvc.perform(get("/api/v1/users/me/data-exports/" + ID).header("Authorization", "Bearer " + BOM))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(ID.toString()))
                .andExpect(jsonPath("$.status").value("READY"))
                .andExpect(jsonPath("$.data.users").isArray());
    }
}
