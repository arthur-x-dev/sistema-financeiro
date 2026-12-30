package com.fintrack.integrations;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.ApiClient;
import com.fintrack.testsupport.Cadastros;
import io.restassured.response.Response;
import java.util.Collections;
import java.util.Map;
import java.util.UUID;

/** M-0064: a sessão com consentimento e os pedidos das rotas de conexão. */
final class Conexoes {

    static final String ROTA = "/api/v1/bank-connections";
    static final String PROVEDORES = "/api/v1/integrations/providers";
    static final String CONSENTIMENTOS = "/api/v1/users/me/consents";

    record Sessao(UUID usuario, String access) {
    }

    private Conexoes() {
    }

    static Sessao entrar(ApiClient api) {
        String email = Cadastros.emailUnico();
        Response c = api.requisicao().contentType("application/json").body(Cadastros.json(Cadastros.corpo(email)))
                .post(Cadastros.ROTA);
        assertThat(c.statusCode()).as(c.asString()).isEqualTo(201);
        Response r = api.requisicao().contentType("application/json")
                .body(Cadastros.json(Map.of("email", email, "password", Cadastros.SENHA))).post("/api/v1/auth/login");
        return new Sessao(UUID.fromString(c.jsonPath().getString("id")), r.jsonPath().getString("accessToken"));
    }

    /** Sessão de quem já concedeu {@code BANK_SHARING}. */
    static Sessao consentida(ApiClient api) {
        Sessao s = entrar(api);
        String versao = ler(api, s, CONSENTIMENTOS).jsonPath().getString("currentPolicyVersion");
        Response r = autenticado(api, s).contentType("application/json")
                .body(Cadastros.json(Map.of("purpose", "BANK_SHARING", "policyVersion", versao)))
                .post(CONSENTIMENTOS);
        assertThat(r.statusCode()).as(r.asString()).isEqualTo(201);
        return s;
    }

    static io.restassured.specification.RequestSpecification autenticado(ApiClient api, Sessao s) {
        return api.requisicao().header("Authorization", "Bearer " + s.access());
    }

    static Response ler(ApiClient api, Sessao s, String caminho) {
        return autenticado(api, s).get(caminho);
    }

    static Map<String, Object> corpo(String instituicao) {
        return Collections.singletonMap("institutionId", instituicao);
    }

    static Response iniciar(ApiClient api, Sessao s, String instituicao) {
        return autenticado(api, s).contentType("application/json").body(Cadastros.json(corpo(instituicao))).post(ROTA);
    }
}
