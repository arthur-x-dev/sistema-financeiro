package com.fintrack.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.ApiClient;
import io.restassured.response.Response;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * CORS fechado (ADR-0003 regra 6; ADR-0002 4.2): sem {@code FINTRACK_CORS_ALLOWED_ORIGINS}, nenhuma origem recebe
 * {@code Access-Control-Allow-Origin}, nem a do servidor de desenvolvimento do Vite. As duas subclasses rodam o
 * mesmo contrato no perfil {@code test} e em {@code test+dev}: «fechado em todos os perfis, dev inclusive».
 */
@Tag("seguranca")
abstract class CorsFechadoContrato {

    private static final String ROTA = "/api/v1/rota-que-nao-existe";

    @ParameterizedTest
    @ValueSource(strings = {"http://localhost:5173", "http://localhost:8088", "http://localhost:3000",
        "https://evil.example", "null"})
    void deve_negar_o_preflight_quando_a_lista_de_origens_esta_vazia(String origem, ApiClient api) {
        // quando
        Response r = ApiClient.semContrato(api.porta()).requisicao()
                .header("Origin", origem)
                .header("Access-Control-Request-Method", "POST")
                .header("Access-Control-Request-Headers", "authorization,content-type")
                .options(ROTA);

        // então: qualquer status; o que não pode existir é o cabeçalho que libera a origem
        assertThat(r.header("Access-Control-Allow-Origin")).as("preflight de %s", origem).isNull();
        assertThat(r.header("Access-Control-Allow-Credentials")).as("credenciais de %s", origem).isNull();
        assertThat(r.header("Access-Control-Allow-Methods")).as("métodos de %s", origem).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://localhost:5173", "https://evil.example"})
    void deve_negar_a_chamada_simples_quando_a_lista_de_origens_esta_vazia(String origem, ApiClient api) {
        // quando
        Response r = ApiClient.semContrato(api.porta()).requisicao().header("Origin", origem).get(ROTA);

        // então: a resposta (401) existe, mas sem liberar a origem
        assertThat(r.statusCode()).isEqualTo(401);
        assertThat(r.header("Access-Control-Allow-Origin")).as("origem %s", origem).isNull();
        assertThat(r.header("Access-Control-Allow-Credentials")).isNull();
    }
}
