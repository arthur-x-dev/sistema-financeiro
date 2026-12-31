package com.fintrack.integrations;

import static com.fintrack.integrations.Conexoes.PROVEDORES;
import static com.fintrack.integrations.Conexoes.ROTA;
import static com.fintrack.integrations.Conexoes.autenticado;
import static com.fintrack.integrations.Conexoes.consentida;
import static com.fintrack.integrations.Conexoes.entrar;
import static com.fintrack.integrations.Conexoes.iniciar;
import static com.fintrack.integrations.Conexoes.ler;
import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.integrations.Conexoes.Sessao;
import com.fintrack.testsupport.ApiClient;
import com.fintrack.testsupport.E2ETest;
import com.fintrack.testsupport.ProblemaHttp;
import io.restassured.response.Response;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;

/** M-0064: iniciar, listar e ver conexões de ponta a ponta, com o simulado no WireMock. */
@E2ETest
@ExtendWith(OutputCaptureExtension.class)
@Tag("seguranca")
class ConexoesE2E extends ComAgregador {

    @Autowired
    JdbcTemplate jdbc;

    private int conexoesDe(Sessao s) {
        return jdbc.queryForObject("select count(*) from bank_connections where user_id = ?", Integer.class,
                s.usuario());
    }

    private Map<String, Object> linha(String id) {
        return jdbc.queryForMap("select status, status_reason, provider, provider_connection_ref, "
                + "credentials_enc is not null as com_credencial, credentials_key_id from bank_connections "
                + "where id = cast(? as uuid)", id);
    }

    private List<Map<String, Object>> trilha(String id) {
        return jdbc.queryForList("select action, actor_user_id, details::text as detalhes from audit_log "
                + "where entity_type = 'bank_connection' and entity_id = cast(? as uuid) order by id", id);
    }

    private List<Map<String, Object>> eventos(String id) {
        return jdbc.queryForList("select aggregate_type, event_type, (payload->'data')::text as dados, "
                + "payload::text as tudo from outbox_events where aggregate_id = cast(? as uuid) order by occurred_at",
                id);
    }

    @Test
    void deve_iniciar_a_conexao_e_entregar_o_handoff_uma_vez_so(ApiClient api, CapturedOutput log) {
        // prova: 201 com PENDING e handoff; GET e lista sem handoff, referência nem credencial · mata: handoff gravado e
        // devolvido no GET; referência do provedor na resposta; credencial no log; returnUrl sem /conexoes
        Sessao s = consentida(api);

        Response r = iniciar(api, s, NUBANK);

        assertThat(r.statusCode()).as(r.asString()).isEqualTo(201);
        String id = r.jsonPath().getString("id");
        assertThat(r.jsonPath().getString("status")).isEqualTo("PENDING");
        assertThat(r.jsonPath().getString("provider")).isEqualTo("simulado");
        assertThat(r.jsonPath().getBoolean("simulated")).isTrue();
        assertThat(r.jsonPath().getString("institutionId")).isEqualTo(NUBANK);
        assertThat(r.jsonPath().getString("handoff.type")).isEqualTo("REDIRECT");
        assertThat(r.jsonPath().getString("handoff.url")).endsWith("test-handoff-" + id);
        assertThat(r.jsonPath().getString("handoff.expiresAt")).isEqualTo("2099-01-01T00:00:00Z");
        assertThat(r.asString()).doesNotContain("test-credencial", "sim-" + id);
        assertThat(PROVEDOR.getAllServeEvents()).extracting(e -> e.getRequest().getBodyAsString())
                .anySatisfy(corpo -> assertThat(corpo).contains(id, "/conexoes\""))
                .noneSatisfy(corpo -> assertThat(corpo).contains(s.usuario().toString()));

        Response lida = ler(api, s, ROTA + "/" + id);
        assertThat(lida.statusCode()).isEqualTo(200);
        assertThat(lida.jsonPath().getMap("$")).doesNotContainKey("handoff");
        assertThat(lida.jsonPath().getString("createdAt")).isEqualTo(r.jsonPath().getString("createdAt"));
        Response lista = ler(api, s, ROTA);
        assertThat(lista.jsonPath().getList("content.id", String.class)).containsExactly(id);
        assertThat(lida.asString() + lista.asString()).doesNotContain("test-handoff", "test-credencial", "sim-" + id);
        assertThat(log.getAll()).doesNotContain("test-handoff-" + id, "test-credencial-" + id);
    }

    @Test
    void deve_gravar_referencia_trilha_e_um_evento_so_com_ids(ApiClient api) {
        // prova: a criação grava trilha e outbox; a mensagem leva só ids · mata: evento sem trilha; handoff, referência
        // ou instituição na mensagem; segunda transação que não grava a referência
        Sessao s = consentida(api);

        String id = iniciar(api, s, NUBANK).jsonPath().getString("id");

        assertThat(linha(id)).containsEntry("status", "PENDING").containsEntry("provider_connection_ref", "sim-" + id)
                .containsEntry("com_credencial", true).containsEntry("credentials_key_id", "k1");
        assertThat(trilha(id)).singleElement().satisfies(t -> {
            assertThat(t.get("action")).isEqualTo("BANK_CONNECTION_CREATED");
            assertThat(t.get("actor_user_id")).isEqualTo(s.usuario());
            assertThat((String) t.get("detalhes")).contains("PENDING", "simulado")
                    .doesNotContain("test-handoff", "test-credencial", "sim-" + id);
        });
        assertThat(eventos(id)).singleElement().satisfies(e -> {
            assertThat(e.get("aggregate_type")).isEqualTo("BankConnection");
            assertThat(e.get("event_type")).isEqualTo("BankConnectionStatusChanged");
            assertThat((String) e.get("dados")).isEqualTo(
                    "{\"userId\": \"" + s.usuario() + "\", \"connectionId\": \"" + id + "\"}");
            assertThat((String) e.get("tudo")).doesNotContain("test-handoff", "test-credencial", "sim-", "simulado");
        });
    }

    @Test
    void deve_recusar_com_409_sem_consentimento_vigente_sem_gravar_nem_chamar_o_provedor(ApiClient api) {
        // prova: BANK_SHARING nunca dado e retirado · mata: não conferir; conferir só a existência de um registro
        Sessao nunca = entrar(api);
        Sessao retirou = consentida(api);
        assertThat(autenticado(api, retirou).delete(Conexoes.CONSENTIMENTOS + "/BANK_SHARING").statusCode())
                .isEqualTo(204);
        int antes = chamadasCom(C6);

        for (Sessao s : List.of(nunca, retirou)) {
            ProblemaHttp.exige(iniciar(api, s, C6), 409, "conflict", ROTA);
            assertThat(conexoesDe(s)).isZero();
        }

        assertThat(chamadasCom(C6)).isEqualTo(antes);
    }

    @Test
    void deve_apontar_o_campo_quando_a_instituicao_nao_existe(ApiClient api) {
        // prova: 400 no campo, sem linha, sem evento e sem chamada · mata: chave estrangeira como 500 ou 409;
        // provedor chamado antes de gravar
        Sessao s = consentida(api);
        String desconhecida = UUID.randomUUID().toString();

        Response r = iniciar(api, s, desconhecida);

        ProblemaHttp.exige(r, 400, "validation", ROTA);
        assertThat(ProblemaHttp.campos(r)).containsExactly("institutionId");
        assertThat(conexoesDe(s)).isZero();
        assertThat(chamadasCom(desconhecida)).isZero();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            {"institutionId":"x"}             | institutionId
            {"institutionId":1}               | institutionId
            {"institutionId":true}            | institutionId
            {"institutionId":{}}              | institutionId
            {"institutionId":"1-1-1-1-1-1-1"} | institutionId
            {"teste":"x"}                     | teste
            []                                | body
            {                                 | body
            """)
    void deve_responder_400_e_nunca_500_a_corpo_fora_da_forma(String corpo, String campo, ApiClient comContrato) {
        // prova: entrada hostil no POST é 400 · mata: conversão que estoura como 500; campo desconhecido aceito
        ApiClient api = ApiClient.semContrato(comContrato.porta());
        Sessao s = consentida(api);

        Response r = autenticado(api, s).contentType("application/json").body(corpo).post(ROTA);

        ProblemaHttp.exige(r, 400, "validation", ROTA);
        assertThat(ProblemaHttp.campos(r)).containsExactly(campo);
        assertThat(conexoesDe(s)).isZero();
    }

    @ParameterizedTest
    @CsvSource({"page=-1,page", "page=99999999999,page", "size=0,size", "size=101,size", "size=x,size",
        "sort=provider,sort", "'sort=createdAt,up',sort", "status=active,status", "status=TODAS,status",
        "status=%00,status"})
    void deve_recusar_filtro_e_pagina_fora_do_contrato(String consulta, String campo, ApiClient comContrato) {
        // prova: 400 no parâmetro · mata: ordenação livre virando ORDER BY; enum por valueOf como 500
        ApiClient api = ApiClient.semContrato(comContrato.porta());
        Sessao s = entrar(api);

        Response r = autenticado(api, s).urlEncodingEnabled(false).get(ROTA + "?" + consulta);

        ProblemaHttp.exige(r, 400, "validation", ROTA);
        assertThat(ProblemaHttp.campos(r)).containsExactly(campo);
    }

    @Test
    void deve_responder_vazio_na_ultima_pagina_possivel_e_400_no_id_que_nao_e_uuid(ApiClient comContrato) {
        // prova: page no teto do int não estoura o deslocamento · mata: offset em int (negativo, 500)
        ApiClient api = ApiClient.semContrato(comContrato.porta());
        Sessao s = entrar(api);

        Response r = ler(api, s, ROTA + "?page=2147483647&size=100");

        assertThat(r.statusCode()).as(r.asString()).isEqualTo(200);
        assertThat(r.jsonPath().getList("content")).isEmpty();
        ProblemaHttp.exige(ler(api, s, ROTA + "/abc"), 400, "validation", ROTA + "/abc");
    }

    @ParameterizedTest
    @CsvSource({FORA + ",PROVIDER_UNAVAILABLE", LIMITADO + ",PROVIDER_UNAVAILABLE",
        RECUSADO + ",PROVIDER_INVALID_RESPONSE"})
    void deve_marcar_erro_e_responder_503_quando_o_provedor_falha(String instituicao, String motivo, ApiClient api,
            CapturedOutput log) {
        // prova: falha vira ERROR com motivo, trilha e evento, sem credencial, e a vaga da PENDING se libera · mata:
        // falha deixada PENDING; 500; mensagem do provedor no corpo ou no log; índice único que também prende ERROR
        Sessao s = consentida(api);

        Response r = iniciar(api, s, instituicao);

        ProblemaHttp.exige(r, 503, "provider-unavailable", ROTA);
        assertThat(r.asString()).doesNotContain("test-mensagem-do-provedor", "handoff");
        Response lista = ler(api, s, ROTA);
        assertThat(lista.jsonPath().getList("content.status", String.class)).containsExactly("ERROR");
        String id = lista.jsonPath().getString("content[0].id");
        assertThat(lista.jsonPath().getString("content[0].statusReason")).isEqualTo(motivo);
        assertThat(linha(id)).containsEntry("status_reason", motivo).containsEntry("provider_connection_ref", null)
                .containsEntry("com_credencial", false);
        assertThat(trilha(id)).extracting(t -> t.get("action"))
                .containsExactly("BANK_CONNECTION_CREATED", "BANK_CONNECTION_STATUS_CHANGED");
        assertThat((String) trilha(id).get(1).get("detalhes")).contains("PENDING", "ERROR", motivo);
        assertThat(eventos(id)).hasSize(2);
        assertThat(log.getAll()).doesNotContain("test-mensagem-do-provedor");

        assertThat(iniciar(api, s, instituicao).statusCode()).as("a ERROR não ocupa a vaga").isEqualTo(503);
        assertThat(conexoesDe(s)).isEqualTo(2);
    }

    @Test
    void deve_permitir_uma_pendente_por_pessoa_e_instituicao_inclusive_sem_instituicao(ApiClient api) {
        // prova: o segundo pedido é 409; outra instituição e outra pessoa passam · mata: índice sem NULLS NOT DISTINCT;
        // índice só por pessoa; índice sem a pessoa
        Sessao a = consentida(api);
        Sessao b = consentida(api);
        for (String instituicao : new String[] {NUBANK, null}) {
            assertThat(iniciar(api, a, instituicao).statusCode()).isEqualTo(201);
            ProblemaHttp.exige(iniciar(api, a, instituicao), 409, "conflict", ROTA);
        }

        assertThat(iniciar(api, a, C6).statusCode()).isEqualTo(201);
        assertThat(iniciar(api, b, NUBANK).statusCode()).isEqualTo(201);
        assertThat(iniciar(api, b, null).statusCode()).isEqualTo(201);
        assertThat(conexoesDe(a)).isEqualTo(3);
    }

    @Test
    void deve_esconder_a_conexao_de_outra_pessoa(ApiClient api) {
        // prova: 404 e fora da lista para B · mata: consulta sem o dono; 403
        Sessao a = consentida(api);
        Sessao b = consentida(api);
        String id = iniciar(api, a, NUBANK).jsonPath().getString("id");

        ProblemaHttp.exige(ler(api, b, ROTA + "/" + id), 404, "not-found", ROTA + "/" + id);
        assertThat(ler(api, b, ROTA).jsonPath().getList("content")).isEmpty();
        assertThat(ler(api, b, ROTA).jsonPath().getInt("page.totalElements")).isZero();
    }

    @Test
    void deve_filtrar_ordenar_e_paginar_a_lista(ApiClient api) {
        // prova: padrão createdAt,desc, asc a pedido, filtro e total · mata: ordem padrão ascendente; filtro ignorado;
        // total da página no lugar do total
        Sessao s = consentida(api);
        String primeira = iniciar(api, s, NUBANK).jsonPath().getString("id");
        iniciar(api, s, FORA);
        String terceira = iniciar(api, s, C6).jsonPath().getString("id");

        List<String> ids = ler(api, s, ROTA).jsonPath().getList("content.id", String.class);
        assertThat(ids).hasSize(3).startsWith(terceira).endsWith(primeira);
        assertThat(ler(api, s, ROTA + "?sort=createdAt,asc").jsonPath().getList("content.id", String.class))
                .containsExactlyElementsOf(ids.reversed());
        Response pendentes = ler(api, s, ROTA + "?status=PENDING&size=1&page=1");
        assertThat(pendentes.jsonPath().getList("content.id", String.class)).containsExactly(primeira);
        assertThat(pendentes.jsonPath().getInt("page.totalElements")).isEqualTo(2);
        assertThat(pendentes.jsonPath().getInt("page.totalPages")).isEqualTo(2);
    }

    @Test
    void deve_listar_o_simulado_entre_os_provedores(ApiClient api) {
        // prova: a tela sabe que é simulado · mata: lista vazia com agregador ligado; simulated falso
        Sessao s = entrar(api);

        Response r = ler(api, s, PROVEDORES);

        assertThat(r.statusCode()).as(r.asString()).isEqualTo(200);
        assertThat(r.jsonPath().getList("$")).containsExactly(Map.of("id", "simulado", "simulated", true));
    }
}
