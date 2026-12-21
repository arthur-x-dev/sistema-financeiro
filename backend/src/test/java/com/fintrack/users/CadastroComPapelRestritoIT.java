package com.fintrack.users;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.Cadastros;
import com.fintrack.testsupport.ChavesDeTeste;
import com.fintrack.testsupport.DoisPapeis;
import com.fintrack.testsupport.ProblemaHttp;
import com.fintrack.testsupport.RelogioDeTeste;
import com.fintrack.testsupport.Repo;
import io.restassured.RestAssured;
import io.restassured.response.Response;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * M-0006 sobre os dois papéis da decisão D5 (M-0005): a aplicação conecta como {@code fintrack_app}, o Flyway migra como
 * o DONO. A V3 não faz GRANT: {@code users} e {@code consents} nascem com DML para a aplicação por
 * {@code ALTER DEFAULT PRIVILEGES} do script (docs/references/privilegios-do-postgres-em-teste.md, regra 3). Prova que o
 * cadastro inteiro funciona com o papel restrito (usuário, consentimentos, trilha, citext) e que ninguém, nem a
 * aplicação, tem {@code TRUNCATE} nas duas tabelas novas. Só LÊ o Postgres singleton de {@link DoisPapeis}: não reaplica
 * script nem muda privilégio (regra 1 do mesmo documento).
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"management.server.port=0", ChavesDeTeste.PROPRIEDADE_AUDITORIA_IP_HMAC, "fintrack.signup.mode=OPEN"})
@ActiveProfiles("test")
@Import(RelogioDeTeste.class)
@Tag("seguranca")
@Tag("lgpd")
class CadastroComPapelRestritoIT {

    @DynamicPropertySource
    static void bancoComDoisPapeis(DynamicPropertyRegistry registro) {
        DoisPapeis.registrar(registro);
    }

    @Value("${local.server.port}")
    int porta;

    @Autowired
    JdbcTemplate jdbc;

    private Response cadastrar(String email) {
        return RestAssured.given().baseUri("http://localhost").port(porta).contentType("application/json")
                .body(Cadastros.json(Cadastros.corpo(email))).post(Cadastros.ROTA);
    }

    private static String comoDono(String sql) throws SQLException {
        try (Connection c = DoisPapeis.comoDono().getConnection(); Statement s = c.createStatement();
                ResultSet rs = s.executeQuery(sql)) {
            rs.next();
            return rs.getString(1);
        }
    }

    @Test
    void deve_cadastrar_pelo_papel_restrito_e_gravar_usuario_consentimentos_e_trilha_quando_a_aplicacao_e_fintrack_app()
            throws SQLException {
        // dado
        assertThat(jdbc.queryForObject("select current_user", String.class)).isEqualTo(DoisPapeis.PAPEL_DA_APLICACAO);
        String email = Cadastros.emailUnico();

        // quando
        Response r = cadastrar(email);

        // então: lido pelo DONO, para provar que a linha existe e que quem gravou foi a aplicação restrita
        assertThat(r.statusCode()).as(r.asString()).isEqualTo(201);
        UUID id = UUID.fromString(r.jsonPath().getString("id"));
        assertThat(comoDono("select count(*) from users where id = '" + id + "'")).isEqualTo("1");
        assertThat(comoDono("select count(*) from consents where user_id = '" + id + "'")).isEqualTo("2");
        assertThat(comoDono("select count(*) from audit_log where entity_id = '" + id + "'")).isEqualTo("1");
    }

    @Test
    void deve_responder_409_com_o_papel_restrito_quando_o_email_repete_em_outra_caixa() {
        // dado: o índice único e o citext funcionam para fintrack_app (o tipo vive no schema public)
        String email = Cadastros.emailUnico();
        assertThat(cadastrar(email).statusCode()).isEqualTo(201);

        // quando
        Response r = cadastrar(email.toUpperCase(java.util.Locale.ROOT));

        // então
        ProblemaHttp.exige(r, 409, "conflict", Cadastros.ROTA);
    }

    @Test
    void deve_dar_dml_e_negar_truncate_em_users_e_consents_quando_se_consulta_o_catalogo() throws SQLException {
        for (String tabela : new String[] {"users", "consents"}) {
            for (String privilegio : new String[] {"SELECT", "INSERT", "UPDATE", "DELETE"}) {
                assertThat(comoDono("select has_table_privilege('fintrack_app', 'public." + tabela + "', '" + privilegio
                        + "')")).as("%s em %s", privilegio, tabela).isEqualTo("t");
            }
            assertThat(comoDono("select has_table_privilege('fintrack_app', 'public." + tabela + "', 'TRUNCATE')"))
                    .as("TRUNCATE em %s", tabela).isEqualTo("f");
        }
    }

    @Test
    void deve_ter_migrado_a_v3_com_o_dono_e_sem_grant_na_migration_quando_o_contexto_sobe() throws Exception {
        // então: quem criou as tabelas foi o dono; o papel da aplicação não é dono delas
        assertThat(comoDono("select installed_by from flyway_schema_history where version = '3' and success"))
                .isEqualTo(DoisPapeis.dono());
        assertThat(comoDono("select string_agg(tableowner, ',') from pg_tables where schemaname = 'public' "
                + "and tablename in ('users', 'consents')")).isEqualTo(DoisPapeis.dono() + "," + DoisPapeis.dono());
        java.nio.file.Path pasta = Repo.doRepositorio("backend/src/main/resources/db/migration");
        String v3;
        try (var arquivos = java.nio.file.Files.list(pasta)) {
            v3 = Repo.ler(arquivos.filter(p -> p.getFileName().toString().startsWith("V3__")).findFirst().orElseThrow());
        }
        assertThat(v3).as("a V3 não concede nem revoga: o privilégio vem do ALTER DEFAULT PRIVILEGES do script")
                .doesNotContainIgnoringCase("grant ").doesNotContainIgnoringCase("revoke ");
    }
}
