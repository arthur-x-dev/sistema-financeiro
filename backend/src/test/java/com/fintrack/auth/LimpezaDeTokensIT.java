package com.fintrack.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.auth.application.port.out.AccessTokensRevogados;
import com.fintrack.auth.application.port.out.PasswordResetTokenStore;
import com.fintrack.auth.application.port.out.RefreshTokenStore;
import com.fintrack.auth.infrastructure.LimpezaDeTokens;
import com.fintrack.testsupport.IntegrationTest;
import com.fintrack.testsupport.TestClock;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * M-0009, o que o expurgo apaga, direto nas portas de persistência (fronteiras e filtros do SQL), e o job: chamada
 * direta com o lock real do ShedLock. Os prazos ficam em 1990: o banco é compartilhado e nada dos outros testes cai no
 * filtro.
 */
@IntegrationTest
class LimpezaDeTokensIT {

    private static final Instant LIMITE = Instant.parse("1990-06-01T00:00:00Z");
    private static final Duration UM_MICRO = Duration.ofNanos(1_000);

    @Autowired
    AccessTokensRevogados revogados;

    @Autowired
    RefreshTokenStore refresh;

    @Autowired
    PasswordResetTokenStore redefinicoes;

    @Autowired
    LimpezaDeTokens job;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TransactionTemplate transacao;

    @Autowired
    TestClock relogio;

    /** O que um caso anterior deixou vencido não pode contar no seguinte. */
    @BeforeEach
    void esvaziarOsVencidos() {
        while (revogados.apagarVencidos(LIMITE, 1_000) > 0 || refresh.apagarFamiliasVencidas(LIMITE, 1_000) > 0
                || redefinicoes.apagarVencidos(LIMITE, 1_000) > 0) {
            // até não sobrar
        }
    }

    private UUID usuario() {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into users (id, email, password_hash, display_name, roles, status, locale, timezone, "
                + "created_at, updated_at, version) values (?, ?, 'test-hash', 'Teste', array['USER'], 'ACTIVE', "
                + "'pt-BR', 'America/Sao_Paulo', now(), now(), 0)", id, "test-" + id + "@exemplo.com");
        return id;
    }

    private UUID linhaDeRefresh(UUID dono, UUID familia, UUID pai, Instant expira) {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into refresh_tokens (id, user_id, family_id, token_hash, parent_id, created_at, expires_at) "
                + "values (?, ?, ?, sha256(?::bytea), ?, ?, ?)", id, dono, familia, id.toString(), pai,
                Timestamp.from(expira.minus(Duration.ofDays(14))), Timestamp.from(expira));
        return id;
    }

    private UUID tokenDeSenha(UUID dono, Instant expira, Instant usado) {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into password_reset_tokens (id, user_id, token_hash, expires_at, used_at) "
                + "values (?, ?, sha256(?::bytea), ?, ?)", id, dono, id.toString(), Timestamp.from(expira),
                usado == null ? null : Timestamp.from(usado));
        return id;
    }

    private boolean existe(String tabela, String coluna, UUID id) {
        return jdbc.queryForObject("select count(*) from " + tabela + " where " + coluna + " = ?", Integer.class, id) > 0;
    }

    @Test
    void deve_dizer_que_e_novo_so_na_primeira_gravacao_e_achar_so_o_que_gravou() {
        // prova: idempotência na porta · mata: insert sem on conflict; true na repetição; existe que responde sempre
        UUID jti = UUID.randomUUID();
        Instant expira = LIMITE.plus(Duration.ofDays(1));

        assertThat(revogados.gravar(jti, expira)).isTrue();
        assertThat(revogados.gravar(jti, expira)).isFalse();
        assertThat(revogados.existe(jti)).isTrue();
        assertThat(revogados.existe(UUID.randomUUID())).isFalse();
    }

    @Test
    void deve_apagar_o_jti_vencido_no_limite_e_manter_o_que_vence_um_microssegundo_depois() {
        // prova: expires_at <= limite · mata: < no lugar de <=; apagar tudo; filtro invertido
        UUID antes = UUID.randomUUID();
        UUID noLimite = UUID.randomUUID();
        UUID depois = UUID.randomUUID();
        revogados.gravar(antes, LIMITE.minusSeconds(1));
        revogados.gravar(noLimite, LIMITE);
        revogados.gravar(depois, LIMITE.plus(UM_MICRO));

        assertThat(revogados.apagarVencidos(LIMITE, 1_000)).isEqualTo(2);

        assertThat(revogados.existe(antes)).isFalse();
        assertThat(revogados.existe(noLimite)).isFalse();
        assertThat(revogados.existe(depois)).isTrue();
    }

    @Test
    void deve_respeitar_o_tamanho_do_lote_quando_ha_mais_vencidos_que_ele() {
        // prova: o lote limita o DELETE · mata: ignorar o máximo (uma transação longa sobre a tabela inteira)
        for (int i = 0; i < 3; i++) {
            revogados.gravar(UUID.randomUUID(), LIMITE.minusSeconds(10));
        }

        assertThat(revogados.apagarVencidos(LIMITE, 2)).isEqualTo(2);
        assertThat(revogados.apagarVencidos(LIMITE, 2)).isEqualTo(1);
        assertThat(revogados.apagarVencidos(LIMITE, 2)).isZero();
    }

    @Test
    void deve_apagar_a_familia_so_quando_todas_as_linhas_venceram() {
        // prova: a linha usada fica enquanto a família vive (é ela que acusa o reuso); a família morta sai inteira,
        // apesar da FK parent_id RESTRICT · mata: apagar linha a linha pela validade; < no limite; erro de FK
        UUID dono = usuario();
        UUID viva = UUID.randomUUID();
        UUID usada = linhaDeRefresh(dono, viva, null, LIMITE.minus(Duration.ofDays(3)));
        UUID sucessor = linhaDeRefresh(dono, viva, usada, LIMITE.plus(UM_MICRO));
        UUID morta = UUID.randomUUID();
        UUID raiz = linhaDeRefresh(dono, morta, null, LIMITE.minus(Duration.ofDays(3)));
        linhaDeRefresh(dono, morta, raiz, LIMITE);

        assertThat(refresh.apagarFamiliasVencidas(LIMITE, 1_000)).isEqualTo(2);

        assertThat(existe("refresh_tokens", "family_id", morta)).isFalse();
        assertThat(existe("refresh_tokens", "id", usada)).isTrue();
        assertThat(existe("refresh_tokens", "id", sucessor)).isTrue();
    }

    @Test
    void deve_contar_familias_no_lote_e_devolver_linhas_quando_ha_mais_familias_que_o_maximo() {
        // prova: o lote não corta uma família ao meio · mata: limitar por linha
        UUID dono = usuario();
        for (int i = 0; i < 2; i++) {
            UUID familia = UUID.randomUUID();
            UUID raiz = linhaDeRefresh(dono, familia, null, LIMITE.minus(Duration.ofDays(2)));
            linhaDeRefresh(dono, familia, raiz, LIMITE.minus(Duration.ofDays(1)));
        }

        assertThat(refresh.apagarFamiliasVencidas(LIMITE, 1)).isEqualTo(2);
        assertThat(refresh.apagarFamiliasVencidas(LIMITE, 1)).isEqualTo(2);
        assertThat(refresh.apagarFamiliasVencidas(LIMITE, 1)).isZero();
    }

    @Test
    void deve_encerrar_a_familia_por_logout_sem_reescrever_o_que_ja_caiu_nem_tocar_em_outra() {
        // prova: o UPDATE filtra pela família e por revoked_at nulo · mata: sem um dos filtros; motivo errado
        UUID dono = usuario();
        UUID familia = UUID.randomUUID();
        UUID raiz = linhaDeRefresh(dono, familia, null, LIMITE.plus(Duration.ofDays(1)));
        jdbc.update("update refresh_tokens set revoked_at = ?, revoked_reason = 'ROTATED' where id = ?",
                Timestamp.from(LIMITE.minusSeconds(60)), raiz);
        UUID sucessor = linhaDeRefresh(dono, familia, raiz, LIMITE.plus(Duration.ofDays(1)));
        UUID outra = linhaDeRefresh(dono, UUID.randomUUID(), null, LIMITE.plus(Duration.ofDays(1)));

        int mudou = transacao.execute(status -> refresh.encerrarFamilia(familia, LIMITE));

        assertThat(mudou).isEqualTo(1);
        assertThat(jdbc.queryForObject("select revoked_reason from refresh_tokens where id = ?", String.class, sucessor))
                .isEqualTo("LOGOUT");
        assertThat(jdbc.queryForObject("select revoked_reason from refresh_tokens where id = ?", String.class, raiz))
                .isEqualTo("ROTATED");
        assertThat(jdbc.queryForObject("select count(*) from refresh_tokens where id = ? and revoked_at is null",
                Integer.class, outra)).isEqualTo(1);
    }

    @Test
    void deve_apagar_o_token_de_senha_vencido_usado_ou_nao_e_manter_o_que_ainda_vale() {
        // prova: o filtro é a validade · mata: apagar só os usados; apagar o usado que ainda não venceu; < no limite
        UUID usadoVencido = tokenDeSenha(usuario(), LIMITE.minusSeconds(1), LIMITE.minusSeconds(100));
        UUID noLimite = tokenDeSenha(usuario(), LIMITE, null);
        UUID vivo = tokenDeSenha(usuario(), LIMITE.plus(UM_MICRO), null);
        UUID usadoNoPrazo = tokenDeSenha(usuario(), LIMITE.plus(Duration.ofDays(1)), LIMITE);

        assertThat(redefinicoes.apagarVencidos(LIMITE, 1)).isEqualTo(1);
        assertThat(redefinicoes.apagarVencidos(LIMITE, 1_000)).isEqualTo(1);

        assertThat(existe("password_reset_tokens", "id", usadoVencido)).isFalse();
        assertThat(existe("password_reset_tokens", "id", noLimite)).isFalse();
        assertThat(existe("password_reset_tokens", "id", vivo)).isTrue();
        assertThat(existe("password_reset_tokens", "id", usadoNoPrazo)).isTrue();
    }

    @Test
    void deve_rodar_o_job_sob_o_lock_do_shedlock_e_pelo_relogio_da_aplicacao() {
        // prova: R11 de verdade: com o lock preso o job não roda; solto, apaga o que venceu pelo Clock (o TestClock
        // está em 2026) e guarda o que vale · mata: sem @SchedulerLock ou sem @EnableSchedulerLock; LockProvider em
        // memória; limite pelo relógio do sistema ou sem folga; sem lockAtLeastFor;
        // lock gravado deslocado pelo fuso da sessão (usingDbTime sobre coluna timestamptz)
        UUID vencido = UUID.randomUUID();
        UUID naFolga = UUID.randomUUID();
        Instant agora = relogio.instant();
        revogados.gravar(vencido, agora.minus(Duration.ofMinutes(2)));
        revogados.gravar(naFolga, agora.minus(Duration.ofSeconds(30)));
        jdbc.update("insert into shedlock (name, lock_until, locked_at, locked_by) values ('limpeza-de-tokens', "
                + "now() + interval '1 day', now(), 'test-outra-instancia') on conflict (name) do update set "
                + "lock_until = excluded.lock_until, locked_by = excluded.locked_by");

        job.limpar();
        assertThat(revogados.existe(vencido)).as("lock preso por outra instância").isTrue();

        jdbc.update("update shedlock set lock_until = '1990-01-01Z' where name = 'limpeza-de-tokens'");
        job.limpar();

        assertThat(revogados.existe(vencido)).isFalse();
        assertThat(revogados.existe(naFolga)).as("um minuto de folga entre instâncias").isTrue();
        assertThat(jdbc.queryForObject("select count(*) from shedlock where name = 'limpeza-de-tokens' "
                + "and locked_by <> 'test-outra-instancia'", Integer.class)).isEqualTo(1);
        // lockAtLeastFor de 1 min, visto pelo relógio do banco, em qualquer fuso da JVM (a suíte roda em +05:45)
        assertThat(jdbc.queryForObject("select extract(epoch from lock_until - now()) from shedlock "
                + "where name = 'limpeza-de-tokens'", Double.class)).isBetween(30.0, 61.0);
    }
}
