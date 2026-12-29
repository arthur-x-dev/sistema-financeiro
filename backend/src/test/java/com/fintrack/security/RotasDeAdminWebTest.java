package com.fintrack.security;

import static com.fintrack.testsupport.ProblemaMatchers.problema;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

import com.fintrack.auth.application.port.in.Authenticate;
import com.fintrack.auth.application.port.in.AuthenticatedUser;
import com.fintrack.testsupport.FundacaoHttpDoSlice;
import exemplo.fundacaohttp.ControladorDeContrato;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.context.MessageSourceAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/**
 * M-0016: a cadeia de segurança guarda o prefixo {@code /api/v1/admin} inteiro, antes de qualquer controller. A fatia não
 * carrega controller de administração: o que se vê é só a regra da cadeia.
 */
@WebMvcTest(controllers = ControladorDeContrato.class)
@Import(FundacaoHttpDoSlice.class)
@ImportAutoConfiguration(MessageSourceAutoConfiguration.class)
@Tag("contrato-http")
@Tag("seguranca")
class RotasDeAdminWebTest {

    private static final String USER = "test-bearer.de-mentira.user";
    private static final String ADMIN = "test-bearer.de-mentira.admin";

    @Autowired
    MockMvc mvc;

    @MockitoBean
    Authenticate autenticar;

    @BeforeEach
    void doisPapeis() {
        when(autenticar.authenticate(USER)).thenReturn(Optional.of(quem(List.of("USER"))));
        when(autenticar.authenticate(ADMIN)).thenReturn(Optional.of(quem(List.of("USER", "ADMIN"))));
    }

    private static AuthenticatedUser quem(List<String> papeis) {
        return new AuthenticatedUser(UUID.randomUUID(), papeis, UUID.randomUUID(),
                Instant.parse("2026-01-15T12:15:00Z"));
    }

    @ParameterizedTest
    @CsvSource({
        "GET,/api/v1/admin/users", "HEAD,/api/v1/admin/users", "POST,/api/v1/admin/users",
        "DELETE,/api/v1/admin/users", "GET,/api/v1/admin/users/", "GET,/api/v1/admin", "GET,/api/v1/admin/nao-existe"})
    void deve_responder_403_forbidden_a_quem_nao_e_admin_em_tudo_sob_admin(String metodo, String caminho)
            throws Exception {
        // prova: papel insuficiente é 403 em todo verbo e caminho do prefixo, exista ou não a rota · mata: regra só no
        // GET; regra só no caminho exato; @PreAuthorize no controller em vez da cadeia; authenticated() sem papel
        var resposta = mvc.perform(request(HttpMethod.valueOf(metodo), caminho)
                .header("Authorization", "Bearer " + USER));
        if (metodo.equals("HEAD")) {
            resposta.andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
        } else {
            resposta.andExpect(problema(403, "forbidden", caminho));
        }
    }

    @ParameterizedTest
    @CsvSource({
        "ADMIN,/api/v1/admin/nao-existe,404,not-found", "USER,/api/v1/administracao,404,not-found",
        "NENHUM,/api/v1/admin/users,401,unauthenticated", "NENHUM,/api/v1/admin/nao-existe,401,unauthenticated"})
    void deve_deixar_o_admin_passar_e_nao_alargar_nem_esconder_o_resto(String papel, String caminho, int status,
            String codigo) throws Exception {
        // prova: o ADMIN atravessa a regra; o prefixo é o segmento «admin», não o texto; sem bearer continua 401 ·
        // mata: denyAll no prefixo; hasRole sem o prefixo ROLE_ certo; /api/v1/admin** ; anônimo virando 403
        var pedido = request(HttpMethod.GET, caminho);
        if (!papel.equals("NENHUM")) {
            pedido.header("Authorization", "Bearer " + (papel.equals("ADMIN") ? ADMIN : USER));
        }
        mvc.perform(pedido).andExpect(problema(status, codigo, caminho));
    }
}
