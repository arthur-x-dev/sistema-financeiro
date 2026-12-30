package com.fintrack.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.ApiClient;
import com.fintrack.testsupport.CaixaDeEmail;
import com.fintrack.testsupport.Cadastros;
import com.fintrack.testsupport.E2ETest;
import io.restassured.response.Response;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * M-0033, o e-mail fora do ASCII: o cadastro grava a caixa que o {@code citext} do Postgres enxerga (o {@code lower}
 * do próprio banco), e quem se cadastrou entra e recupera a senha com o que digitou. {@code String.toLowerCase} leva o
 * {@code Σ} final a {@code ς} e o {@code İ} a dois caracteres, e o banco não casa nenhum dos dois de volta.
 */
@E2ETest
@Tag("seguranca")
class EmailUnicodeE2E {

    private static final String LOGIN = "/api/v1/auth/login";
    private static final String ESQUECI = "/api/v1/auth/password/forgot";

    @Autowired
    JdbcTemplate jdbc;

    private static Response postar(ApiClient api, String rota, Map<String, Object> corpo) {
        // sem o contrato no cliente: o que se mede é o servidor, também onde ele recusa
        return ApiClient.semContrato(api.porta()).requisicao().contentType("application/json")
                .body(Cadastros.json(corpo)).post(rota);
    }

    private static Response cadastrar(ApiClient api, String email) {
        return postar(api, Cadastros.ROTA, Cadastros.corpo(email));
    }

    private static int entrar(ApiClient api, String email) {
        return postar(api, LOGIN, Map.of("email", email, "password", Cadastros.SENHA)).statusCode();
    }

    private static String marca() {
        return "test-" + UUID.randomUUID().toString().substring(0, 13) + "-";
    }

    @ParameterizedTest
    @CsvSource({"ΟΔΟΣ, οδοσ", "AΣ-, aσ-", "AΣ-B, aσ-b", "İSA, isa", "Ⓐ, Ⓐ"})
    void deve_entrar_com_o_email_que_digitou_quando_a_caixa_do_java_difere_da_do_banco(String digitado, String gravado,
            ApiClient api) {
        // prova: cadastrar e entrar com o mesmo texto; a caixa é a do banco · mata: String.toLowerCase (Σ final vira ς,
        // İ vira i + U+0307); Character.toLowerCase ponto a ponto (Ⓐ vira ⓐ, que o Postgres não casa de volta); gravar
        // como digitado (o e-mail deixa de sair em minúsculas)
        String marca = marca();
        String email = marca + digitado + "@exemplo.com";
        String esperado = marca + gravado + "@exemplo.com";

        Response r = cadastrar(api, email);

        assertThat(r.statusCode()).as(r.asString()).isEqualTo(201);
        assertThat(r.jsonPath().getString("email")).isEqualTo(esperado);
        assertThat(jdbc.queryForObject("select email::text from users where id = cast(? as uuid)", String.class,
                r.jsonPath().getString("id"))).isEqualTo(esperado);
        assertThat(entrar(api, email)).as("login com o texto do cadastro").isEqualTo(200);
        assertThat(entrar(api, esperado)).as("login com o texto devolvido").isEqualTo(200);
    }

    @Test
    void deve_responder_409_quando_so_a_caixa_do_sigma_final_muda(ApiClient api) {
        // prova: uma conta por endereço, como o citext o compara · mata: ς gravado, que deixa a mesma caixa postal virar
        // duas contas
        String marca = marca();
        assertThat(cadastrar(api, marca + "ΟΔΟΣ@exemplo.com").statusCode()).isEqualTo(201);

        Response r = cadastrar(api, marca + "οδοσ@exemplo.com");

        assertThat(r.statusCode()).as(r.asString()).isEqualTo(409);
    }

    @Test
    void deve_enviar_o_link_quando_o_pedido_vem_com_o_texto_do_cadastro(ApiClient api) {
        // prova: quem não consegue entrar também recuperava nada · mata: a busca do esqueci não achar o que o cadastro
        // gravou
        String marca = marca();
        String gravado = marca + "οδοσ@exemplo.com";
        Response r = cadastrar(api, marca + "ΟΔΟΣ@exemplo.com");
        assertThat(r.statusCode()).as(r.asString()).isEqualTo(201);

        assertThat(postar(api, ESQUECI, Map.of("email", marca + "ΟΔΟΣ@exemplo.com")).statusCode()).isEqualTo(202);

        assertThat(CaixaDeEmail.aguardar(gravado, 1).get(0).destinatarios()).containsExactly(gravado);
    }

    @Test
    void deve_contar_a_cota_do_esqueci_igual_em_qualquer_caixa_do_email(ApiClient api) {
        // prova: 3 pedidos por hora por caixa postal · mata: a chave da cota feita com o texto digitado
        String marca = marca();
        for (String grafia : new String[] {"ΟΔΟΣ-İ", "οδοσ-i", "Οδοσ-İ"}) {
            assertThat(postar(api, ESQUECI, Map.of("email", marca + grafia + "@exemplo.com")).statusCode())
                    .isEqualTo(202);
        }

        Response r = postar(api, ESQUECI, Map.of("email", marca + "οδοσ-İ@exemplo.com"));

        assertThat(r.statusCode()).as(r.asString()).isEqualTo(429);
    }

    @Test
    void deve_continuar_entrando_pela_grafia_gravada_quando_a_conta_e_anterior_a_regra(ApiClient api) {
        // prova: sem migration, a conta gravada com ς não é reescrita e não perde o acesso que tinha · mata: o login
        // trocar ς por σ (ou aplicar outra caixa) no que foi digitado
        String marca = marca();
        String antigo = marca + "οδος@exemplo.com";
        assertThat(cadastrar(api, marca + "novo@exemplo.com").statusCode()).isEqualTo(201);
        assertThat(jdbc.update("update users set email = cast(? as citext) where email::text = ?", antigo,
                marca + "novo@exemplo.com")).isEqualTo(1);

        assertThat(entrar(api, antigo)).isEqualTo(200);
        assertThat(entrar(api, marca + "ΟΔΟΣ@exemplo.com")).as("o que a conta antiga já não casava").isEqualTo(401);
    }
}
