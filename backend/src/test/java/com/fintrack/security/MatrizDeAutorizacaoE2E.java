package com.fintrack.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.security.MatrizDeAutorizacao.Linha;
import com.fintrack.security.MatrizDeAutorizacao.Nivel;
import com.fintrack.testsupport.ApiClient;
import com.fintrack.testsupport.Cadastros;
import com.fintrack.testsupport.E2ETest;
import com.fintrack.testsupport.ProblemaHttp;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/** ADR-0002 4.2: a matriz de autorização contra a aplicação de verdade (infraestrutura e, desde a M-0006, o cadastro). */
@E2ETest
@Tag("seguranca")
class MatrizDeAutorizacaoE2E {

    @Autowired
    ApplicationContext contexto;

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void deve_ter_exatamente_as_rotas_da_matriz_quando_le_o_handler_mapping() {
        // dado
        List<RequestMappingInfo> mapeamentos = new ArrayList<>();
        contexto.getBeansOfType(RequestMappingHandlerMapping.class)
                .values().forEach(m -> mapeamentos.addAll(m.getHandlerMethods().keySet()));

        // quando
        List<String> problemas = MatrizDeAutorizacao.divergencias(MatrizDeAutorizacao.rotasDe(mapeamentos));

        // então
        assertThat(problemas).as("cada rota precisa de uma linha na matriz, e cada linha de uma rota").isEmpty();
    }

    @Test
    void deve_servir_sem_token_as_rotas_publicas_quando_a_matriz_diz_publico(ApiClient api) {
        // quando e então: infraestrutura não pertence ao contrato, por isso sem validação de esquema
        ApiClient semContrato = ApiClient.semContrato(api.porta());
        for (Linha linha : MatrizDeAutorizacao.LINHAS) {
            if (linha.nivel() == Nivel.PUBLICO) {
                boolean deProduto = linha.caminho().startsWith("/api/");
                var requisicao = semContrato.requisicao();
                if (deProduto) {
                    requisicao = requisicao.contentType("application/json").body("{}");
                }
                int status = requisicao.request(linha.metodo(), linha.caminho()).statusCode();
                if (linha.caminho().equals("/api/v1/auth/refresh")) {
                    // M-0008: a credencial é o cookie; sem ele é 401 da própria rota. Que o bearer não é exigido está
                    // provado no RefreshE2E e no RefreshWebTest.
                    assertThat(status).as("%s %s", linha.metodo(), linha.caminho()).isEqualTo(401);
                } else if (deProduto) {
                    // M-0006: rota pública de produto com corpo vazio de propósito: chega à validação (400), nunca ao
                    // 401/403 da segurança. O sucesso dela é provado em CadastroE2E.
                    assertThat(status).as("%s %s", linha.metodo(), linha.caminho()).isEqualTo(400);
                } else {
                    assertThat(status).as("%s %s", linha.metodo(), linha.caminho()).isBetween(200, 399);
                }
            }
        }
    }

    @Test
    void deve_exigir_token_e_o_papel_certo_em_toda_rota_nao_publica_da_matriz(ApiClient api) {
        // prova: item (b) da 4.2 linha a linha · mata: rota USER no permitAll; rota USER que recusa o token de USER
        ApiClient semContrato = ApiClient.semContrato(api.porta());
        List<Linha> protegidas = MatrizDeAutorizacao.LINHAS.stream().filter(l -> l.nivel() != Nivel.PUBLICO).toList();
        assertThat(protegidas).as("sem rota protegida o laço passaria vazio").isNotEmpty();
        assertThat(protegidas).as("item (c): sem rota ADMIN o 403 não é provado").anyMatch(l -> l.nivel() == Nivel.ADMIN);

        for (Linha linha : protegidas) {
            // os parâmetros de caminho: a finalidade do consentimento (M-0013) e o id da exportação (M-0014)
            String caminho = linha.caminho().replace("{purpose}", "BANK_SHARING")
                    .replace("{id}", "0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b");
            Response sem = semContrato.requisicao().request(linha.metodo(), caminho);
            ProblemaHttp.exige(sem, 401, "unauthenticated", caminho);
            if (linha.nivel() == Nivel.USER) {
                // um usuário e um token por linha: há rota que revoga o token (logout) e rota que troca a senha
                String token = tokenDeUsuarioNovo(semContrato);
                if (linha.caminho().equals("/api/v1/users/me/data-exports/{id}")) {
                    // M-0014: o id é de um pedido do próprio usuário do token
                    Response pedido = semContrato.requisicao().header("Authorization", "Bearer " + token)
                            .contentType("application/json")
                            .body(Cadastros.json(Map.of("currentPassword", Cadastros.SENHA)))
                            .post("/api/v1/users/me/data-exports");
                    assertThat(pedido.statusCode()).as(pedido.asString()).isEqualTo(202);
                    caminho = linha.caminho().replace("{id}", pedido.jsonPath().getString("id"));
                }
                Response com = fixture(semContrato, linha, token).request(linha.metodo(), caminho);
                assertThat(com.statusCode()).as("%s %s com token de USER: %s", linha.metodo(), linha.caminho(),
                        com.asString()).isIn(200, 201, 202, 204);
            }
            if (linha.nivel() == Nivel.ADMIN) {
                // M-0016, item (c): o mesmo token é 403 como USER e passa depois que o banco diz ADMIN
                String token = tokenDeUsuarioNovo(semContrato);
                RequestSpecification comoUsuario = semContrato.requisicao().header("Authorization", "Bearer " + token);
                ProblemaHttp.exige(comoUsuario.request(linha.metodo(), caminho), 403, "forbidden", caminho);
                String id = semContrato.requisicao().header("Authorization", "Bearer " + token)
                        .get("/api/v1/users/me").jsonPath().getString("id");
                jdbc.update("update users set roles = array['USER','ADMIN']::text[] where id = cast(? as uuid)", id);
                try {
                    Response com = semContrato.requisicao().header("Authorization", "Bearer " + token)
                            .request(linha.metodo(), caminho);
                    assertThat(com.statusCode()).as("%s %s com token de ADMIN: %s", linha.metodo(), linha.caminho(),
                            com.asString()).isIn(200, 201, 202, 204);
                } finally {
                    jdbc.update("update users set roles = array['USER']::text[] where id = cast(? as uuid)", id);
                }
            }
        }
    }

    private static String tokenDeUsuarioNovo(ApiClient api) {
        String email = Cadastros.emailUnico();
        assertThat(api.requisicao().contentType("application/json")
                .body(Cadastros.json(Cadastros.corpo(email))).post(Cadastros.ROTA).statusCode()).isEqualTo(201);
        return api.requisicao().contentType("application/json")
                .body(Cadastros.json(Map.of("email", email, "password", Cadastros.SENHA)))
                .post("/api/v1/auth/login").jsonPath().getString("accessToken");
    }

    /** O pedido válido mínimo de cada rota que precisa de corpo ou cabeçalho (M-0012). */
    private static RequestSpecification fixture(ApiClient api, Linha linha, String token) {
        RequestSpecification pedido = api.requisicao().header("Authorization", "Bearer " + token);
        String rota = linha.metodo() + " " + linha.caminho();
        if (rota.equals("PATCH /api/v1/users/me")) {
            String etag = api.requisicao().header("Authorization", "Bearer " + token).get(linha.caminho())
                    .header("ETag");
            assertThat(etag).as("ETag do GET").isNotBlank();
            return pedido.header("If-Match", etag).contentType("application/json")
                    .body(Cadastros.json(Map.of("displayName", "Teste Matriz")));
        }
        if (rota.equals("PUT /api/v1/users/me/password")) {
            return pedido.contentType("application/json").body(Cadastros.json(Map.of("currentPassword",
                    Cadastros.SENHA, "newPassword", "test-senha-nova-da-matriz-123")));
        }
        if (rota.equals("DELETE /api/v1/users/me") || rota.equals("POST /api/v1/users/me/data-exports")) {
            // M-0015 e M-0034: a exclusão e o pedido de exportação pedem a senha atual
            return pedido.contentType("application/json")
                    .body(Cadastros.json(Map.of("currentPassword", Cadastros.SENHA)));
        }
        // M-0013: conceder precisa de corpo, e revogar precisa de um consentimento opcional vigente
        String concessao = Cadastros.json(Map.of("purpose", "BANK_SHARING", "policyVersion", "v1"));
        if (rota.equals("POST /api/v1/users/me/consents")) {
            return pedido.contentType("application/json").body(concessao);
        }
        if (rota.equals("DELETE /api/v1/users/me/consents/{purpose}")) {
            assertThat(api.requisicao().header("Authorization", "Bearer " + token).contentType("application/json")
                    .body(concessao).post("/api/v1/users/me/consents").statusCode()).isEqualTo(201);
        }
        return pedido;
    }

    @Test
    void deve_negar_por_padrao_o_que_nao_esta_na_matriz_mesmo_dentro_de_auth_quando_nao_ha_token(ApiClient api) {
        // quando: o público é por (método, rota) (ADR-0002 4.2 (a)), não por prefixo
        ApiClient semContrato = ApiClient.semContrato(api.porta());
        Response outroMetodo = semContrato.requisicao().get("/api/v1/auth/register");
        Response outraRota = semContrato.requisicao().contentType("application/json").body("{}")
                .post("/api/v1/auth/rota-que-nao-existe");
        Response subRota = semContrato.requisicao().contentType("application/json").body("{}")
                .post("/api/v1/auth/register/outra");

        // então
        for (Response r : List.of(outroMetodo, outraRota, subRota)) {
            assertThat(r.statusCode()).isEqualTo(401);
            assertThat(r.jsonPath().getString("type")).isEqualTo("urn:fintrack:problem:unauthenticated");
        }
    }

    @Test
    void deve_responder_401_unauthenticated_quando_rota_protegida_e_chamada_sem_token(ApiClient api) {
        // quando: rota que não está na matriz de público; negar por padrão é a regra
        Response resposta = ApiClient.semContrato(api.porta()).requisicao().get("/api/v1/rota-que-nao-existe");

        // então
        assertThat(resposta.statusCode()).isEqualTo(401);
        assertThat(resposta.contentType()).startsWith("application/problem+json");
        assertThat(resposta.jsonPath().getString("type")).isEqualTo("urn:fintrack:problem:unauthenticated");
        assertThat(resposta.jsonPath().getInt("status")).isEqualTo(401);
    }
}
