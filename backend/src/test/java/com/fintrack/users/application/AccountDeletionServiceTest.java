package com.fintrack.users.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;
import com.fintrack.shared.audit.EventoDeAuditoria;
import com.fintrack.shared.audit.TrilhaDeAuditoria;
import com.fintrack.shared.problem.ConflitoException;
import com.fintrack.shared.problem.NaoAutenticadoException;
import com.fintrack.shared.problem.SenhaAtualIncorretaException;
import com.fintrack.users.application.port.in.RequestAccountDeletionCommand;
import com.fintrack.users.application.port.out.AccountDeletionStore;
import com.fintrack.users.domain.event.AccountPurging;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

/** M-0015, a exclusão da conta no caso de uso: o que o pedido grava e o que o expurgo apaga, em que ordem. */
@Tag("lgpd")
@Tag("seguranca")
class AccountDeletionServiceTest {

    private static final UUID ANA = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b");
    private static final UUID BIA = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5c");
    private static final String IP = "203.0.113.7";
    private static final String CARIMBO = "test-carimbo-da-senha-conferida";
    private static final String EMAIL = "test-marcador-do-expurgo@exemplo.com";
    /** Com nanossegundos: o banco guarda microssegundos. */
    private static final Instant INICIO = Instant.parse("2026-03-04T05:06:07.123456789Z");

    /** Anda um segundo a cada leitura: duas leituras onde a regra pede uma aparecem. */
    private static final class Relogio extends Clock {
        private Instant agora = INICIO;

        @Override
        public Instant instant() {
            Instant lido = agora;
            agora = agora.plusSeconds(1);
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
    }

    private final List<String> diario = new ArrayList<>();
    private final List<EventoDeAuditoria> auditados = new ArrayList<>();
    private final List<Object> publicados = new ArrayList<>();
    private final List<Instant> marcados = new ArrayList<>();
    private final List<Instant> cortes = new ArrayList<>();
    private final List<Instant> cortesDaTrava = new ArrayList<>();
    private final List<String> carimbos = new ArrayList<>();
    private boolean senhaMudou;
    private int transacao;
    private int transacoes;
    private boolean semAdministrador;
    private boolean contaAtiva = true;
    private boolean aindaPendente = true;
    private List<UUID> vencidas = List.of();
    private String emailLivre = EMAIL;
    private UUID ouvinteFalhaPara;
    private Throwable falha;

    private void anotar(String o) {
        diario.add(o + " @" + transacao);
    }

    private final AccountDeletionStore contas = new AccountDeletionStore() {
        @Override
        public void travarAdministracao() {
            anotar("travarAdministracao");
        }

        @Override
        public boolean deixariaSemAdministrador(UUID usuario) {
            anotar("conferirAdministrador");
            return semAdministrador;
        }

        @Override
        public boolean marcar(UUID usuario, Instant quando) {
            anotar("marcar " + usuario);
            marcados.add(quando);
            return contaAtiva;
        }

        @Override
        public boolean senhaInalterada(UUID usuario, String carimbo) {
            anotar("conferirSenha " + usuario);
            carimbos.add(carimbo);
            return !senhaMudou;
        }

        @Override
        public void apagarExportacoes(UUID usuario) {
            anotar("apagarExportacoes " + usuario);
        }

        @Override
        public List<UUID> vencidas(Instant ate) {
            cortes.add(ate);
            return vencidas;
        }

        @Override
        public Optional<ContaVencida> travarVencida(UUID usuario, Instant ate) {
            anotar("travarVencida " + usuario);
            cortesDaTrava.add(ate);
            return aindaPendente ? Optional.of(new ContaVencida(usuario, emailLivre)) : Optional.empty();
        }

        @Override
        public void apagar(UUID usuario) {
            anotar("apagar " + usuario);
        }
    };

    private final TrilhaDeAuditoria trilha = evento -> {
        anotar("auditar " + evento.acao());
        auditados.add(evento);
    };

    private final TransactionOperations transacaoDeTeste = new TransactionOperations() {
        @Override
        public <T> T execute(TransactionCallback<T> acao) {
            transacao = ++transacoes;
            try {
                return acao.doInTransaction(new SimpleTransactionStatus());
            } finally {
                transacao = 0;
            }
        }
    };

    private final ApplicationEventPublisher eventos = evento -> {
        anotar("publicar");
        publicados.add(evento);
        if (evento instanceof AccountPurging p && p.userId().equals(ouvinteFalhaPara)) {
            if (falha instanceof Error e) {
                throw e;
            }
            throw (RuntimeException) falha;
        }
    };

    private final AccountDeletionService servico = new AccountDeletionService(contas, trilha, new Relogio(),
            transacaoDeTeste, eventos);

    private final ListAppender<ILoggingEvent> log = new ListAppender<>();

    @BeforeEach
    void ouvirOLog() {
        log.start();
        ((Logger) LoggerFactory.getLogger(AccountDeletionService.class)).addAppender(log);
    }

    @AfterEach
    void soltarOLog() {
        ((Logger) LoggerFactory.getLogger(AccountDeletionService.class)).detachAppender(log);
    }

    @Test
    void deve_marcar_apagar_as_exportacoes_e_auditar_numa_transacao_quando_pede() {
        // prova: pendente, sem cópia dos dados e trilha juntos, com o administrador conferido sob trava · mata: conferir
        // sem travar ou depois de marcar; exportações mantidas; auditoria fora da transação; nanossegundos; senha conferida
        // antes do UPDATE que trava a linha, ou com outro carimbo
        servico.request(new RequestAccountDeletionCommand(ANA, CARIMBO, IP));

        assertThat(diario).containsExactly("travarAdministracao @1", "conferirAdministrador @1", "marcar " + ANA + " @1",
                "conferirSenha " + ANA + " @1", "apagarExportacoes " + ANA + " @1",
                "auditar ACCOUNT_DELETION_REQUESTED @1");
        assertThat(carimbos).containsExactly(CARIMBO);
        assertThat(marcados).containsExactly(INICIO.truncatedTo(ChronoUnit.MICROS));
        assertThat(auditados).containsExactly(
                new EventoDeAuditoria(ANA, "ACCOUNT_DELETION_REQUESTED", "user", ANA, IP, null));
    }

    @Test
    void deve_recusar_com_conflito_sem_gravar_nada_quando_deixaria_os_outros_sem_administrador() {
        // prova: o último ADMIN não abandona os outros · mata: conferência ignorada
        semAdministrador = true;

        assertThatThrownBy(() -> servico.request(new RequestAccountDeletionCommand(ANA, CARIMBO, IP)))
                .isInstanceOf(ConflitoException.class);

        assertThat(diario).containsExactly("travarAdministracao @1", "conferirAdministrador @1");
    }

    @Test
    void deve_responder_401_sem_apagar_nem_auditar_quando_a_conta_ja_nao_esta_ativa() {
        // prova: o segundo pedido não reinicia a carência nem duplica a trilha · mata: retorno do marcar ignorado
        contaAtiva = false;

        assertThatThrownBy(() -> servico.request(new RequestAccountDeletionCommand(ANA, CARIMBO, IP)))
                .isInstanceOf(NaoAutenticadoException.class);

        assertThat(auditados).isEmpty();
        assertThat(diario).noneMatch(l -> l.startsWith("apagarExportacoes"));
    }

    @Test
    void deve_recusar_a_senha_sem_apagar_nem_auditar_quando_ela_mudou_depois_de_conferida() {
        // prova: redefinição ou troca no meio desfaz a exclusão · mata: retorno de senhaInalterada ignorado; 401 ou 409
        senhaMudou = true;

        assertThatThrownBy(() -> servico.request(new RequestAccountDeletionCommand(ANA, CARIMBO, IP)))
                .isInstanceOf(SenhaAtualIncorretaException.class);

        assertThat(diario).containsExactly("travarAdministracao @1", "conferirAdministrador @1", "marcar " + ANA + " @1",
                "conferirSenha " + ANA + " @1");
    }

    @Test
    void deve_responder_401_e_nao_400_quando_a_conta_ja_nao_esta_ativa_e_a_senha_mudou() {
        // prova: conta fora do ar continua 401 · mata: conferir a senha antes de marcar, ou sem olhar o retorno do marcar
        contaAtiva = false;
        senhaMudou = true;

        assertThatThrownBy(() -> servico.request(new RequestAccountDeletionCommand(ANA, CARIMBO, IP)))
                .isInstanceOf(NaoAutenticadoException.class);
    }

    @Test
    void nao_deve_imprimir_o_ip_no_comando_nem_o_email_no_evento() {
        // prova: nada pessoal por toString · mata: o toString do record
        assertThat(new RequestAccountDeletionCommand(ANA, CARIMBO, IP).toString()).doesNotContain(IP, CARIMBO);
        assertThat(new AccountPurging(ANA, EMAIL).toString()).doesNotContain(EMAIL);
    }

    @Test
    void deve_cortar_em_30_dias_antes_de_agora_quando_expurga() {
        // prova: D4, a carência pelo Clock · mata: outro prazo; sinal trocado; relógio do sistema
        servico.purge();

        assertThat(cortes).containsExactly(INICIO.minus(Duration.ofDays(30)));
    }

    @Test
    void deve_publicar_antes_de_apagar_e_auditar_uma_transacao_por_conta() {
        // prova: os outros módulos apagam o seu antes de users, tudo ou nada por conta · mata: apagar antes de publicar;
        // publicar fora da transação; uma transação para o lote inteiro; corte relido do relógio a cada conta
        vencidas = List.of(ANA, BIA);

        servico.purge();

        assertThat(diario).containsExactly(
                "travarVencida " + ANA + " @1", "publicar @1", "apagar " + ANA + " @1", "auditar ACCOUNT_PURGED @1",
                "travarVencida " + BIA + " @2", "publicar @2", "apagar " + BIA + " @2", "auditar ACCOUNT_PURGED @2");
        assertThat(publicados).containsExactly(new AccountPurging(ANA, EMAIL), new AccountPurging(BIA, EMAIL));
        Instant corte = INICIO.minus(Duration.ofDays(30));
        assertThat(cortesDaTrava).containsExactly(corte, corte);
        assertThat(auditados).containsExactly(
                new EventoDeAuditoria(null, "ACCOUNT_PURGED", "user", ANA, null, null),
                new EventoDeAuditoria(null, "ACCOUNT_PURGED", "user", BIA, null, null));
    }

    @Test
    void deve_publicar_sem_email_quando_o_endereco_ja_e_de_outra_conta() {
        // prova: o recadastro na carência é preservado · mata: e-mail buscado por outro caminho ou nunca nulo
        vencidas = List.of(ANA);
        emailLivre = null;

        servico.purge();

        assertThat(publicados).containsExactly(new AccountPurging(ANA, null));
    }

    @Test
    void nao_deve_apagar_nada_quando_a_conta_ja_foi_expurgada_por_outra_instancia() {
        // prova: a releitura sob trava decide · mata: usar só a lista
        vencidas = List.of(ANA);
        aindaPendente = false;

        servico.purge();

        assertThat(diario).containsExactly("travarVencida " + ANA + " @1");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void deve_seguir_para_a_conta_seguinte_quando_uma_falha_com_o_log_so_com_o_id(boolean comoError) {
        // prova: uma conta não trava as outras, nem com Error (causa I da M-0014) · mata: sem try; só RuntimeException;
        // mensagem ou pilha no log
        vencidas = List.of(ANA, BIA);
        ouvinteFalhaPara = ANA;
        falha = comoError ? new OutOfMemoryError("sem memoria " + EMAIL) : new IllegalStateException(EMAIL);

        assertThatCode(servico::purge).doesNotThrowAnyException();

        assertThat(diario).contains("apagar " + BIA + " @2").doesNotContain("apagar " + ANA + " @1");
        assertThat(auditados).extracting(EventoDeAuditoria::idDaEntidade).containsExactly(BIA);
        assertThat(log.list).isNotEmpty().allSatisfy(e -> {
            String pilha = e.getThrowableProxy() == null ? "" : ThrowableProxyUtil.asString(e.getThrowableProxy());
            assertThat(e.getFormattedMessage() + pilha).contains(ANA.toString()).doesNotContain(EMAIL);
            assertThat(e.getThrowableProxy()).isNull();
        });
    }
}
