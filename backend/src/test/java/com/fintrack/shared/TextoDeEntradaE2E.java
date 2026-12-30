package com.fintrack.shared;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.ApiClient;
import com.fintrack.testsupport.CaixaDeEmail;
import com.fintrack.testsupport.Cadastros;
import com.fintrack.testsupport.E2ETest;
import com.fintrack.testsupport.ProblemaHttp;
import io.restassured.response.Response;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * M-0033, a regra do texto na aplicação real: U+0000 e surrogate solto são 400 {@code validation} no campo, antes do
 * Postgres, do Argon2 e da resposta. Os casos são os que a sonda da expectativa mediu fora do contrato (500, 201 com
 * {@code ?} gravado, 202, 401 e 409). Banco compartilhado: cada caso tem o seu e-mail.
 */
@E2ETest
@Tag("seguranca")
class TextoDeEntradaE2E {

    private static final String LOGIN = "/api/v1/auth/login";

    @Autowired
    JdbcTemplate jdbc;

    private static Response enviar(ApiClient api, String rota, String corpo) {
        return ApiClient.semContrato(api.porta()).requisicao().contentType("application/json").body(corpo).post(rota);
    }

    private static String marca() {
        return "test-" + UUID.randomUUID().toString().substring(0, 13);
    }

    /** O JSON do cadastro com o escape {@code \\uXXXX} cru no fim do campo, como um cliente hostil o mandaria. */
    private static String cadastro(String marca, String campo, String escape) {
        Map<String, Object> corpo = Cadastros.corpo(marca + "@exemplo.com");
        String valor = campo.equals("email") ? marca + "MARCA@exemplo.com" : corpo.get(campo) + "MARCA";
        corpo.put(campo, valor);
        return Cadastros.json(corpo).replace("MARCA", escape);
    }

    private int contasDe(String marca) {
        return jdbc.queryForObject("select count(*) from users where email::text like ?", Integer.class, marca + "%");
    }

    private static void recusado(Response r, String rota, String campo) {
        ProblemaHttp.exige(r, 400, "validation", rota);
        assertThat(ProblemaHttp.campos(r)).containsExactly(campo);
    }

    @ParameterizedTest(name = "{0} {1}")
    @CsvSource(delimiter = '|', value = {
        "displayName|\\u0000", "displayName|\\ud800", "email|\\ud800", "password|\\u0000", "password|\\ud800"})
    void deve_recusar_o_cadastro_sem_gravar_quando_o_texto_nao_cabe_no_banco(String campo, String escape,
            ApiClient api) {
        // prova: nem 500 (U+0000 no Postgres, surrogate no hash) nem 201 com o texto trocado por ? · mata: regra só no
        // displayName; só U+0000; capturar a exceção do banco e responder outra coisa depois de gravar
        String marca = marca();

        recusado(enviar(api, Cadastros.ROTA, cadastro(marca, campo, escape)), Cadastros.ROTA, campo);

        assertThat(contasDe(marca)).isZero();
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', quoteCharacter = '"', value = {
        "/api/v1/auth/login|{\"email\":\"test\\ud800@exemplo.com\",\"password\":\"test-senha\"}|email",
        "/api/v1/auth/login|{\"email\":\"test@exemplo.com\",\"password\":\"test-senha\\ud800\"}|password",
        "/api/v1/auth/password/forgot|{\"email\":\"test\\ud800@exemplo.com\"}|email"})
    void deve_recusar_o_surrogate_solto_nas_rotas_publicas(String rota, String corpo, String campo, ApiClient api) {
        // prova: o texto não vai ao banco como ?, nem gasta tentativa · mata: regra só no cadastro
        recusado(enviar(api, rota, corpo), rota, campo);
    }

    @Test
    void deve_recusar_o_surrogate_na_senha_nova_e_o_U0000_na_versao_da_politica(ApiClient api) {
        // prova: rotas autenticadas e o campo com desserializador próprio (TextoEstrito) · mata: 500 no hash da senha
        // nova; desserializador próprio fora da regra (409 como se a versão só estivesse velha)
        String email = marca() + "@exemplo.com";
        assertThat(enviar(api, Cadastros.ROTA, Cadastros.json(Cadastros.corpo(email))).statusCode()).isEqualTo(201);
        String access = enviar(api, LOGIN, Cadastros.json(Map.of("email", email, "password", Cadastros.SENHA)))
                .jsonPath().getString("accessToken");
        var autenticado = ApiClient.semContrato(api.porta()).requisicao()
                .header("Authorization", "Bearer " + access).contentType("application/json");

        Response senha = autenticado.body("{\"currentPassword\":\"" + Cadastros.SENHA
                + "\",\"newPassword\":\"test-senha-nova-de-teste\\ud800\"}").put("/api/v1/users/me/password");
        Response versao = ApiClient.semContrato(api.porta()).requisicao().header("Authorization", "Bearer " + access)
                .contentType("application/json").body("{\"purpose\":\"BANK_SHARING\",\"policyVersion\":\"v1\\u0000\"}")
                .post("/api/v1/users/me/consents");

        recusado(senha, "/api/v1/users/me/password", "newPassword");
        recusado(versao, "/api/v1/users/me/consents", "policyVersion");
        assertThat(enviar(api, LOGIN, Cadastros.json(Map.of("email", email, "password", Cadastros.SENHA)))
                .statusCode()).as("a senha não mudou").isEqualTo(200);
    }

    @Test
    void deve_recusar_o_surrogate_na_redefinicao_com_link_valido_sem_gastar_o_link(ApiClient api) {
        // prova: com o token bom a senha chega ao hash · mata: regra depois de consumir o token; 500 no hash
        String email = marca() + "@exemplo.com";
        assertThat(enviar(api, Cadastros.ROTA, Cadastros.json(Cadastros.corpo(email))).statusCode()).isEqualTo(201);
        assertThat(enviar(api, "/api/v1/auth/password/forgot", Cadastros.json(Map.of("email", email)))
                .statusCode()).isEqualTo(202);
        String token = CaixaDeEmail.aguardar(email, 1).get(0).token();
        String rota = "/api/v1/auth/password/reset";

        recusado(enviar(api, rota, "{\"token\":\"" + token + "\",\"password\":\"test-senha-nova-de-teste\\ud800\"}"),
                rota, "password");

        assertThat(enviar(api, rota, Cadastros.json(Map.of("token", token, "password", "test-senha-nova-de-teste")))
                .statusCode()).isEqualTo(204);
    }

    @Test
    void deve_gravar_como_veio_o_nome_com_par_de_surrogates(ApiClient api) {
        // prova: emoji e outros alfabetos continuam · mata: recusar todo surrogate; trocar caractere em silêncio
        String marca = marca();
        String nome = "Ana \ud83d\ude00 \u0639\u0644\u064a";
        Map<String, Object> corpo = Cadastros.corpoCom(marca + "@exemplo.com", "displayName", nome);

        assertThat(enviar(api, Cadastros.ROTA, Cadastros.json(corpo)).statusCode()).isEqualTo(201);

        assertThat(jdbc.queryForList("select display_name from users where email::text like ?", String.class,
                marca + "%")).isEqualTo(List.of(nome));
    }
}
