package com.fintrack.integrations;

import static com.fintrack.integrations.Conexoes.PROVEDORES;
import static com.fintrack.integrations.Conexoes.ROTA;
import static com.fintrack.integrations.Conexoes.consentida;
import static com.fintrack.integrations.Conexoes.iniciar;
import static com.fintrack.integrations.Conexoes.ler;
import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.integrations.Conexoes.Sessao;
import com.fintrack.testsupport.ApiClient;
import com.fintrack.testsupport.E2ETest;
import com.fintrack.testsupport.ProblemaHttp;
import io.restassured.response.Response;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;

/** M-0064: sem agregador nem cofre, a aplicação sobe; o POST é 503, o webhook é 404 e o que já existe
 * continua legível. */
@E2ETest
@Tag("seguranca")
class ConexoesSemAgregadorE2E {

    @Autowired
    JdbcTemplate jdbc;

    @Value("${local.server.port}")
    int porta;

    @Test
    void deve_responder_404_no_webhook_sem_agregador(ApiClient api) {
        // prova: M-0068, seção 3.3: desligado, a rota não existe, e sem token · mata: 500 sem verificador; 401 do
        // bearer numa rota pública; aceitar sem segredo
        try (Webhooks provedor = new Webhooks(porta, "segredo-test-sem-agregador-0000000000")) {
            var r = provedor.enviar(Webhooks.SIMULADO, "{}".getBytes(java.nio.charset.StandardCharsets.UTF_8));

            assertThat(r.statusCode()).as(r.body()).isEqualTo(404);
            assertThat(r.body()).contains("urn:fintrack:problem:not-found");
        }
    }

    private String gravada(UUID usuario, String provedor) {
        String id = UUID.randomUUID().toString();
        jdbc.update("insert into bank_connections (id, user_id, provider, provider_connection_ref, status, "
                + "status_reason, credentials_enc, credentials_key_id, created_at, updated_at, version) "
                + "values (cast(? as uuid), ?, ?, ?, 'ERROR', 'PROVIDER_DISABLED', convert_to('test-cifrado', 'UTF8'), "
                + "'test-kid', now(), now(), 0)", id, usuario, provedor, "test-ref-" + id);
        return id;
    }

    @Test
    void deve_responder_lista_vazia_e_503_sem_gravar_nada(ApiClient api) {
        // prova: seção 3.3 da fase · mata: exigir o conector ou o cofre na partida; gravar PENDING antes de conferir
        Sessao s = consentida(api);

        Response provedores = ler(api, s, PROVEDORES);
        Response r = iniciar(api, s, null);

        assertThat(provedores.statusCode()).as(provedores.asString()).isEqualTo(200);
        assertThat(provedores.jsonPath().getList("$")).isEmpty();
        ProblemaHttp.exige(r, 503, "provider-unavailable", ROTA);
        assertThat(jdbc.queryForObject("select count(*) from bank_connections where user_id = ?", Integer.class,
                s.usuario())).isZero();
    }

    @Test
    void deve_listar_e_mostrar_o_que_ja_existe_sem_segredo_nem_referencia(ApiClient api) {
        // prova: GET não depende do provedor; simulated sai do id gravado · mata: GET que exige agregador; simulated
        // verdadeiro para qualquer provedor; coluna de credencial ou referência no JSON
        Sessao s = consentida(api);
        String simulada = gravada(s.usuario(), "simulado");
        String outra = gravada(s.usuario(), "test-outro");

        Response a = ler(api, s, ROTA + "/" + simulada);
        Response b = ler(api, s, ROTA + "/" + outra);
        Response lista = ler(api, s, ROTA);

        assertThat(a.statusCode()).as(a.asString()).isEqualTo(200);
        assertThat(a.jsonPath().getBoolean("simulated")).isTrue();
        assertThat(a.jsonPath().getString("statusReason")).isEqualTo("PROVIDER_DISABLED");
        assertThat(b.jsonPath().getBoolean("simulated")).isFalse();
        assertThat(lista.jsonPath().getList("content")).hasSize(2);
        assertThat(a.asString() + b.asString() + lista.asString())
                .doesNotContain("test-ref-", "test-cifrado", "test-kid", "credential", "providerConnectionRef");
    }

    @Test
    void deve_esconder_a_excluida_e_desempatar_pelo_id(ApiClient api) {
        // prova (confronto): excluída não é lida nem contada, e o empate em created_at segue o id nas duas ordens ·
        // mata: lista ou leitura sem o deleted_at; desempate sem o id ou invertido
        Sessao s = consentida(api);
        List<String> vivas = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            vivas.add(gravada(s.usuario(), "simulado"));
        }
        String excluida = gravada(s.usuario(), "simulado");
        jdbc.update("update bank_connections set deleted_at = now() where id = cast(? as uuid)", excluida);
        jdbc.update("update bank_connections set created_at = timestamptz '2026-01-10T12:00:00Z' where user_id = ?",
                s.usuario());
        vivas.sort(null);

        Response padrao = ler(api, s, ROTA);

        assertThat(padrao.jsonPath().getList("content.id", String.class)).containsExactlyElementsOf(vivas);
        assertThat(padrao.jsonPath().getInt("page.totalElements")).isEqualTo(4);
        assertThat(ler(api, s, ROTA + "?sort=createdAt,asc").jsonPath().getList("content.id", String.class))
                .containsExactlyElementsOf(vivas);
        ProblemaHttp.exige(ler(api, s, ROTA + "/" + excluida), 404, "not-found", ROTA + "/" + excluida);
    }
}
