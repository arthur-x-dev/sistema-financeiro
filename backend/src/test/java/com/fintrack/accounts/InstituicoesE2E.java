package com.fintrack.accounts;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.ApiClient;
import com.fintrack.testsupport.Cadastros;
import com.fintrack.testsupport.E2ETest;
import io.restassured.response.Response;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** M-0047: a lista inicial de instituições (D11), pela rota e contra o contrato. */
@E2ETest
class InstituicoesE2E {

    @Test
    void deve_listar_as_oito_instituicoes_da_d11_por_nome(ApiClient api) {
        // prova: a carga da V10 e a ordem · mata: instituição faltando ou a mais; sem order by
        String email = Cadastros.emailUnico();
        api.requisicao().contentType("application/json").body(Cadastros.json(Cadastros.corpo(email)))
                .post(Cadastros.ROTA);
        String token = api.requisicao().contentType("application/json")
                .body(Cadastros.json(Map.of("email", email, "password", Cadastros.SENHA))).post("/api/v1/auth/login")
                .jsonPath().getString("accessToken");

        Response r = api.requisicao().header("Authorization", "Bearer " + token).get("/api/v1/institutions");

        assertThat(r.statusCode()).as(r.asString()).isEqualTo(200);
        assertThat(r.jsonPath().getList("content.name", String.class)).containsExactly("Banco do Brasil", "Bradesco",
                "C6 Bank", "Caixa", "Inter", "Itaú", "Nubank", "Santander");
        List<Map<String, Object>> itens = r.jsonPath().getList("content");
        assertThat(itens).allSatisfy(i -> assertThat(i).containsOnlyKeys("id", "name"));

        // prova: a ordem pedida e o deslocamento da página · mata: desc ignorado; offset fixo em zero
        Response segunda = api.requisicao().header("Authorization", "Bearer " + token)
                .get("/api/v1/institutions?sort=name,desc&size=3&page=1");

        assertThat(segunda.jsonPath().getList("content.name", String.class)).containsExactly("Inter", "Caixa",
                "C6 Bank");
        assertThat(segunda.jsonPath().getInt("page.totalElements")).isEqualTo(8);
    }
}
