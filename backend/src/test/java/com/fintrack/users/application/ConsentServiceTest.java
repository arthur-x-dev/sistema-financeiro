package com.fintrack.users.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fintrack.shared.audit.EventoDeAuditoria;
import com.fintrack.shared.audit.TrilhaDeAuditoria;
import com.fintrack.shared.problem.ConflitoException;
import com.fintrack.shared.problem.RecursoNaoEncontradoException;
import com.fintrack.users.application.port.in.Consent;
import com.fintrack.users.application.port.in.ConsentOverview;
import com.fintrack.users.application.port.in.ConsentPurpose;
import com.fintrack.users.application.port.in.ConsentState;
import com.fintrack.users.application.port.in.ConsentStatus;
import com.fintrack.users.application.port.in.GrantConsentCommand;
import com.fintrack.users.application.port.in.GrantResult;
import com.fintrack.users.application.port.in.RevokeConsentCommand;
import com.fintrack.users.application.port.out.ConsentStore;
import com.fintrack.users.domain.event.ConsentRevoked;
import java.lang.reflect.RecordComponent;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

/** M-0013, os consentimentos no caso de uso: o que se grava, o que se audita, o que se publica e o que é recusado. */
@Tag("seguranca")
@Tag("lgpd")
class ConsentServiceTest {

    private static final UUID ANA = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b");
    private static final UUID BIA = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5c");
    private static final String IP = "203.0.113.7";
    private static final String ATUAL = "test-politica-v7";
    private static final String ANTIGA = "test-politica-v1";
    /** Com nanossegundos: o banco guarda microssegundos, e a resposta tem de ser a mesma coisa que ficou gravada. */
    private static final Instant AGORA = Instant.parse("2026-03-04T05:06:07.123456789Z");
    private static final Instant GRAVADO = Instant.parse("2026-03-04T05:06:07.123456Z");
    private static final Instant ONTEM = Instant.parse("2026-03-03T00:00:00Z");

    private record Linha(UUID dono, Consent consentimento) {
    }

    private final Map<UUID, Linha> linhas = new LinkedHashMap<>();
    private final List<String> diario = new ArrayList<>();
    private final List<EventoDeAuditoria> auditados = new ArrayList<>();
    private final List<Object> publicados = new ArrayList<>();
    private final List<Boolean> publicadoNaTransacao = new ArrayList<>();
    private boolean emTransacao;
    private boolean trilhaFora;

    private String anotado(String o) {
        return emTransacao ? o : o + " fora da transacao";
    }

    private final ConsentStore armazenamento = new ConsentStore() {
        @Override
        public void travar(UUID usuario, ConsentPurpose finalidade) {
            diario.add(anotado("travar " + usuario + " " + finalidade));
        }

        @Override
        public Optional<Consent> buscarVigente(UUID usuario, ConsentPurpose finalidade) {
            diario.add(anotado("buscar"));
            return linhas.values().stream().filter(l -> l.dono().equals(usuario)).map(Linha::consentimento)
                    .filter(c -> c.purpose() == finalidade && c.revokedAt() == null).findFirst();
        }

        @Override
        public void inserir(UUID usuario, Consent c) {
            diario.add(anotado("inserir"));
            linhas.put(c.id(), new Linha(usuario, c));
        }

        @Override
        public void encerrar(UUID id, Instant quando) {
            diario.add(anotado("encerrar"));
            Linha l = linhas.get(id);
            Consent c = l.consentimento();
            linhas.put(id, new Linha(l.dono(),
                    new Consent(c.id(), c.purpose(), c.policyVersion(), c.grantedAt(), quando)));
        }

        @Override
        public List<Consent> ultimos(UUID usuario) {
            return linhas.values().stream().filter(l -> l.dono().equals(usuario)).map(Linha::consentimento).toList();
        }
    };

    private final TransactionOperations transacao = new TransactionOperations() {
        @Override
        public <T> T execute(TransactionCallback<T> acao) {
            emTransacao = true;
            try {
                return acao.doInTransaction(new SimpleTransactionStatus());
            } finally {
                emTransacao = false;
            }
        }
    };

    private final TrilhaDeAuditoria trilha = evento -> {
        if (trilhaFora) {
            throw new IllegalStateException("trilha fora");
        }
        diario.add(anotado("auditar"));
        auditados.add(evento);
    };

    private final ConsentService servico = new ConsentService(armazenamento, trilha,
            Clock.fixed(AGORA, ZoneOffset.UTC), transacao, evento -> {
                publicados.add(evento);
                publicadoNaTransacao.add(emTransacao);
            }, ATUAL);

    /**
     * O mesmo caso de uso com um relógio que anda um segundo a cada leitura e anota a leitura no diário. Com o
     * {@code Clock.fixed} duas leituras são iguais, e a ordem delas em relação à trava não aparece.
     */
    private ConsentService comRelogioQueAnda() {
        Clock queAnda = new Clock() {
            private Instant proximo = AGORA;

            @Override
            public Instant instant() {
                diario.add(anotado("relogio"));
                Instant lido = proximo;
                proximo = lido.plusSeconds(1);
                return lido;
            }

            @Override
            public ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(ZoneId zona) {
                return this;
            }
        };
        return new ConsentService(armazenamento, trilha, queAnda, transacao, publicados::add, ATUAL);
    }

    private Consent semeado(UUID dono, ConsentPurpose finalidade, String versao, Instant revogadoEm) {
        Consent c = new Consent(UUID.randomUUID(), finalidade, versao, ONTEM, revogadoEm);
        linhas.put(c.id(), new Linha(dono, c));
        return c;
    }

    private GrantResult conceder(ConsentPurpose finalidade, String versao) {
        return servico.grant(new GrantConsentCommand(ANA, finalidade, versao, IP));
    }

    private void revogar(ConsentPurpose finalidade) {
        servico.revoke(new RevokeConsentCommand(ANA, finalidade, IP));
    }

    private List<Consent> deAna() {
        return armazenamento.ultimos(ANA);
    }

    // ---- listar -------------------------------------------------------------------------------------------------

    @Test
    void deve_listar_as_tres_finalidades_em_ordem_com_a_situacao_de_cada_uma_e_a_versao_vigente() {
        // prova: lista fixa, limitada por natureza · mata: só o que tem linha; ordem do banco; versão da linha no lugar
        // da vigente; consentimento de outro usuário
        semeado(ANA, ConsentPurpose.DATA_PROCESSING, ANTIGA, AGORA);
        semeado(ANA, ConsentPurpose.TERMS, ANTIGA, null);
        semeado(BIA, ConsentPurpose.BANK_SHARING, ATUAL, null);

        ConsentOverview visto = servico.list(ANA);

        assertThat(visto.currentPolicyVersion()).isEqualTo(ATUAL);
        assertThat(visto.consents()).containsExactly(
                new ConsentState(ConsentPurpose.TERMS, ConsentStatus.GRANTED, ANTIGA, ONTEM, null),
                new ConsentState(ConsentPurpose.DATA_PROCESSING, ConsentStatus.REVOKED, ANTIGA, ONTEM, AGORA),
                new ConsentState(ConsentPurpose.BANK_SHARING, ConsentStatus.NOT_GRANTED, null, null, null));
    }

    // ---- conceder -----------------------------------------------------------------------------------------------

    @Test
    void deve_gravar_travando_antes_de_ler_e_auditar_na_mesma_transacao_quando_concede() {
        // prova: uma linha nova, da versão vigente, no instante do Clock em microssegundos · mata: sem trava ou trava
        // depois da leitura; gravar fora da transação; instante do sistema; nanossegundos na resposta; publicar evento
        GrantResult r = conceder(ConsentPurpose.BANK_SHARING, ATUAL);

        assertThat(r.created()).isTrue();
        assertThat(r.consent()).isEqualTo(new ConsentState(ConsentPurpose.BANK_SHARING, ConsentStatus.GRANTED, ATUAL,
                GRAVADO, null));
        assertThat(diario).containsExactly("travar " + ANA + " BANK_SHARING", "buscar", "inserir", "auditar");
        Consent gravado = deAna().get(0);
        assertThat(gravado.id().version()).as("UUID v7").isEqualTo(7);
        assertThat(gravado).isEqualTo(
                new Consent(gravado.id(), ConsentPurpose.BANK_SHARING, ATUAL, GRAVADO, null));
        EventoDeAuditoria e = auditados.get(0);
        assertThat(e.acao()).isEqualTo("CONSENT_GRANTED");
        assertThat(e.tipoDaEntidade()).isEqualTo("consent");
        assertThat(e.idDaEntidade()).isEqualTo(gravado.id());
        assertThat(e.ator()).isEqualTo(ANA);
        assertThat(e.ip()).isEqualTo(IP);
        assertThat(e.detalhes()).isEqualTo(Map.of("purpose", "BANK_SHARING", "policyVersion", ATUAL));
        assertThat(publicados).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(ConsentPurpose.class)
    void deve_devolver_o_vigente_sem_gravar_nem_auditar_quando_a_versao_ja_foi_aceita(ConsentPurpose finalidade) {
        // prova: idempotência · mata: linha nova a cada POST; revogar e recriar; auditar o que não mudou
        Consent antes = semeado(ANA, finalidade, ATUAL, null);

        GrantResult r = conceder(finalidade, ATUAL);

        assertThat(r.created()).isFalse();
        assertThat(r.consent()).isEqualTo(new ConsentState(finalidade, ConsentStatus.GRANTED, ATUAL, ONTEM, null));
        assertThat(deAna()).containsExactly(antes);
        assertThat(auditados).isEmpty();
        assertThat(publicados).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(ConsentPurpose.class)
    void deve_encerrar_o_de_versao_antiga_e_abrir_o_novo_sem_publicar_revogacao(ConsentPurpose finalidade) {
        // prova: política nova vale por cima, inclusive em TERMS e DATA_PROCESSING; o antigo guarda versão e data · mata:
        // dois vigentes; reescrever a versão da linha antiga; tratar substituição como revogação (evento)
        Consent antigo = semeado(ANA, finalidade, ANTIGA, null);

        GrantResult r = conceder(finalidade, ATUAL);

        assertThat(r.created()).isTrue();
        assertThat(linhas.get(antigo.id()).consentimento())
                .isEqualTo(new Consent(antigo.id(), finalidade, ANTIGA, ONTEM, GRAVADO));
        assertThat(deAna()).filteredOn(c -> c.revokedAt() == null).singleElement()
                .satisfies(c -> assertThat(c.policyVersion()).isEqualTo(ATUAL));
        assertThat(diario).containsExactly("travar " + ANA + " " + finalidade, "buscar", "encerrar", "inserir",
                "auditar");
        assertThat(auditados).singleElement().satisfies(e -> {
            assertThat(e.acao()).isEqualTo("CONSENT_GRANTED");
            assertThat(e.detalhes()).isEqualTo(Map.of("purpose", finalidade.name(), "policyVersion", ATUAL,
                    "previousPolicyVersion", ANTIGA));
        });
        assertThat(publicados).isEmpty();
    }

    @Test
    void deve_abrir_uma_linha_nova_sem_tocar_na_revogada_quando_concede_de_novo() {
        // prova: o histórico nunca se reescreve · mata: limpar revoked_at da linha antiga
        Consent revogado = semeado(ANA, ConsentPurpose.BANK_SHARING, ATUAL, ONTEM);

        assertThat(conceder(ConsentPurpose.BANK_SHARING, ATUAL).created()).isTrue();

        assertThat(linhas).hasSize(2);
        assertThat(linhas.get(revogado.id()).consentimento()).isEqualTo(revogado);
        assertThat(diario).doesNotContain("encerrar");
    }

    @Test
    void deve_ler_o_relogio_depois_da_trava_e_usar_um_so_instante_quando_troca_de_versao() {
        // prova: quem esperou a trava não encerra um consentimento antes da hora em que ele nasceu · mata: instante lido
        // antes da trava; um instante para o fim do antigo e outro para o começo do novo
        Consent antigo = semeado(ANA, ConsentPurpose.BANK_SHARING, ANTIGA, null);

        GrantResult r = comRelogioQueAnda()
                .grant(new GrantConsentCommand(ANA, ConsentPurpose.BANK_SHARING, ATUAL, IP));

        assertThat(diario).contains("relogio").first().isEqualTo("travar " + ANA + " BANK_SHARING");
        assertThat(linhas.get(antigo.id()).consentimento().revokedAt()).isEqualTo(r.consent().grantedAt());
    }

    @ParameterizedTest
    @ValueSource(strings = {ANTIGA, "TEST-POLITICA-V7", "test-politica-v7 ", "test-politica-v8"})
    void deve_recusar_com_conflito_a_versao_que_nao_e_a_vigente_sem_tocar_no_armazenamento(String versao) {
        // prova: ninguém consente com um texto que não é o atual · mata: aceitar qualquer versão; gravar a do servidor no
        // lugar da que o cliente mostrou; comparar sem caixa ou com strip
        assertThatThrownBy(() -> conceder(ConsentPurpose.BANK_SHARING, versao)).isInstanceOf(ConflitoException.class);

        assertThat(diario).isEmpty();
        assertThat(auditados).isEmpty();
    }

    // ---- revogar ------------------------------------------------------------------------------------------------

    @Test
    void deve_encerrar_auditar_na_transacao_e_publicar_depois_do_commit_quando_revoga() {
        // prova: revoked_at, trilha e evento · mata: apagar a linha; publicar dentro da transação; instante diferente no
        // evento; sem trava
        Consent vigente = semeado(ANA, ConsentPurpose.BANK_SHARING, ANTIGA, null);

        revogar(ConsentPurpose.BANK_SHARING);

        assertThat(linhas.get(vigente.id()).consentimento()).isEqualTo(
                new Consent(vigente.id(), ConsentPurpose.BANK_SHARING, ANTIGA, ONTEM, GRAVADO));
        assertThat(diario).containsExactly("travar " + ANA + " BANK_SHARING", "buscar", "encerrar", "auditar");
        assertThat(auditados).singleElement().satisfies(e -> {
            assertThat(e.acao()).isEqualTo("CONSENT_REVOKED");
            assertThat(e.tipoDaEntidade()).isEqualTo("consent");
            assertThat(e.idDaEntidade()).isEqualTo(vigente.id());
            assertThat(e.ator()).isEqualTo(ANA);
            assertThat(e.ip()).isEqualTo(IP);
            assertThat(e.detalhes()).isEqualTo(Map.of("purpose", "BANK_SHARING", "policyVersion", ANTIGA));
        });
        assertThat(publicados).containsExactly(new ConsentRevoked(ANA, "BANK_SHARING", GRAVADO));
        assertThat(publicadoNaTransacao).containsExactly(false);
    }

    @Test
    void deve_ler_o_relogio_depois_da_trava_e_publicar_o_mesmo_instante_gravado_quando_revoga() {
        // prova: o evento conta a hora que ficou em revoked_at, lida já com a trava · mata: instante lido antes da trava;
        // segunda leitura do relógio no evento
        Consent vigente = semeado(ANA, ConsentPurpose.BANK_SHARING, ATUAL, null);

        comRelogioQueAnda().revoke(new RevokeConsentCommand(ANA, ConsentPurpose.BANK_SHARING, IP));

        assertThat(diario).contains("relogio").first().isEqualTo("travar " + ANA + " BANK_SHARING");
        assertThat(publicados).containsExactly(new ConsentRevoked(ANA, "BANK_SHARING",
                linhas.get(vigente.id()).consentimento().revokedAt()));
    }

    @Test
    void deve_dar_404_sem_auditar_nem_publicar_quando_nao_ha_vigente_do_proprio_usuario() {
        // prova: só se revogou, só o próprio · mata: 204 sem efeito com evento; revogar o de outro; re-datar o revogado
        Consent revogado = semeado(ANA, ConsentPurpose.BANK_SHARING, ATUAL, ONTEM);
        Consent deBia = semeado(BIA, ConsentPurpose.BANK_SHARING, ATUAL, null);

        assertThatThrownBy(() -> revogar(ConsentPurpose.BANK_SHARING))
                .isInstanceOf(RecursoNaoEncontradoException.class);

        assertThat(linhas.get(revogado.id()).consentimento()).isEqualTo(revogado);
        assertThat(linhas.get(deBia.id()).consentimento()).isEqualTo(deBia);
        assertThat(auditados).isEmpty();
        assertThat(publicados).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(value = ConsentPurpose.class, names = {"TERMS", "DATA_PROCESSING"})
    void deve_recusar_com_conflito_a_revogacao_do_que_e_condicao_da_conta(ConsentPurpose finalidade) {
        // prova: a conta não fica sem TERMS nem DATA_PROCESSING; o caminho é excluir a conta (M-0015) · mata: revogar
        Consent vigente = semeado(ANA, finalidade, ATUAL, null);

        assertThatThrownBy(() -> revogar(finalidade)).isInstanceOf(ConflitoException.class);

        assertThat(deAna()).containsExactly(vigente);
        assertThat(auditados).isEmpty();
        assertThat(publicados).isEmpty();
    }

    @Test
    void deve_nao_publicar_quando_a_transacao_falha() {
        // prova: evento só do que foi gravado · mata: publicar antes de auditar, dentro ou antes da transação
        semeado(ANA, ConsentPurpose.BANK_SHARING, ATUAL, null);
        trilhaFora = true;

        assertThatThrownBy(() -> revogar(ConsentPurpose.BANK_SHARING)).isInstanceOf(IllegalStateException.class);

        assertThat(publicados).isEmpty();
    }

    // ---- o que sai do módulo ------------------------------------------------------------------------------------

    @Test
    void deve_levar_no_evento_so_o_id_a_finalidade_e_o_instante() {
        // prova: nada pessoal num evento, que pode ir ao outbox e a log · mata: IP, e-mail ou versão no evento
        assertThat(Arrays.stream(ConsentRevoked.class.getRecordComponents()).map(RecordComponent::getName))
                .containsExactly("userId", "purpose", "occurredAt");
    }

    @Test
    void deve_omitir_o_ip_no_toString_dos_comandos() {
        // prova: dado pessoal não vai a log por engano · mata: toString padrão do record
        assertThat(new GrantConsentCommand(ANA, ConsentPurpose.BANK_SHARING, ATUAL, IP).toString())
                .doesNotContain(IP).contains("BANK_SHARING");
        assertThat(new RevokeConsentCommand(ANA, ConsentPurpose.BANK_SHARING, IP).toString())
                .doesNotContain(IP).contains("BANK_SHARING");
    }
}
