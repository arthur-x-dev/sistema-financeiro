package com.fintrack.auth.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.auth.application.port.out.NovoTokenDeReset;
import com.fintrack.testsupport.DoisPapeis;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** M-0037 (reforço da M-0011): a fronteira exata da validade do token, no banco. Sem contexto Spring. */
@Tag("seguranca")
class ValidadeDoTokenDeRedefinicaoIT {

    private static final Instant EXPIRA = Instant.parse("2026-03-04T05:06:07.123456Z");

    @BeforeAll
    static void migrar() {
        DoisPapeis.migrar();
    }

    @Test
    void deve_recusar_no_instante_do_prazo_e_aceitar_um_microssegundo_antes() {
        // prova: o instante do prazo já é vencido · mata: `expires_at >= ?` no lugar de `>`
        DataSource banco = DoisPapeis.comoAplicacao();
        JdbcTemplate jdbc = new JdbcTemplate(banco);
        UUID usuario = UUID.randomUUID();
        jdbc.update("insert into users (id, email, password_hash, display_name, roles, status, locale, timezone, "
                + "created_at, updated_at, version) values (?, ?, 'test-hash', 'Teste', array['USER'], 'ACTIVE', "
                + "'pt-BR', 'America/Sao_Paulo', now(), now(), 0)", usuario, "test-" + usuario + "@exemplo.com");
        byte[] hash = ("test-hash-" + usuario).getBytes(StandardCharsets.US_ASCII);
        PasswordResetTokenStoreJdbc tokens = new PasswordResetTokenStoreJdbc(jdbc);
        new TransactionTemplate(new DataSourceTransactionManager(banco)).executeWithoutResult(status ->
                tokens.substituir(new NovoTokenDeReset(UUID.randomUUID(), usuario, hash,
                        EXPIRA.minus(30, ChronoUnit.MINUTES), EXPIRA)));

        assertThat(tokens.consumir(hash, EXPIRA)).isEmpty();
        assertThat(tokens.consumir(hash, EXPIRA.minus(1, ChronoUnit.MICROS))).contains(usuario);
    }
}
