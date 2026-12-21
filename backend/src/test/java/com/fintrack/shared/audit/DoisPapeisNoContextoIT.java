package com.fintrack.shared.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fintrack.testsupport.ChavesDeTeste;
import com.fintrack.testsupport.DoisPapeis;
import com.fintrack.testsupport.RelogioDeTeste;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.DynamicPropertyRegistry;

/**
 * Decisão D5 de ponta a ponta (M-0005): o CONTEXTO da aplicação sobe com {@code spring.datasource.*} no papel restrito
 * e {@code spring.flyway.*} no dono, num Postgres criado pelo script de {@code docker/postgres/}. Prova que o Flyway
 * migrou com o dono, que o Hibernate valida o esquema com o papel restrito, que a porta grava pelo papel restrito e que a
 * mesma conexão da aplicação é recusada em {@code UPDATE}/{@code DELETE} de {@code audit_log}. Não usa
 * {@code @IntegrationTest}: o {@code @ServiceConnection} dele sobrescreveria o datasource.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"management.server.port=0", ChavesDeTeste.PROPRIEDADE_AUDITORIA_IP_HMAC})
@ActiveProfiles("test")
@Import(RelogioDeTeste.class)
@Tag("lgpd")
@Tag("seguranca")
class DoisPapeisNoContextoIT {

    @DynamicPropertySource
    static void bancoComDoisPapeis(DynamicPropertyRegistry registro) {
        DoisPapeis.registrar(registro);
    }

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TrilhaDeAuditoria trilha;

    @Test
    void deve_conectar_a_aplicacao_com_o_papel_restrito_quando_o_contexto_sobe() {
        assertThat(jdbc.queryForObject("select current_user", String.class)).isEqualTo(DoisPapeis.PAPEL_DA_APLICACAO);
    }

    @Test
    void deve_ter_migrado_com_o_dono_e_nao_com_a_aplicacao_quando_o_flyway_roda_no_contexto() {
        List<String> autores = jdbc.queryForList("select distinct installed_by from flyway_schema_history", String.class);
        assertThat(autores).containsExactly(DoisPapeis.dono());
        assertThat(jdbc.queryForObject("select count(*) from flyway_schema_history where version = '2' and success",
                Integer.class)).isEqualTo(1);
    }

    @Test
    void deve_gravar_na_trilha_pelo_papel_restrito_quando_a_porta_registra() throws Exception {
        // dado
        UUID entidade = UUID.randomUUID();

        // quando
        trilha.registrar(new EventoDeAuditoria(UUID.randomUUID(), "TESTE_ACAO", "teste", entidade, "203.0.113.7",
                Map.of("origem", "contexto")));

        // então: lido pelo DONO (a aplicação também leria, mas aqui o ponto é que a linha existe)
        try (var c = DoisPapeis.comoDono().getConnection(); var s = c.createStatement();
                var rs = s.executeQuery("select count(*) from audit_log where entity_id = '" + entidade + "'")) {
            rs.next();
            assertThat(rs.getInt(1)).isEqualTo(1);
        }
    }

    @Test
    void deve_recusar_update_e_delete_pela_conexao_da_aplicacao_quando_o_codigo_tenta_alterar_a_trilha() {
        // dado
        UUID entidade = UUID.randomUUID();
        trilha.registrar(new EventoDeAuditoria(null, "TESTE_ACAO", "teste", entidade, null, Map.of()));

        // quando e então: permissão negada (SQLSTATE 42501) vinda do banco, não de verificação no código
        for (String sql : List.of("update audit_log set action = 'ADULTERADA' where entity_id = '" + entidade + "'",
                "delete from audit_log where entity_id = '" + entidade + "'")) {
            assertThatThrownBy(() -> jdbc.execute(sql)).as(sql).satisfies(e -> {
                Throwable raiz = e;
                while (raiz.getCause() != null) {
                    raiz = raiz.getCause();
                }
                assertThat(raiz).isInstanceOf(SQLException.class);
                assertThat(((SQLException) raiz).getSQLState()).isEqualTo("42501");
            });
        }
        assertThat(jdbc.queryForObject("select action from audit_log where entity_id = ?", String.class, entidade))
                .isEqualTo("TESTE_ACAO");
    }
}
