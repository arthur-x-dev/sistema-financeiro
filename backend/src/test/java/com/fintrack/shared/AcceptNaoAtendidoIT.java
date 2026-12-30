package com.fintrack.shared;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.Cadastros;
import com.fintrack.testsupport.IntegrationTest;
import com.jayway.jsonpath.JsonPath;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * M-0044 com a aplicação inteira: o 406 não deixa conta, sessão, rotação, tentativa contada nem exportação para trás.
 */
@IntegrationTest
@Tag("contrato-http")
class AcceptNaoAtendidoIT {

    private static final String LOGIN = "/api/v1/auth/login";
    private static final String REFRESH = "/api/v1/auth/refresh";
    private static final String XML = "application/xml";
    private static final String JSON = "application/json";
    private static final HttpClient HTTP = HttpClient.newHttpClient();

    @Value("${local.server.port}")
    int porta;

    @Autowired
    JdbcClient banco;

    // prova: cadastro recusado não grava a conta · mata: recusar depois do handler
    @Test
    void deve_nao_criar_a_conta_quando_o_cadastro_e_recusado_por_accept() throws Exception {
        String email = Cadastros.emailUnico();

        HttpResponse<String> r = pedir(Cadastros.ROTA, Cadastros.json(Cadastros.corpo(email)), XML, null, null);

        assertThat(r.statusCode()).as(r.body()).isEqualTo(406);
        assertThat(contas(email)).isZero();
    }

    // prova: login recusado não emite cookie, não grava sessão nem conta tentativa (seis senhas erradas em XML não
    // bloqueiam a conta) · mata: recusar depois do caso de uso
    @Test
    void deve_nao_abrir_sessao_nem_contar_tentativa_quando_o_login_e_recusado_por_accept() throws Exception {
        String email = cadastrar();

        for (int i = 0; i < 6; i++) {
            assertThat(pedir(LOGIN, credencial(email, "test-senha-errada-12345"), XML, null, null).statusCode())
                    .isEqualTo(406);
        }
        HttpResponse<String> r = pedir(LOGIN, credencial(email, Cadastros.SENHA), XML, null, null);

        assertThat(r.statusCode()).as(r.body()).isEqualTo(406);
        assertThat(r.headers().allValues("Set-Cookie")).isEmpty();
        assertThat(sessoes(email)).isZero();
        assertThat(pedir(LOGIN, credencial(email, Cadastros.SENHA), JSON, null, null).statusCode()).isEqualTo(200);
    }

    // prova: refresh recusado não rotaciona, e o mesmo cookie segue valendo (rotacionado sem o cliente saber, o uso
    // seguinte encerraria a sessão como reuso) · mata: recusar depois da rotação
    @Test
    void deve_nao_rotacionar_o_refresh_quando_recusado_por_accept() throws Exception {
        String email = cadastrar();
        String cookie = pedir(LOGIN, credencial(email, Cadastros.SENHA), JSON, null, null)
                .headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0];

        HttpResponse<String> recusado = pedir(REFRESH, null, XML, cookie, null);

        assertThat(recusado.statusCode()).as(recusado.body()).isEqualTo(406);
        assertThat(recusado.headers().allValues("Set-Cookie")).isEmpty();
        assertThat(sessoes(email)).isEqualTo(1);
        assertThat(pedir(REFRESH, null, JSON, cookie, null).statusCode()).isEqualTo(200);
    }

    // prova: exportação recusada não enfileira o pedido, também com o charset que o produces deixaria passar · mata:
    // recusar depois de gravar o pedido
    @Test
    void deve_nao_enfileirar_exportacao_quando_o_pedido_e_recusado_por_accept() throws Exception {
        String email = cadastrar();
        String acesso = JsonPath.read(pedir(LOGIN, credencial(email, Cadastros.SENHA), JSON, null, null).body(),
                "$.accessToken");

        for (String accept : new String[] {XML, "application/json;charset=ISO-8859-1"}) {
            HttpResponse<String> r = pedir("/api/v1/users/me/data-exports",
                    Cadastros.json(Map.of("currentPassword", Cadastros.SENHA)), accept, null, acesso);
            assertThat(r.statusCode()).as("%s: %s", accept, r.body()).isEqualTo(406);
        }

        assertThat(banco.sql("SELECT count(*) FROM data_exports e JOIN users u ON u.id = e.user_id WHERE u.email = ?")
                .param(email).query(Integer.class).single()).isZero();
    }

    private String cadastrar() throws Exception {
        String email = Cadastros.emailUnico();
        assertThat(pedir(Cadastros.ROTA, Cadastros.json(Cadastros.corpo(email)), JSON, null, null).statusCode())
                .isEqualTo(201);
        return email;
    }

    private static String credencial(String email, String senha) {
        return Cadastros.json(Map.of("email", email, "password", senha));
    }

    private int contas(String email) {
        return banco.sql("SELECT count(*) FROM users WHERE email = ?").param(email).query(Integer.class).single();
    }

    private int sessoes(String email) {
        return banco.sql("SELECT count(*) FROM refresh_tokens t JOIN users u ON u.id = t.user_id WHERE u.email = ?")
                .param(email).query(Integer.class).single();
    }

    private HttpResponse<String> pedir(String rota, String corpo, String accept, String cookie, String acesso)
            throws IOException, InterruptedException {
        HttpRequest.Builder pedido = HttpRequest.newBuilder(URI.create("http://localhost:" + porta + rota))
                .header("Accept", accept)
                .header("X-Correlation-Id", UUID.randomUUID().toString())
                .POST(corpo == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(corpo));
        if (corpo != null) {
            pedido.header("Content-Type", JSON);
        }
        if (cookie != null) {
            pedido.header("Cookie", cookie);
        }
        if (acesso != null) {
            pedido.header("Authorization", "Bearer " + acesso);
        }
        return HTTP.send(pedido.build(), HttpResponse.BodyHandlers.ofString());
    }
}
