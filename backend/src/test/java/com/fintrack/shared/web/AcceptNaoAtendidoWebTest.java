package com.fintrack.shared.web;

import static com.fintrack.testsupport.ProblemaMatchers.problema;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fintrack.accounts.application.port.in.CreateAccount;
import com.fintrack.accounts.application.port.in.DeleteAccount;
import com.fintrack.accounts.application.port.in.FindAccount;
import com.fintrack.accounts.application.port.in.ListAccounts;
import com.fintrack.accounts.application.port.in.ListInstitutions;
import com.fintrack.accounts.application.port.in.UpdateAccount;
import com.fintrack.auth.application.port.in.Authenticate;
import com.fintrack.auth.application.port.in.AuthenticatedUser;
import com.fintrack.auth.application.port.in.ChangeOwnPassword;
import com.fintrack.auth.application.port.in.DeleteOwnAccount;
import com.fintrack.auth.application.port.in.LimiteDoCadastro;
import com.fintrack.auth.application.port.in.Login;
import com.fintrack.auth.application.port.in.LoginResult;
import com.fintrack.auth.application.port.in.Logout;
import com.fintrack.auth.application.port.in.Refresh;
import com.fintrack.auth.application.port.in.RequestOwnDataExport;
import com.fintrack.auth.application.port.in.RequestPasswordReset;
import com.fintrack.auth.application.port.in.ResetPassword;
import com.fintrack.testsupport.BytesDeAnexo;
import com.fintrack.testsupport.FundacaoHttpDoSlice;
import com.fintrack.transactions.application.port.in.CategorizeTransaction;
import com.fintrack.transactions.application.port.in.CreateTransaction;
import com.fintrack.transactions.application.port.in.DeleteTransaction;
import com.fintrack.transactions.application.port.in.SearchTransactions;
import com.fintrack.transactions.application.port.in.FindTransaction;
import com.fintrack.transactions.application.port.in.UpdateTransaction;
import com.fintrack.users.application.port.in.FindDataExport;
import com.fintrack.users.application.port.in.FindProfile;
import com.fintrack.users.application.port.in.GrantConsent;
import com.fintrack.users.application.port.in.ListConsents;
import com.fintrack.users.application.port.in.ListUsers;
import com.fintrack.users.application.port.in.RegisterUser;
import com.fintrack.users.application.port.in.RevokeConsent;
import com.fintrack.users.application.port.in.UpdateProfile;
import jakarta.servlet.http.Cookie;
import java.lang.reflect.ParameterizedType;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.context.MessageSourceAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.context.annotation.Import;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.stereotype.Controller;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * M-0044: o {@code Accept} que a rota não atende é recusado ANTES de o handler rodar. Todas as rotas de produto, com os
 * controllers reais e todo caso de uso dublado: «sem efeito» é «nenhum caso de uso chamado». Rota nova sem linha na
 * tabela, ou controller novo fora da fatia, reprova.
 */
@WebMvcTest(controllers = {
    com.fintrack.auth.api.CadastroController.class, com.fintrack.auth.api.ChangePasswordController.class,
    com.fintrack.auth.api.ExclusaoDeContaController.class, com.fintrack.auth.api.LoginController.class,
    com.fintrack.auth.api.LogoutController.class, com.fintrack.auth.api.PasswordResetController.class,
    com.fintrack.auth.api.PedidoDeExportacaoController.class, com.fintrack.auth.api.RefreshController.class,
    com.fintrack.users.api.ConsentController.class,
    com.fintrack.users.api.DataExportController.class, com.fintrack.users.api.MeController.class,
    com.fintrack.users.api.admin.AdminUsersController.class,
    com.fintrack.accounts.api.AccountController.class, com.fintrack.accounts.api.InstitutionController.class,
    com.fintrack.categories.api.CategoryController.class,
    com.fintrack.transactions.api.TransactionController.class,
    com.fintrack.categories.api.CategoryRuleController.class,
    com.fintrack.transactions.api.TagController.class,
    com.fintrack.transactions.api.TransferController.class,
    com.fintrack.transactions.api.attachments.AttachmentController.class,
    com.fintrack.transactions.api.RecurrenceController.class,
    com.fintrack.integrations.api.BankConnectionController.class,
    com.fintrack.integrations.api.IntegrationProviderController.class,
    com.fintrack.integrations.api.WebhookController.class})
@Import(FundacaoHttpDoSlice.class)
@ImportAutoConfiguration(MessageSourceAutoConfiguration.class)
@Tag("contrato-http")
class AcceptNaoAtendidoWebTest {

    private static final String BEARER = "test-bearer.de-mentira.admin";
    private static final String ILEGIVEL = ";;;";
    private static final String XML = "application/xml";
    private static final String ANEXOS = "/api/v1/transactions/{id}/attachments";

    /** Uma requisição válida por rota; {@code corpo}: a resposta de sucesso tem corpo. */
    private record Rota(String metodo, String padrao, String caminho, String json, boolean corpo) {

        String chave() {
            return metodo + " " + padrao;
        }

        @Override
        public String toString() {
            return chave();
        }

        AbstractMockHttpServletRequestBuilder<?> pedido() {
            // M-0057: o envio do comprovante é multipart
            AbstractMockHttpServletRequestBuilder<?> pedido = (chave().equals("POST " + ANEXOS)
                    ? multipart(caminho).file(new MockMultipartFile("file", BytesDeAnexo.pdf()))
                    : request(HttpMethod.valueOf(metodo), caminho))
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + BEARER);
            if (json != null) {
                pedido.contentType(MediaType.APPLICATION_JSON).content(json);
            }
            if (padrao.equals("/api/v1/auth/refresh")) {
                pedido.cookie(new Cookie("fintrack_rt", "test-refresh-apresentado"));
            }
            if (metodo.equals("PATCH") || padrao.endsWith("/category")) {
                pedido.header(HttpHeaders.IF_MATCH, "\"1\"");
            }
            return pedido;
        }
    }

    private static Rota rota(String metodo, String padrao, String json, boolean corpo) {
        return new Rota(metodo, padrao, padrao.replace("{id}", "0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b")
                .replace("{attachmentId}", "0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5c")
                .replace("{purpose}", "BANK_SHARING").replace("{provider}", "simulado"), json, corpo);
    }

    private static final List<Rota> ROTAS = List.of(
            rota("POST", "/api/v1/auth/register", """
                    {"email": "test-ana@exemplo.com", "password": "test-senha-longa-12345", "displayName": "Ana",
                     "consents": ["TERMS", "DATA_PROCESSING"]}""", true),
            rota("POST", "/api/v1/auth/login", """
                    {"email": "test-ana@exemplo.com", "password": "test-senha-longa-12345"}""", true),
            rota("POST", "/api/v1/auth/refresh", null, true),
            rota("POST", "/api/v1/auth/logout", null, false),
            rota("POST", "/api/v1/auth/password/forgot", """
                    {"email": "test-ana@exemplo.com"}""", false),
            rota("POST", "/api/v1/auth/password/reset", """
                    {"token": "test-token-do-link", "password": "test-senha-longa-12345"}""", false),
            rota("GET", "/api/v1/users/me", null, true),
            rota("PATCH", "/api/v1/users/me", """
                    {"displayName": "Ana"}""", true),
            rota("DELETE", "/api/v1/users/me", """
                    {"currentPassword": "test-senha-longa-12345"}""", false),
            rota("PUT", "/api/v1/users/me/password", """
                    {"currentPassword": "test-senha-longa-12345", "newPassword": "test-outra-senha-45678"}""", true),
            rota("GET", "/api/v1/users/me/consents", null, true),
            rota("POST", "/api/v1/users/me/consents", """
                    {"purpose": "BANK_SHARING", "policyVersion": "v1"}""", true),
            rota("DELETE", "/api/v1/users/me/consents/{purpose}", null, false),
            rota("POST", "/api/v1/users/me/data-exports", """
                    {"currentPassword": "test-senha-longa-12345"}""", true),
            rota("GET", "/api/v1/users/me/data-exports/{id}", null, true),
            rota("GET", "/api/v1/admin/users", null, true),
            rota("GET", "/api/v1/institutions", null, true),
            rota("GET", "/api/v1/accounts", null, true),
            rota("POST", "/api/v1/accounts", """
                    {"type": "CASH", "name": "Teste", "openingBalance": {"amount": "1.00", "currency": "BRL"}}""", true),
            rota("GET", "/api/v1/accounts/{id}", null, true),
            rota("PATCH", "/api/v1/accounts/{id}", """
                    {"name": "Teste"}""", true),
            rota("DELETE", "/api/v1/accounts/{id}", null, false),
            rota("GET", "/api/v1/transactions", null, true),
            rota("GET", "/api/v1/categories", null, true),
            rota("POST", "/api/v1/categories", """
                    {"name": "Teste", "kind": "EXPENSE"}""", true),
            rota("PATCH", "/api/v1/categories/{id}", """
                    {"name": "Teste"}""", true),
            rota("DELETE", "/api/v1/categories/{id}", null, false),
            rota("POST", "/api/v1/transactions", """
                    {"accountId": "0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b", "amount": {"amount": "1.00",
                    "currency": "BRL"}, "direction": "DEBIT", "bookedAt": "2026-01-10T12:00:00Z",
                    "description": "Teste"}""", true),
            rota("GET", "/api/v1/transactions/{id}", null, true),
            rota("PATCH", "/api/v1/transactions/{id}", """
                    {"notes": "Teste"}""", true),
            rota("DELETE", "/api/v1/transactions/{id}", null, false),
            rota("GET", "/api/v1/category-rules", null, true),
            rota("POST", "/api/v1/category-rules", """
                    {"matchField": "DESCRIPTION", "matchType": "CONTAINS", "pattern": "Teste",
                     "categoryId": "0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b"}""", true),
            rota("PATCH", "/api/v1/category-rules/{id}", """
                    {"priority": 1}""", true),
            rota("DELETE", "/api/v1/category-rules/{id}", null, false),
            rota("PUT", "/api/v1/transactions/{id}/category", """
                    {"categoryId": "0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b"}""", true),
            rota("GET", "/api/v1/tags", null, true),
            rota("POST", "/api/v1/transfers", """
                    {"fromAccountId": "0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b",
                     "toAccountId": "0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5c",
                     "amount": {"amount": "1.00", "currency": "BRL"}, "bookedAt": "2026-01-10T12:00:00Z",
                     "description": "Teste"}""", true),
            // M-0057; o download não atende JSON: entra só nas recusas
            rota("POST", ANEXOS, null, true),
            rota("GET", ANEXOS, null, true),
            rota("GET", ANEXOS + "/{attachmentId}", null, true),
            rota("DELETE", ANEXOS + "/{attachmentId}", null, false),
            rota("GET", "/api/v1/recurrences", null, true),
            rota("POST", "/api/v1/recurrences", """
                    {"accountId": "0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b", "amount": {"amount": "1.00",
                    "currency": "BRL"}, "direction": "DEBIT", "description": "Teste", "frequency": "MONTHLY",
                    "startDate": "2026-02-10"}""", true),
            rota("PATCH", "/api/v1/recurrences/{id}", """
                    {"description": "Teste"}""", true),
            rota("DELETE", "/api/v1/recurrences/{id}", null, false),
            rota("GET", "/api/v1/integrations/providers", null, true),
            rota("GET", "/api/v1/bank-connections", null, true),
            rota("POST", "/api/v1/bank-connections", """
                    {"institutionId": "019b76da-a800-7000-8000-000000000001"}""", true),
            rota("GET", "/api/v1/bank-connections/{id}", null, true),
            // M-0068
            rota("POST", "/api/v1/webhooks/{provider}", "{}", false));

    @Autowired
    MockMvc mvc;

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    RequestMappingHandlerMapping mapeamento;

    @MockitoBean Authenticate autenticar;
    @MockitoBean RegisterUser registrar;
    @MockitoBean LimiteDoCadastro limite;
    @MockitoBean Login login;
    @MockitoBean Refresh refresh;
    @MockitoBean Logout logout;
    @MockitoBean RequestPasswordReset pedirRedefinicao;
    @MockitoBean ResetPassword redefinir;
    @MockitoBean ChangeOwnPassword trocarSenha;
    @MockitoBean DeleteOwnAccount excluirConta;
    @MockitoBean FindProfile lerPerfil;
    @MockitoBean UpdateProfile editarPerfil;
    @MockitoBean ListConsents listarConsentimentos;
    @MockitoBean GrantConsent conceder;
    @MockitoBean RevokeConsent revogar;
    @MockitoBean RequestOwnDataExport pedirExportacao;
    @MockitoBean FindDataExport lerExportacao;
    @MockitoBean ListUsers listarUsuarios;
    @MockitoBean ListInstitutions listarInstituicoes;
    @MockitoBean CreateAccount criarConta;
    @MockitoBean FindAccount lerConta;
    @MockitoBean ListAccounts listarContas;
    @MockitoBean UpdateAccount editarConta;
    @MockitoBean DeleteAccount excluirDeConta;
    @MockitoBean com.fintrack.categories.application.port.in.ListCategories listarCategorias;
    @MockitoBean com.fintrack.categories.application.port.in.CreateCategory criarCategoria;
    @MockitoBean com.fintrack.categories.application.port.in.RenameCategory renomearCategoria;
    @MockitoBean com.fintrack.categories.application.port.in.DeleteCategory excluirCategoria;
    @MockitoBean CreateTransaction lancar;
    @MockitoBean FindTransaction lerTransacao;
    @MockitoBean UpdateTransaction editarTransacao;
    @MockitoBean DeleteTransaction excluirTransacao;
    @MockitoBean com.fintrack.categories.application.port.in.ListCategoryRules listarRegras;
    @MockitoBean com.fintrack.categories.application.port.in.CreateCategoryRule criarRegra;
    @MockitoBean com.fintrack.categories.application.port.in.UpdateCategoryRule editarRegra;
    @MockitoBean com.fintrack.categories.application.port.in.DeleteCategoryRule excluirRegra;
    @MockitoBean SearchTransactions buscarTransacoes;
    @MockitoBean CategorizeTransaction categorizarTransacao;
    @MockitoBean com.fintrack.transactions.application.port.in.ListTags listarTags;
    @MockitoBean com.fintrack.transactions.application.port.in.CreateTransfer transferir;
    @MockitoBean com.fintrack.transactions.application.attachments.Attachments anexos;
    @MockitoBean com.fintrack.transactions.application.port.in.ListRecurrences listarRecorrencias;
    @MockitoBean com.fintrack.transactions.application.port.in.CreateRecurrence criarRecorrencia;
    @MockitoBean com.fintrack.transactions.application.port.in.UpdateRecurrence editarRecorrencia;
    @MockitoBean com.fintrack.transactions.application.port.in.DeleteRecurrence excluirRecorrencia;

    @MockitoBean com.fintrack.integrations.application.port.in.StartConnection iniciarConexao;
    @MockitoBean com.fintrack.integrations.application.port.in.ListConnections listarConexoes;
    @MockitoBean com.fintrack.integrations.application.port.in.FindConnection lerConexao;
    @MockitoBean com.fintrack.integrations.application.port.in.ListProviders listarProvedores;
    @MockitoBean com.fintrack.integrations.application.port.in.ReceiveWebhook receber;
    @MockitoBean com.fintrack.auth.application.port.in.LimiteDeRecusasDoWebhook recusas;

    private void valeOBearer() {
        // M-0068: o webhook só chega a receber com o provedor ligado
        when(receber.accepts(any())).thenReturn(true);
        when(receber.receive(any(), any(), any()))
                .thenReturn(com.fintrack.integrations.application.port.in.ReceiveWebhook.Receipt.ACCEPTED);
        when(autenticar.authenticate(any())).thenReturn(Optional.of(new AuthenticatedUser(UUID.randomUUID(),
                List.of("USER", "ADMIN"), UUID.randomUUID(), Instant.parse("2026-01-15T12:15:00Z"))));
    }

    private long chamadasAosCasosDeUso() {
        return Stream.of(registrar, limite, login, refresh, logout, pedirRedefinicao, redefinir, trocarSenha,
                        excluirConta, lerPerfil, editarPerfil, listarConsentimentos, conceder, revogar, pedirExportacao,
                        lerExportacao, listarUsuarios, listarInstituicoes, criarConta, lerConta, listarContas, editarConta,
                        excluirDeConta, listarCategorias, criarCategoria, renomearCategoria, excluirCategoria,
                        lancar, lerTransacao, editarTransacao, excluirTransacao,
                        listarRegras, criarRegra, editarRegra, excluirRegra, buscarTransacoes, categorizarTransacao,
                        listarTags, transferir, listarRecorrencias, criarRecorrencia, editarRecorrencia,
                        excluirRecorrencia, anexos, iniciarConexao, listarConexoes, lerConexao,
                        listarProvedores, receber, recusas)
                .mapToLong(dublado -> mockingDetails(dublado).getInvocations().size())
                .sum();
    }

    // ---- a recusa -----------------------------------------------------------------------------------------------

    static Stream<Arguments> rotasComCorpoEAcceptRecusado() {
        return ROTAS.stream().filter(Rota::corpo)
                .flatMap(r -> Stream.of(XML, ILEGIVEL, "text/html", "application/yaml")
                        .map(accept -> Arguments.of(r, accept)));
    }

    // prova: 406 e nenhum caso de uso chamado (conta, sessão, trilha, e-mail, cota, exportação) em toda rota que
    // responde com corpo · mata: rota sem produces; checagem feita depois do handler (ResponseBodyAdvice)
    @ParameterizedTest(name = "{0} com {1}")
    @MethodSource("rotasComCorpoEAcceptRecusado")
    void deve_recusar_com_406_sem_chamar_caso_de_uso_quando_a_rota_nao_atende_o_accept(Rota rota, String accept)
            throws Exception {
        valeOBearer();

        mvc.perform(rota.pedido().header(HttpHeaders.ACCEPT, accept))
                .andExpect(problema(406, "not-acceptable", rota.caminho()));

        assertThat(chamadasAosCasosDeUso()).as("casos de uso chamados").isZero();
    }

    // prova: a recusa vem antes da validação do corpo · mata: conferir o Accept dentro do handler, depois do @Valid
    @Test
    void deve_responder_406_e_nao_400_quando_o_corpo_e_o_accept_estao_errados() throws Exception {
        mvc.perform(request(HttpMethod.POST, "/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content("{}").header(HttpHeaders.ACCEPT, XML))
                .andExpect(problema(406, "not-acceptable", "/api/v1/auth/register"));
    }

    // prova: GUARDA da ordem 401 antes de 406 · mata: recusa do Accept num filtro antes da segurança
    @Test
    void deve_continuar_401_quando_falta_a_credencial_e_o_accept_nao_e_atendido() throws Exception {
        mvc.perform(request(HttpMethod.GET, "/api/v1/users/me").header(HttpHeaders.ACCEPT, XML))
                .andExpect(problema(401, "unauthenticated", "/api/v1/users/me"));
    }

    // prova: GUARDA da ordem 403 antes de 406 · mata: idem, para o papel
    @Test
    void deve_continuar_403_quando_o_papel_nao_basta_e_o_accept_nao_e_atendido() throws Exception {
        when(autenticar.authenticate(any())).thenReturn(Optional.of(new AuthenticatedUser(UUID.randomUUID(),
                List.of("USER"), UUID.randomUUID(), Instant.parse("2026-01-15T12:15:00Z"))));

        mvc.perform(request(HttpMethod.GET, "/api/v1/admin/users")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + BEARER).header(HttpHeaders.ACCEPT, XML))
                .andExpect(problema(403, "forbidden", "/api/v1/admin/users"));
    }

    // ---- o que continua passando --------------------------------------------------------------------------------

    static Stream<Arguments> rotasComCorpoEAcceptAtendido() {
        return ROTAS.stream().filter(Rota::corpo)
                // M-0057: o download é binário; o Accept que ele atende está no AnexosE2E
                .filter(r -> !r.chave().equals("GET " + ANEXOS + "/{attachmentId}"))
                .flatMap(r -> Stream.of(null, "*/*", "application/json", "application/*",
                                "application/json, text/plain, */*", "text/html,application/xhtml+xml,*/*;q=0.8")
                        .map(accept -> Arguments.of(r, accept)));
    }

    // prova: GUARDA, navegador, axios, curl e cliente sem Accept seguem chegando ao caso de uso; é também o controle
    // de que cada requisição da tabela é válida · mata: comparar o Accept por igualdade; exigir o cabeçalho
    @ParameterizedTest(name = "{0} com {1}")
    @MethodSource("rotasComCorpoEAcceptAtendido")
    void deve_chegar_ao_caso_de_uso_quando_o_accept_admite_json(Rota rota, String accept) throws Exception {
        valeOBearer();
        AbstractMockHttpServletRequestBuilder<?> pedido = rota.pedido();
        if (accept != null) {
            pedido.header(HttpHeaders.ACCEPT, accept);
        }

        MvcResult r = mvc.perform(pedido).andReturn();

        assertThat(r.getResponse().getStatus()).isNotEqualTo(406);
        assertThat(chamadasAosCasosDeUso()).as("casos de uso chamados").isPositive();
    }

    static Stream<Arguments> rotasSemCorpo() {
        return ROTAS.stream().filter(r -> !r.corpo())
                .flatMap(r -> Stream.of(XML, ILEGIVEL).map(accept -> Arguments.of(r, accept)));
    }

    // prova: GUARDA, a rota que responde sem corpo não olha o Accept · mata: produces no @RequestMapping da classe ou
    // em rota 202/204; filtro que recusa todo Accept sem JSON
    @ParameterizedTest(name = "{0} com {1}")
    @MethodSource("rotasSemCorpo")
    void deve_atender_a_rota_sem_corpo_com_qualquer_accept(Rota rota, String accept) throws Exception {
        valeOBearer();

        MvcResult r = mvc.perform(rota.pedido().header(HttpHeaders.ACCEPT, accept)).andReturn();

        assertThat(r.getResponse().getStatus()).isIn(202, 204);
        assertThat(chamadasAosCasosDeUso()).as("casos de uso chamados").isPositive();
    }

    // ---- nenhum Accept recusado depois do efeito ----------------------------------------------------------------

    // prova: para Accept de fronteira, ou a resposta é o sucesso ou é 406 sem o caso de uso ter rodado; charset que
    // o conversor não escreve é o que o produces sozinho deixa passar (500 ou 406 depois do handler) · mata: só
    // declarar produces; checagem que aceita o primeiro tipo compatível sem olhar o charset que o Spring vai escolher;
    // checagem que só olha os tipos de JSON, quando o Spring também escreve YAML e escolhe o YAML com charset ruim
    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"application/json;charset=ISO-8859-1", "application/json;charset=ISO-8859-1, */*",
        "application/json;charset=nao-existe", "*/*;charset=ISO-8859-1", "application/json;charset=UTF-16",
        "application/json;q=0", "application/json;v=2", "application/xml, application/json;q=0.5",
        "application/x-ndjson", "application/problem+json", "application/vnd.exemplo+json",
        "application/yaml;charset=ISO-8859-1, application/json", "application/yaml;charset=ISO-8859-1, */*"})
    void deve_dar_200_ou_406_sem_efeito_qualquer_que_seja_o_accept(String accept) throws Exception {
        when(login.login(any())).thenReturn(Optional.of(new LoginResult("test-access", Duration.ofMinutes(15),
                "test-refresh", Duration.ofDays(30))));

        MockHttpServletResponse resposta = mvc.perform(ROTAS.get(1).pedido().header(HttpHeaders.ACCEPT, accept))
                .andReturn().getResponse();

        assertThat(resposta.getStatus()).as(resposta.getContentAsString()).isIn(200, 406);
        if (resposta.getStatus() == 406) {
            assertThat(chamadasAosCasosDeUso()).as("casos de uso chamados antes do 406").isZero();
        }
    }

    // prova: charset que não se escreve é 406 sem efeito em toda rota com corpo, a de admin (que já tem produces e
    // hoje responde 500 depois da trilha) inclusive · mata: correção só nas rotas sem produces
    static Stream<Rota> rotasComCorpo() {
        return ROTAS.stream().filter(Rota::corpo);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("rotasComCorpo")
    void deve_recusar_com_406_sem_efeito_o_charset_que_nao_sabe_escrever(Rota rota) throws Exception {
        valeOBearer();

        mvc.perform(rota.pedido().header(HttpHeaders.ACCEPT, "application/json;charset=ISO-8859-1"))
                .andExpect(problema(406, "not-acceptable", rota.caminho()));

        assertThat(chamadasAosCasosDeUso()).as("casos de uso chamados").isZero();
    }

    // prova: GUARDA, o que hoje atende segue atendendo · mata: exigir exatamente application/json
    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"application/problem+json", "application/vnd.exemplo+json",
        "application/json;charset=UTF-8", "application/xml, application/json;q=0.5"})
    void deve_continuar_atendendo_o_accept_que_hoje_recebe_json(String accept) throws Exception {
        when(login.login(any())).thenReturn(Optional.of(new LoginResult("test-access", Duration.ofMinutes(15),
                "test-refresh", Duration.ofDays(30))));

        mvc.perform(ROTAS.get(1).pedido().header(HttpHeaders.ACCEPT, accept))
                .andExpect(status().isOk());
    }

    // prova: a API só fala JSON; o cliente que prefere YAML e aceita JSON recebe JSON · mata: deixar o conversor de
    // YAML, que vem com o springdoc, entre os conversores da aplicação
    @Test
    void deve_responder_json_quando_o_accept_prefere_yaml_e_admite_json() throws Exception {
        when(login.login(any())).thenReturn(Optional.of(new LoginResult("test-access", Duration.ofMinutes(15),
                "test-refresh", Duration.ofDays(30))));

        mvc.perform(ROTAS.get(1).pedido().header(HttpHeaders.ACCEPT, "application/yaml, application/json"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON));
    }

    // ---- o que uma rota nova não pode esquecer ------------------------------------------------------------------

    private Map<String, HandlerMethod> rotasDeProduto() {
        return mapeamento.getHandlerMethods().entrySet().stream()
                .filter(e -> e.getValue().getBeanType().getPackageName().startsWith("com.fintrack"))
                .filter(e -> !e.getKey().getPatternValues().contains("/error"))
                .collect(Collectors.toMap(e -> e.getKey().getMethodsCondition().getMethods().stream()
                        .map(Enum::name).collect(Collectors.joining(",")) + " "
                        + String.join(",", e.getKey().getPatternValues()), Map.Entry::getValue));
    }

    private static boolean respondeComCorpo(HandlerMethod handler) {
        Class<?> tipo = handler.getMethod().getReturnType();
        if (tipo == void.class) {
            return false;
        }
        if (tipo == ResponseEntity.class) {
            var generico = (ParameterizedType) handler.getMethod().getGenericReturnType();
            return generico.getActualTypeArguments()[0] != Void.class;
        }
        return true;
    }

    // prova: a tabela deste teste é o conjunto das rotas, e o conjunto dos controllers é o do classpath · mata: rota
    // ou controller novo que não passa pelos casos acima
    @Test
    void deve_ter_uma_linha_na_tabela_para_cada_rota_de_produto(@Value("com.fintrack") String base) {
        var leitor = new ClassPathScanningCandidateComponentProvider(false);
        leitor.addIncludeFilter(new AnnotationTypeFilter(Controller.class));
        Set<String> noClasspath = leitor.findCandidateComponents(base).stream()
                .map(d -> d.getBeanClassName())
                // o ControladorDeErro é o /error; os controllers das árvores de teste não são do produto
                .filter(n -> n.contains(".api.") && !n.contains("Test"))
                .collect(Collectors.toCollection(TreeSet::new));
        Set<String> naFatia = rotasDeProduto().values().stream()
                .map(handler -> handler.getBeanType().getName())
                .collect(Collectors.toCollection(TreeSet::new));

        assertThat(naFatia).containsExactlyInAnyOrderElementsOf(noClasspath);
        assertThat(rotasDeProduto().keySet())
                .containsExactlyInAnyOrderElementsOf(ROTAS.stream().map(Rota::chave).toList());
        for (Rota rota : ROTAS) {
            assertThat(respondeComCorpo(rotasDeProduto().get(rota.chave())))
                    .as("corpo na resposta de %s", rota).isEqualTo(rota.corpo());
        }
    }
}
