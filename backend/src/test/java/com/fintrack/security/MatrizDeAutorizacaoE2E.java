package com.fintrack.security;

import com.fintrack.integrations.ComAgregador;
import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.security.MatrizDeAutorizacao.Linha;
import com.fintrack.security.MatrizDeAutorizacao.Nivel;
import com.fintrack.security.PreparosDaMatriz.Posse;
import com.fintrack.security.PreparosDaMatriz.Preparo;
import com.fintrack.security.PreparosDaMatriz.Recurso;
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
class MatrizDeAutorizacaoE2E extends ComAgregador {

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
                // M-0068: o provedor do caminho é o que está ligado
                int status = requisicao.request(linha.metodo(), linha.caminho().replace("{provider}", "simulado"))
                        .statusCode();
                if (linha.caminho().equals("/api/v1/auth/refresh")) {
                    // M-0008: a credencial é o cookie; sem ele é 401 da própria rota. Que o bearer não é exigido está
                    // provado no RefreshE2E e no RefreshWebTest.
                    assertThat(status).as("%s %s", linha.metodo(), linha.caminho()).isEqualTo(401);
                } else if (linha.caminho().startsWith("/api/v1/webhooks/")) {
                    // M-0068: sem assinatura é o 401 da própria rota, e não um token que falta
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
            String qualquer = PreparosDaMatriz.caminhoQualquer(linha);
            Response sem = semContrato.requisicao().request(linha.metodo(), qualquer);
            ProblemaHttp.exige(sem, 401, "unauthenticated", qualquer);
            Preparo preparo = PreparosDaMatriz.de(linha);
            // um usuário e um token por linha: há rota que revoga o token (logout) e rota que troca a senha
            String token = tokenDeUsuarioNovo(semContrato);
            if (linha.nivel() == Nivel.USER) {
                Recurso recurso = preparo.semente().criar(semContrato, token);
                String caminho = PreparosDaMatriz.caminho(linha, recurso);
                Response com = PreparosDaMatriz.pedido(semContrato, preparo, recurso, token)
                        .request(linha.metodo(), caminho);
                assertThat(com.statusCode()).as("%s %s com token de USER: %s", linha.metodo(), linha.caminho(),
                        com.asString()).isIn(200, 201, 202, 204);
            }
            if (linha.nivel() == Nivel.ADMIN) {
                // M-0016, item (c): o mesmo token é 403 como USER e passa depois que o banco diz ADMIN
                RequestSpecification comoUsuario = semContrato.requisicao().header("Authorization", "Bearer " + token);
                ProblemaHttp.exige(comoUsuario.request(linha.metodo(), qualquer), 403, "forbidden", qualquer);
                String id = semContrato.requisicao().header("Authorization", "Bearer " + token)
                        .get("/api/v1/users/me").jsonPath().getString("id");
                jdbc.update("update users set roles = array['USER','ADMIN']::text[] where id = cast(? as uuid)", id);
                try {
                    Recurso recurso = preparo.semente().criar(semContrato, token);
                    Response com = PreparosDaMatriz.pedido(semContrato, preparo, recurso, token)
                            .request(linha.metodo(), PreparosDaMatriz.caminho(linha, recurso));
                    assertThat(com.statusCode()).as("%s %s com token de ADMIN: %s", linha.metodo(), linha.caminho(),
                            com.asString()).isIn(200, 201, 202, 204);
                } finally {
                    jdbc.update("update users set roles = array['USER']::text[] where id = cast(? as uuid)", id);
                }
            }
        }
    }

    @Test
    void deve_responder_404_ao_usuario_b_e_manter_o_recurso_de_a_em_toda_rota_de_recurso(ApiClient api) {
        // prova: item (d) da 4.2, para toda linha de recurso de dono · mata: consulta, alteração ou exclusão sem
        // filtrar pelo dono; 403 no lugar de 404
        ApiClient semContrato = ApiClient.semContrato(api.porta());
        List<Linha> linhas = linhasCom(Posse.RECURSO_DE_DONO);
        assertThat(linhas).as("sem rota de recurso o item (d) passaria vazio").isNotEmpty();

        for (Linha linha : linhas) {
            Preparo preparo = PreparosDaMatriz.de(linha);
            String a = tokenDeUsuarioNovo(semContrato);
            String b = tokenDeUsuarioNovo(semContrato);
            Recurso deA = preparo.semente().criar(semContrato, a);
            String caminho = PreparosDaMatriz.caminho(linha, deA);
            String antes = lido(semContrato, a, deA.leitura());

            Response deB = PreparosDaMatriz.pedido(semContrato, preparo, deA, b).request(linha.metodo(), caminho);

            ProblemaHttp.exige(deB, 404, "not-found", caminho);
            assertThat(lido(semContrato, a, deA.leitura())).as("o recurso de A depois de %s por B", linha.metodo())
                    .isEqualTo(antes);
        }
    }

    @Test
    void deve_listar_ao_usuario_b_nada_do_que_a_criou_em_toda_listagem_de_dono(ApiClient api) {
        // prova: item (e) da 4.2 · mata: listagem sem filtro pelo dono do token
        ApiClient semContrato = ApiClient.semContrato(api.porta());
        List<Linha> linhas = linhasCom(Posse.LISTAGEM_DE_DONO);
        assertThat(linhas).as("sem listagem de dono o item (e) passaria vazio").isNotEmpty();

        for (Linha linha : linhas) {
            Preparo preparo = PreparosDaMatriz.de(linha);
            String a = tokenDeUsuarioNovo(semContrato);
            String b = tokenDeUsuarioNovo(semContrato);
            Recurso deA = preparo.semente().criar(semContrato, a);
            String caminho = PreparosDaMatriz.caminho(linha, deA);
            assertThat(deA.marca()).as("marca de %s", linha.caminho()).isNotBlank();
            assertThat(lido(semContrato, a, caminho)).as("A vê o que criou").contains(deA.marca());

            assertThat(lido(semContrato, b, caminho)).as("B em %s", linha.caminho()).doesNotContain(deA.marca());
        }
    }

    private static List<Linha> linhasCom(Posse posse) {
        return MatrizDeAutorizacao.LINHAS.stream()
                .filter(l -> l.nivel() == Nivel.USER && PreparosDaMatriz.de(l).posse() == posse).toList();
    }

    private static String lido(ApiClient api, String token, String caminho) {
        Response r = api.requisicao().header("Authorization", "Bearer " + token).get(caminho);
        assertThat(r.statusCode()).as("GET %s: %s", caminho, r.asString()).isEqualTo(200);
        return r.asString();
    }

    private static String tokenDeUsuarioNovo(ApiClient api) {
        String email = Cadastros.emailUnico();
        assertThat(api.requisicao().contentType("application/json")
                .body(Cadastros.json(Cadastros.corpo(email))).post(Cadastros.ROTA).statusCode()).isEqualTo(201);
        return api.requisicao().contentType("application/json")
                .body(Cadastros.json(Map.of("email", email, "password", Cadastros.SENHA)))
                .post("/api/v1/auth/login").jsonPath().getString("accessToken");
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
