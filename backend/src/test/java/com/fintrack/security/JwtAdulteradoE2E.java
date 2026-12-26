package com.fintrack.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.ApiClient;
import com.fintrack.testsupport.Cadastros;
import com.fintrack.testsupport.ChaveJwtDeTeste;
import com.fintrack.testsupport.E2ETest;
import com.fintrack.testsupport.JwtForge;
import com.fintrack.testsupport.ProblemaHttp;
import com.fintrack.testsupport.TestClock;
import io.restassured.response.Response;
import java.security.KeyPair;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * ADR-0002 4.2, «JWT adulterado», contra a aplicação de verdade (M-0029): a chave, o {@code kid} e o relógio são os da
 * aplicação. O detalhe de cada recusa está no {@code Es256AccessTokenVerifierTest}; aqui se prova que a cadeia o usa. O
 * «access token após logout» é da M-0009.
 */
@E2ETest
@Tag("seguranca")
class JwtAdulteradoE2E {

    private static final String ROTA = "/api/v1/users/me";

    @Autowired
    TestClock relogio;

    private record Sessao(UUID usuario, String access, String refresh) {
    }

    private static Sessao entrar(ApiClient api) {
        String email = Cadastros.emailUnico();
        Response c = api.requisicao().contentType("application/json").body(Cadastros.json(Cadastros.corpo(email)))
                .post(Cadastros.ROTA);
        assertThat(c.statusCode()).as(c.asString()).isEqualTo(201);
        Response r = api.requisicao().contentType("application/json")
                .body(Cadastros.json(Map.of("email", email, "password", Cadastros.SENHA))).post("/api/v1/auth/login");
        String cookie = r.header("Set-Cookie");
        return new Sessao(UUID.fromString(c.jsonPath().getString("id")), r.jsonPath().getString("accessToken"),
                cookie.substring("fintrack_rt=".length(), cookie.indexOf(';')));
    }

    private static Response eu(ApiClient api, String bearer) {
        return ApiClient.semContrato(api.porta()).requisicao().header("Authorization", "Bearer " + bearer).get(ROTA);
    }

    @Test
    void deve_responder_401_a_todo_token_adulterado_quando_so_uma_coisa_muda(ApiClient api) {
        // prova: a lista da 4.2 na cadeia real · mata: cadeia que só decodifica; kid ou relógio ignorados
        Sessao s = entrar(api);
        Instant agora = relogio.instant();
        KeyPair par = ChaveJwtDeTeste.PAR;
        String kid = ChaveJwtDeTeste.KID;
        Map<String, Object> bons = JwtForge.claims(s.usuario().toString(), UUID.randomUUID().toString(), agora,
                agora.plusSeconds(600));
        String controle = JwtForge.assinadoEs256(par, kid, bons);
        assertThat(eu(api, controle).statusCode()).as("controle: o forjado sem adulteração vale").isEqualTo(200);

        Map<String, String> ruins = new LinkedHashMap<>();
        ruins.put("alg none", JwtForge.algNone(bons));
        ruins.put("HS256 com a chave pública", JwtForge.hs256ComChavePublica(par, kid, bons));
        ruins.put("um byte da assinatura", JwtForge.comAssinaturaAdulterada(controle));
        ruins.put("outra chave", JwtForge.assinadoEs256(JwtForge.novoParEs256(), kid, bons));
        ruins.put("kid desconhecido", JwtForge.assinadoEs256(par, "test-kid-outro", bons));
        ruins.put("sem sub", JwtForge.assinadoEs256(par, kid, sem(bons, "sub")));
        ruins.put("sem jti", JwtForge.assinadoEs256(par, kid, sem(bons, "jti")));
        ruins.put("sub de ninguém", JwtForge.assinadoEs256(par, kid, com(bons, "sub", UUID.randomUUID().toString())));
        ruins.put("sub trocado sem reassinar",
                JwtForge.comCorpoTrocado(controle, com(bons, "sub", UUID.randomUUID().toString())));
        ruins.put("iat no futuro",
                JwtForge.assinadoEs256(par, kid, com(bons, "iat", agora.plusSeconds(300).getEpochSecond())));
        ruins.put("nbf no futuro",
                JwtForge.assinadoEs256(par, kid, com(bons, "nbf", agora.plusSeconds(300).getEpochSecond())));
        ruins.put("o refresh token como bearer", s.refresh());

        ruins.forEach((caso, token) -> {
            Response r = eu(api, token);
            assertThat(r.statusCode()).as(caso).isEqualTo(401);
            ProblemaHttp.exige(r, 401, "unauthenticated", ROTA);
            assertThat(r.header("WWW-Authenticate")).as(caso).isEqualTo("Bearer error=\"invalid_token\"");
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"bnVsbA.e30.AA", "IG51bGwg.e30.AA"})
    void deve_responder_401_e_nunca_500_quando_o_cabecalho_jose_e_null(String token, ApiClient api) {
        // prova: quem não tem conta nem chave não provoca erro interno · mata: exceção do parser escapando do
        // verificador («null» e « null » em base64url)
        Response r = eu(api, token);

        assertThat(r.statusCode()).as(r.asString()).isEqualTo(401);
        ProblemaHttp.exige(r, 401, "unauthenticated", ROTA);
        assertThat(r.header("WWW-Authenticate")).isEqualTo("Bearer error=\"invalid_token\"");
    }

    @Test
    void deve_responder_401_quando_o_access_token_do_login_passa_dos_15_minutos(ApiClient api) {
        // prova: exp pelo Clock da aplicação · mata: validar pelo relógio do sistema; exp ignorado
        Sessao s = entrar(api);
        assertThat(eu(api, s.access()).statusCode()).isEqualTo(200);

        relogio.avancar(Duration.ofMinutes(15));

        ProblemaHttp.exige(eu(api, s.access()), 401, "unauthenticated", ROTA);
    }

    private static Map<String, Object> sem(Map<String, Object> claims, String nome) {
        Map<String, Object> copia = new LinkedHashMap<>(claims);
        copia.remove(nome);
        return copia;
    }

    private static Map<String, Object> com(Map<String, Object> claims, String nome, Object valor) {
        Map<String, Object> copia = new LinkedHashMap<>(claims);
        copia.put(nome, valor);
        return copia;
    }
}
