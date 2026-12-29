package com.fintrack.users;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.ApiClient;
import com.fintrack.testsupport.Cadastros;
import com.fintrack.testsupport.E2ETest;
import com.fintrack.testsupport.Mensagens;
import com.fintrack.testsupport.ProblemaHttp;
import com.fintrack.users.application.port.in.ProcessDataExports;
import io.restassured.response.Response;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** M-0043, o {@code displayName} com a mesma regra no cadastro e no perfil: aplicação e Postgres reais. */
@E2ETest
@Tag("seguranca")
class NomeDeExibicaoE2E {

    private static final String PERFIL = "/api/v1/users/me";

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    ProcessDataExports exportacoes;

    private static Response cadastrar(ApiClient api, String email, String nome) {
        return ApiClient.semContrato(api.porta()).requisicao().contentType("application/json")
                .body(Cadastros.json(Cadastros.corpoCom(email, "displayName", nome))).post(Cadastros.ROTA);
    }

    private static String entrar(ApiClient api, String email) {
        Response r = api.requisicao().contentType("application/json")
                .body(Cadastros.json(Map.of("email", email, "password", Cadastros.SENHA))).post("/api/v1/auth/login");
        assertThat(r.statusCode()).as(r.asString()).isEqualTo(200);
        return r.jsonPath().getString("accessToken");
    }

    private static Response eu(ApiClient api, String access) {
        return api.requisicao().header("Authorization", "Bearer " + access).get(PERFIL);
    }

    private static Response editar(ApiClient api, String access, String etag, Map<String, Object> corpo) {
        return ApiClient.semContrato(api.porta()).requisicao().header("Authorization", "Bearer " + access)
                .header("If-Match", etag).contentType("application/json").body(Cadastros.json(corpo)).patch(PERFIL);
    }

    private int contas(String email) {
        return jdbc.queryForObject("select count(*) from users where email = cast(? as citext)", Integer.class, email);
    }

    private String nomeGravado(String email) {
        return jdbc.queryForObject("select display_name from users where email = cast(? as citext)", String.class, email);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Ana\nBia", "Ana\u202Egpj.exe", "\u3164"})
    void deve_recusar_no_cadastro_como_o_perfil_recusa_e_nao_criar_conta(String nome, ApiClient api) {
        // prova: o defeito da ficha, na aplicação real · mata: regra só no PATCH; mensagem ou campo diferentes
        String dono = Cadastros.emailUnico();
        assertThat(cadastrar(api, dono, "Teste Ana").statusCode()).isEqualTo(201);
        Response doPerfil = editar(api, entrar(api, dono), "\"0\"", Map.of("displayName", nome));
        ProblemaHttp.exige(doPerfil, 400, "validation", PERFIL);
        String email = Cadastros.emailUnico();

        Response doCadastro = cadastrar(api, email, nome);

        ProblemaHttp.exige(doCadastro, 400, "validation", Cadastros.ROTA);
        assertThat(doCadastro.jsonPath().getList("errors")).isEqualTo(doPerfil.jsonPath().getList("errors"))
                .isEqualTo(List.of(Map.of("field", "displayName", "message", Mensagens.ptBr("validation.nome"))));
        assertThat(contas(email)).isZero();
    }

    @Test
    void deve_gravar_e_responder_o_nome_sem_os_espacos_das_pontas(ApiClient api) {
        // prova: o strip chega à resposta, ao banco e ao GET · mata: aparar só para validar; resposta com o enviado
        String email = Cadastros.emailUnico();

        Response r = cadastrar(api, email, "  Teste Zuleica\n");

        assertThat(r.statusCode()).as(r.asString()).isEqualTo(201);
        assertThat(r.jsonPath().getString("displayName")).isEqualTo("Teste Zuleica");
        assertThat(nomeGravado(email)).isEqualTo("Teste Zuleica");
        assertThat(eu(api, entrar(api, email)).jsonPath().getString("displayName")).isEqualTo("Teste Zuleica");
    }

    @Test
    void deve_publicar_no_cadastro_a_mesma_descricao_do_nome_que_no_perfil(ApiClient api) {
        // prova: o contrato avisa do teto e do aparo nas duas rotas · mata: mudar o comportamento sem o contrato
        Response r = ApiClient.semContrato(api.porta()).requisicao().get("/v3/api-docs");

        String esquemas = "components.schemas.";
        String doPerfil = r.jsonPath().getString(esquemas + "UpdateProfileRequest.properties.displayName.description");
        assertThat(doPerfil).contains("espaços das pontas");
        assertThat(r.jsonPath().getString(esquemas + "CadastroRequest.properties.displayName.description"))
                .isEqualTo(doPerfil);
    }

    @Test
    void deve_deixar_a_conta_antiga_entrar_ler_editar_outro_campo_e_exportar(ApiClient api) {
        // fixa o comportamento atual (verde já): conta gravada antes da regra, sem migration · mata: validar o que sai;
        // revalidar o nome gravado no PATCH de outro campo; CHECK no banco que trave a linha
        String email = Cadastros.emailUnico();
        assertThat(cadastrar(api, email, "Teste Ana").statusCode()).isEqualTo(201);
        String antigo = "Teste\n\u202EAna ";
        assertThat(jdbc.update("update users set display_name = ? where email = cast(? as citext)", antigo, email))
                .isEqualTo(1);
        String access = entrar(api, email);

        Response lido = eu(api, access);
        assertThat(lido.statusCode()).as(lido.asString()).isEqualTo(200);
        assertThat(lido.jsonPath().getString("displayName")).isEqualTo(antigo);

        Response outro = editar(api, access, lido.header("ETag"), Map.of("timezone", "America/Recife"));
        assertThat(outro.statusCode()).as(outro.asString()).isEqualTo(200);
        assertThat(nomeGravado(email)).isEqualTo(antigo);

        ProblemaHttp.exige(editar(api, access, outro.header("ETag"), Map.of("displayName", antigo)), 400,
                "validation", PERFIL);

        // o corpo já vai com a senha que a M-0034 passa a exigir; antes dela a rota o ignora (por isso sem o contrato)
        Response pedido = ApiClient.semContrato(api.porta()).requisicao().header("Authorization", "Bearer " + access)
                .contentType("application/json").body(Cadastros.json(Map.of("currentPassword", Cadastros.SENHA)))
                .post(PERFIL + "/data-exports");
        assertThat(pedido.statusCode()).as(pedido.asString()).isEqualTo(202);
        exportacoes.process();
        Response pronto = api.requisicao().header("Authorization", "Bearer " + access)
                .get(PERFIL + "/data-exports/" + pedido.jsonPath().getString("id"));
        assertThat(pronto.jsonPath().getString("data.users[0].display_name")).isEqualTo(antigo);
    }
}
