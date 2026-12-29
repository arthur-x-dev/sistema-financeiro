package com.fintrack.users;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.BancoProprio;
import com.fintrack.testsupport.Cadastros;
import com.fintrack.testsupport.ChavesDeTeste;
import com.fintrack.testsupport.RelogioDeTeste;
import io.restassured.RestAssured;
import io.restassured.response.Response;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** M-0015: o último {@code ADMIN} não deixa os outros sem administrador. Banco próprio: a conta é de toda a tabela. */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"management.server.port=0", ChavesDeTeste.PROPRIEDADE_AUDITORIA_IP_HMAC, "fintrack.signup.mode=OPEN"})
@ActiveProfiles("test")
@Import(RelogioDeTeste.class)
// justificativa (ADR-0002 seção 7): banco próprio; em cache, o pool dele soma ao dos outros
@DirtiesContext
@Tag("seguranca")
class ExclusaoDoAdminIT {

    @DynamicPropertySource
    static void bancoProprio(DynamicPropertyRegistry registro) {
        BancoProprio.registrar(registro);
    }

    @Value("${local.server.port}")
    int porta;

    @Autowired
    JdbcTemplate jdbc;

    private record Conta(UUID id, String access) {
    }

    @BeforeEach
    void esvaziar() {
        jdbc.update("delete from refresh_tokens");
        jdbc.update("delete from consents");
        jdbc.update("delete from users");
    }

    private Response postar(String rota, Map<String, Object> corpo) {
        return RestAssured.given().baseUri("http://localhost").port(porta).contentType("application/json")
                .body(Cadastros.json(corpo)).post(rota);
    }

    private Conta conta(boolean admin) {
        String email = Cadastros.emailUnico();
        Response c = postar(Cadastros.ROTA, Cadastros.corpo(email));
        assertThat(c.statusCode()).as(c.asString()).isEqualTo(201);
        UUID id = UUID.fromString(c.jsonPath().getString("id"));
        if (admin) {
            jdbc.update("update users set roles = array['USER','ADMIN'] where id = ?", id);
        }
        return new Conta(id, postar("/api/v1/auth/login", Map.of("email", email, "password", Cadastros.SENHA))
                .jsonPath().getString("accessToken"));
    }

    private Response excluir(Conta conta) {
        return RestAssured.given().baseUri("http://localhost").port(porta).contentType("application/json")
                .header("Authorization", "Bearer " + conta.access())
                .body(Cadastros.json(Map.of("currentPassword", Cadastros.SENHA))).delete("/api/v1/users/me");
    }

    private String status(Conta conta) {
        return jdbc.queryForObject("select status from users where id = ?", String.class, conta.id());
    }

    @Test
    void deve_recusar_com_409_o_unico_admin_quando_ha_outros_usuarios() {
        // prova: a instância não fica sem administrador · mata: sem a conferência; conferência que não desfaz
        Conta admin = conta(true);
        conta(false);

        Response r = excluir(admin);

        assertThat(r.statusCode()).as(r.asString()).isEqualTo(409);
        assertThat(r.jsonPath().getString("type")).isEqualTo("urn:fintrack:problem:conflict");
        assertThat(status(admin)).isEqualTo("ACTIVE");
        assertThat(jdbc.queryForObject("select count(*) from refresh_tokens where user_id = ? and revoked_at is null",
                Integer.class, admin.id())).isEqualTo(1);
    }

    @Test
    void nao_deve_gastar_tentativas_quando_o_unico_admin_insiste_na_exclusao() {
        // prova: 409 com a senha certa não vira 429 nem tranca a troca de senha · mata: conflito contado como erro
        Conta admin = conta(true);
        conta(false);

        for (int i = 0; i < 7; i++) {
            Response r = excluir(admin);
            assertThat(r.statusCode()).as("pedido " + (i + 1) + ": " + r.asString()).isEqualTo(409);
        }
        Response troca = RestAssured.given().baseUri("http://localhost").port(porta).contentType("application/json")
                .header("Authorization", "Bearer " + admin.access())
                .body(Cadastros.json(Map.of("currentPassword", Cadastros.SENHA, "newPassword",
                        "test-senha-nova-do-admin-123")))
                .put("/api/v1/users/me/password");

        assertThat(troca.statusCode()).as(troca.asString()).isEqualTo(200);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void deve_excluir_o_admin_quando_nao_sobra_ninguem_sem_administrador(boolean comOutroApagado) {
        // prova: o dono sozinho ainda exerce o direito de excluir · mata: 409 para todo último ADMIN; conta apagada
        // contada como «outro usuário»
        Conta admin = conta(true);
        if (comOutroApagado) {
            Conta outro = conta(false);
            jdbc.update("update users set status = 'PENDING_DELETION', deleted_at = now() where id = ?", outro.id());
        }

        assertThat(excluir(admin).statusCode()).isEqualTo(202);
        assertThat(status(admin)).isEqualTo("PENDING_DELETION");
    }

    @Test
    void deve_excluir_um_admin_quando_ha_outro_ativo() {
        // prova: a regra é sobre o último · mata: 409 para todo ADMIN
        Conta admin = conta(true);
        conta(true);

        assertThat(excluir(admin).statusCode()).isEqualTo(202);
    }

    @Test
    void nao_deve_contar_o_admin_em_carencia_como_outro_administrador() {
        // prova: o admin que já saiu não administra · mata: contar qualquer linha com o papel
        Conta primeiro = conta(true);
        Conta segundo = conta(true);
        conta(false);
        assertThat(excluir(primeiro).statusCode()).isEqualTo(202);

        assertThat(excluir(segundo).statusCode()).isEqualTo(409);
    }
}
