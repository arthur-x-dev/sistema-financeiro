package com.fintrack.users.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fintrack.testsupport.DoisPapeis;
import com.fintrack.users.application.port.in.DataExport;
import com.fintrack.users.application.port.in.DataExportStatus;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

/** M-0037 (reforço da M-0014): só o pedido pendente é concluído ou marcado como falho. Sem contexto Spring. */
@Tag("lgpd")
class ConclusaoDeExportacaoIT {

    private static final Instant QUANDO = Instant.parse("2026-03-04T05:06:07Z");
    private static final Instant PRAZO = QUANDO.plusSeconds(3600);

    @BeforeAll
    static void migrar() {
        DoisPapeis.migrar();
    }

    private final JdbcTemplate jdbc = new JdbcTemplate(DoisPapeis.comoAplicacao());
    private final DataExportStoreJdbc exportacoes = new DataExportStoreJdbc(jdbc);

    private UUID usuario() {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into users (id, email, password_hash, display_name, roles, status, locale, timezone, "
                + "created_at, updated_at, version) values (?, ?, 'test-hash', 'Teste', array['USER'], 'ACTIVE', "
                + "'pt-BR', 'America/Sao_Paulo', now(), now(), 0)", id, "test-" + id + "@exemplo.com");
        return id;
    }

    private UUID pendente(UUID usuario) {
        UUID id = UUID.randomUUID();
        assertThat(exportacoes.inserirPendente(usuario,
                new DataExport(id, DataExportStatus.PENDING, QUANDO, null, null, null))).isTrue();
        return id;
    }

    private String linha(UUID id) {
        return jdbc.queryForObject("select status || ' ' || coalesce(content::text, '-') from data_exports "
                + "where id = ?", String.class, id);
    }

    @Test
    void deve_recusar_a_conclusao_quando_o_pedido_ja_nao_esta_pendente() {
        // prova: a segunda instância falha, e a transação dela não apaga os anteriores · mata: sem o `throw` do
        // `concluir`; `update` sem o filtro de `PENDING` (sobrescreve o pronto)
        UUID dono = usuario();
        UUID id = pendente(dono);
        exportacoes.concluir(id, "{\"n\": 1}", QUANDO, PRAZO);

        assertThatThrownBy(() -> exportacoes.concluir(id, "{\"n\": 2}", QUANDO, PRAZO))
                .isInstanceOf(IllegalStateException.class);

        assertThat(linha(id)).isEqualTo("READY {\"n\": 1}");
    }

    @Test
    void deve_recusar_a_conclusao_quando_o_pedido_nao_existe_mais() {
        // prova: apagado entre a coleta e a gravação também falha · mata: `> 1` ou sem conferir a contagem
        assertThatThrownBy(() -> exportacoes.concluir(UUID.randomUUID(), "{}", QUANDO, PRAZO))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void deve_deixar_o_pronto_como_esta_quando_a_marcacao_de_falha_chega_depois() {
        // prova: a falha tardia de outra instância não derruba o que ficou pronto · mata: `falhar` sem o filtro de
        // `PENDING` (o `check` de conteúdo estoura, ou o pronto vira `FAILED`)
        UUID dono = usuario();
        UUID id = pendente(dono);
        exportacoes.concluir(id, "{\"n\": 1}", QUANDO, PRAZO);

        exportacoes.falhar(id, QUANDO, PRAZO);

        assertThat(linha(id)).isEqualTo("READY {\"n\": 1}");
    }
}
