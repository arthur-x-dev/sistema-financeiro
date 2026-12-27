package com.fintrack.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.auth.application.port.out.PasswordResetTokenStore;
import com.fintrack.testsupport.IntegrationTest;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** M-0012, a invalidação dos links de redefinição pendentes, direto na porta. */
@IntegrationTest
@Tag("seguranca")
class LinksDeSenhaNaPortaIT {

    private static final Instant ANTES = Instant.parse("2026-03-01T00:00:00Z");
    private static final Instant QUANDO = Instant.parse("2026-03-04T05:06:07Z");

    @Autowired
    PasswordResetTokenStore links;

    @Autowired
    JdbcTemplate jdbc;

    private UUID usuario() {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into users (id, email, password_hash, display_name, roles, status, locale, timezone, "
                + "created_at, updated_at, version) values (?, ?, 'test-hash', 'Teste', array['USER'], 'ACTIVE', "
                + "'pt-BR', 'UTC', now(), now(), 0)", id, "test-" + id + "@exemplo.com");
        return id;
    }

    private UUID link(UUID usuario, Instant usadoEm) {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into password_reset_tokens (id, user_id, token_hash, expires_at, used_at) "
                + "values (?, ?, sha256(?::bytea), ?, ?)", id, usuario, "test-" + id,
                Timestamp.from(QUANDO.plusSeconds(600)), usadoEm == null ? null : Timestamp.from(usadoEm));
        return id;
    }

    private Instant usadoEm(UUID link) {
        Timestamp t = jdbc.queryForObject("select used_at from password_reset_tokens where id = ?", Timestamp.class,
                link);
        return t == null ? null : t.toInstant();
    }

    @Test
    void deve_marcar_so_o_link_pendente_daquele_usuario() {
        // prova: o filtro · mata: sem where user_id (derruba o link de todos); sem used_at is null (reescreve o
        // histórico); não marcar
        UUID ana = usuario();
        UUID bia = usuario();
        UUID gasto = link(ana, ANTES);
        UUID pendente = link(ana, null);
        UUID daBia = link(bia, null);

        assertThat(links.invalidar(ana, QUANDO)).isEqualTo(1);

        assertThat(usadoEm(pendente)).isEqualTo(QUANDO);
        assertThat(usadoEm(gasto)).isEqualTo(ANTES);
        assertThat(usadoEm(daBia)).isNull();
        assertThat(links.invalidar(ana, QUANDO)).isZero();
    }
}
