package com.fintrack.users.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.IntegrationTest;
import com.fintrack.users.application.port.in.Consent;
import com.fintrack.users.application.port.in.ConsentPurpose;
import com.fintrack.users.application.port.out.ConsentStore;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** M-0013, o SQL de {@code consents} direto na porta: os filtros, o encerramento, o «mais recente» e a trava. */
@IntegrationTest
@Tag("seguranca")
@Tag("lgpd")
class ConsentimentoNaPortaIT {

    private static final Instant T1 = Instant.parse("2026-03-04T05:06:07.000001Z");
    private static final Instant T2 = Instant.parse("2026-03-05T05:06:07Z");
    private static final Instant T3 = Instant.parse("2026-03-06T05:06:07Z");
    private static final Instant T4 = Instant.parse("2026-03-07T05:06:07Z");

    @Autowired
    ConsentStore consentimentos;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    PlatformTransactionManager transacoes;

    private UUID usuario() {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into users (id, email, password_hash, display_name, roles, status, locale, timezone, "
                + "created_at, updated_at, version) values (?, ?, 'test-hash', 'Teste Ana', array['USER'], 'ACTIVE', "
                + "'pt-BR', 'America/Sao_Paulo', now(), now(), 0)", id, "test-" + id + "@exemplo.com");
        return id;
    }

    private Consent gravado(UUID dono, ConsentPurpose finalidade, Instant concedido, Instant revogado) {
        Consent c = new Consent(UUID.randomUUID(), finalidade, "test-v1", concedido, null);
        consentimentos.inserir(dono, c);
        if (revogado != null) {
            consentimentos.encerrar(c.id(), revogado);
        }
        return new Consent(c.id(), finalidade, "test-v1", concedido, revogado);
    }

    private Map<String, Object> linha(UUID id) {
        return jdbc.queryForMap("select * from consents where id = ?", id);
    }

    @Test
    void deve_gravar_todas_as_colunas_com_o_dono_como_autor() {
        // prova: nada depende de DEFAULT nem de now() · mata: created_by nulo (seria «sistema»); relógio do banco
        UUID ana = usuario();
        Consent c = new Consent(UUID.randomUUID(), ConsentPurpose.BANK_SHARING, "test-v1", T1, null);

        consentimentos.inserir(ana, c);

        Map<String, Object> l = linha(c.id());
        assertThat(l).containsEntry("user_id", ana).containsEntry("purpose", "BANK_SHARING")
                .containsEntry("policy_version", "test-v1").containsEntry("created_by", ana)
                .containsEntry("version", 0L);
        assertThat(l.get("revoked_at")).isNull();
        for (String coluna : new String[] {"granted_at", "created_at", "updated_at"}) {
            assertThat(((Timestamp) l.get(coluna)).toInstant()).as(coluna).isEqualTo(T1);
        }
    }

    @Test
    void deve_achar_so_o_vigente_do_dono_e_da_finalidade() {
        // prova: os três filtros · mata: sem user_id, sem purpose ou sem revoked_at is null
        UUID ana = usuario();
        UUID bia = usuario();
        gravado(ana, ConsentPurpose.BANK_SHARING, T1, T2);
        gravado(bia, ConsentPurpose.BANK_SHARING, T1, null);
        gravado(ana, ConsentPurpose.TERMS, T1, null);

        assertThat(consentimentos.buscarVigente(ana, ConsentPurpose.BANK_SHARING)).isEmpty();
        Consent vigente = gravado(ana, ConsentPurpose.BANK_SHARING, T3, null);
        assertThat(consentimentos.buscarVigente(ana, ConsentPurpose.BANK_SHARING)).contains(vigente);
    }

    @Test
    void deve_encerrar_uma_vez_so_sem_reescrever_a_data_nem_tocar_nas_outras_linhas() {
        // prova: o histórico não se reescreve · mata: sem «revoked_at is null»; sem where id; sem version+1
        UUID ana = usuario();
        Consent alvo = gravado(ana, ConsentPurpose.BANK_SHARING, T1, null);
        Consent outro = gravado(ana, ConsentPurpose.TERMS, T1, null);
        Map<String, Object> intacta = linha(outro.id());

        consentimentos.encerrar(alvo.id(), T2);
        Map<String, Object> depois = linha(alvo.id());
        consentimentos.encerrar(alvo.id(), T3);

        assertThat(((Timestamp) depois.get("revoked_at")).toInstant()).isEqualTo(T2);
        assertThat(((Timestamp) depois.get("updated_at")).toInstant()).isEqualTo(T2);
        assertThat(((Timestamp) depois.get("granted_at")).toInstant()).isEqualTo(T1);
        assertThat(depois).containsEntry("version", 1L);
        assertThat(linha(alvo.id())).isEqualTo(depois);
        assertThat(linha(outro.id())).isEqualTo(intacta);
    }

    @Test
    void deve_dar_uma_linha_por_finalidade_preferindo_a_vigente_e_depois_a_revogada_por_ultimo() {
        // prova: o GET é limitado por natureza · mata: histórico inteiro; ordenar só por granted_at; linha de outro
        UUID ana = usuario();
        UUID bia = usuario();
        gravado(ana, ConsentPurpose.BANK_SHARING, T3, T4);
        Consent vigente = gravado(ana, ConsentPurpose.BANK_SHARING, T1, null);
        Consent revogadaPorUltimo = gravado(ana, ConsentPurpose.TERMS, T1, T4);
        gravado(ana, ConsentPurpose.TERMS, T2, T3);
        gravado(bia, ConsentPurpose.DATA_PROCESSING, T1, null);

        assertThat(consentimentos.ultimos(ana)).containsExactlyInAnyOrder(vigente, revogadaPorUltimo);
        assertThat(consentimentos.ultimos(usuario())).isEmpty();
    }

    @Test
    void deve_soltar_a_trava_no_fim_da_transacao() {
        // prova: trava de transação, não de sessão · mata: pg_advisory_lock, que fica presa na conexão do pool
        UUID ana = usuario();
        Integer[] pid = new Integer[1];
        String minhas = "select count(*) from pg_locks where locktype = 'advisory' and pid = ?";

        new TransactionTemplate(transacoes).executeWithoutResult(s -> {
            pid[0] = jdbc.queryForObject("select pg_backend_pid()", Integer.class);
            consentimentos.travar(ana, ConsentPurpose.BANK_SHARING);
            assertThat(jdbc.queryForObject(minhas, Integer.class, pid[0])).isEqualTo(1);
        });

        assertThat(jdbc.queryForObject(minhas, Integer.class, pid[0])).isZero();
    }
}
