package com.fintrack.auth.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fintrack.auth.application.port.in.LoginResult;
import com.fintrack.auth.application.port.in.RefreshCommand;
import com.fintrack.auth.application.port.out.AccessTokenIssuer;
import com.fintrack.auth.application.port.out.NovoRefreshToken;
import com.fintrack.auth.application.port.out.RefreshGravado;
import com.fintrack.auth.application.port.out.RefreshTokenStore;
import com.fintrack.shared.audit.EventoDeAuditoria;
import com.fintrack.shared.audit.TrilhaDeAuditoria;
import com.fintrack.shared.problem.NaoAutenticadoException;
import com.fintrack.shared.problem.TokenReutilizadoException;
import com.fintrack.testsupport.TestClock;
import com.fintrack.users.application.port.in.FindActiveUser;
import com.fintrack.users.application.port.in.VerifiedUser;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

/**
 * M-0008, o caso de uso do refresh com todo o resto dublado: a ordem das conferências, o que se rotaciona, o que se
 * revoga e o que se audita. A corrida de verdade é do banco e está no {@code RefreshConcorrenteIT}.
 */
@Tag("seguranca")
class RefreshServiceTest {

    private static final String APRESENTADO = "test-refresh-apresentado";
    private static final String IP = "203.0.113.7";
    private static final UUID ID = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b");
    private static final UUID LINHA = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5c");
    private static final UUID FAMILIA = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5d");

    private record Emissao(UUID sub, List<String> roles, UUID jti, Instant emitido, Instant expira) {
    }

    private record Rotacao(UUID usado, NovoRefreshToken sucessor, boolean naTransacao) {
    }

    private boolean emTransacao;
    private boolean desfeita;

    private final TransactionOperations transacao = new TransactionOperations() {
        @Override
        public <T> T execute(TransactionCallback<T> acao) {
            emTransacao = true;
            try {
                return acao.doInTransaction(new SimpleTransactionStatus());
            } catch (RuntimeException e) {
                desfeita = true;
                throw e;
            } finally {
                emTransacao = false;
            }
        }
    };

    private final TestClock relogio = new TestClock();
    private final List<byte[]> procurados = new ArrayList<>();
    private final List<Boolean> travadoNaTransacao = new ArrayList<>();
    private final List<Rotacao> rotacoes = new ArrayList<>();
    private final List<UUID> revogadas = new ArrayList<>();
    private final List<Boolean> revogadaNaTransacao = new ArrayList<>();
    private final List<Emissao> emissoes = new ArrayList<>();
    private final List<EventoDeAuditoria> auditados = new ArrayList<>();
    private final List<Boolean> auditadoNaTransacao = new ArrayList<>();

    private Optional<RefreshGravado> gravado = Optional.empty();
    private Optional<VerifiedUser> usuario = Optional.of(new VerifiedUser(ID, List.of("USER", "ADMIN"), "test-carimbo"));
    private int linhasVivas = 1;

    private final RefreshTokenStore tokens = new RefreshTokenStore() {
        @Override
        public void inserir(NovoRefreshToken token) {
            throw new AssertionError("o sucessor nasce por rotacionar, com o pai; inserir é do login");
        }

        @Override
        public Optional<RefreshGravado> travarFamilia(byte[] hash) {
            procurados.add(hash.clone());
            travadoNaTransacao.add(emTransacao);
            return gravado;
        }

        @Override
        public void rotacionar(UUID usado, NovoRefreshToken sucessor) {
            rotacoes.add(new Rotacao(usado, sucessor, emTransacao));
        }

        @Override
        public int encerrarFamilia(UUID familia, Instant quando) {
            throw new AssertionError("o refresh não encerra por logout");
        }

        @Override
        public int apagarFamiliasVencidas(Instant ate, int maximoDeFamilias) {
            throw new AssertionError("o refresh não expurga");
        }

        @Override
        public int encerrarSessoes(UUID usuario, Instant quando) {
            throw new AssertionError("o refresh não encerra todas as sessões");
        }

        @Override
        public int revogarFamilia(UUID familia, Instant quando) {
            revogadas.add(familia);
            revogadaNaTransacao.add(emTransacao);
            return linhasVivas;
        }
    };

    private final AccessTokenIssuer emissor = (sub, roles, jti, emitido, expira) -> {
        emissoes.add(new Emissao(sub, roles, jti, emitido, expira));
        return "test-access-token-" + emissoes.size();
    };

    private final TrilhaDeAuditoria trilha = evento -> {
        auditados.add(evento);
        auditadoNaTransacao.add(emTransacao);
    };

    private RefreshService servico() {
        FindActiveUser usuarios = id -> {
            assertThat(id).isEqualTo(ID);
            return usuario;
        };
        return new RefreshService(usuarios, tokens, emissor, trilha, relogio, transacao);
    }

    private static RefreshCommand comando() {
        return new RefreshCommand(APRESENTADO, IP);
    }

    private static RefreshGravado linha(Instant expira, Instant familiaCriada, Instant usado, Instant revogado) {
        return new RefreshGravado(LINHA, ID, FAMILIA, expira, familiaCriada, usado, revogado);
    }

    /** Vale por mais 10 dias, de uma família aberta agora há pouco. */
    private RefreshGravado viva() {
        Instant agora = relogio.instant();
        return linha(agora.plus(Duration.ofDays(10)), agora.minus(Duration.ofDays(4)), null, null);
    }

    private static byte[] sha256(String texto) throws Exception {
        return MessageDigest.getInstance("SHA-256").digest(texto.getBytes(StandardCharsets.UTF_8));
    }

    private void nadaMudou() {
        assertThat(rotacoes).isEmpty();
        assertThat(revogadas).isEmpty();
        assertThat(emissoes).isEmpty();
        assertThat(auditados).isEmpty();
    }

    @Test
    void deve_rotacionar_na_mesma_familia_com_14_dias_e_access_de_15_minutos_quando_o_token_vale() throws Exception {
        // prova: procura pelo SHA-256, sucessor na família, D7 e claims · mata: token em claro na busca; família nova;
        // TTL trocado; papéis antigos; rotação fora da transação
        gravado = Optional.of(viva());
        Instant antes = relogio.instant();

        LoginResult r = servico().refresh(comando());

        Instant depois = relogio.instant();
        assertThat(procurados).hasSize(1);
        assertThat(procurados.get(0)).isEqualTo(sha256(APRESENTADO));
        assertThat(travadoNaTransacao).containsExactly(true);
        assertThat(rotacoes).hasSize(1);
        Rotacao rotacao = rotacoes.get(0);
        assertThat(rotacao.naTransacao()).isTrue();
        assertThat(rotacao.usado()).isEqualTo(LINHA);
        NovoRefreshToken novo = rotacao.sucessor();
        assertThat(novo.familia()).isEqualTo(FAMILIA);
        assertThat(novo.usuario()).isEqualTo(ID);
        assertThat(novo.id()).isNotEqualTo(LINHA);
        assertThat(novo.hash()).isEqualTo(sha256(r.refreshToken()));
        assertThat(novo.criadoEm()).isAfter(antes).isBefore(depois);
        assertThat(Duration.between(novo.criadoEm(), novo.expiraEm())).isEqualTo(Duration.ofDays(14));
        assertThat(r.refreshTokenTtl()).isEqualTo(Duration.ofDays(14));
        assertThat(Base64.getUrlDecoder().decode(r.refreshToken())).hasSize(32);
        assertThat(r.refreshToken()).isNotEqualTo(APRESENTADO);
        assertThat(r.accessToken()).isEqualTo("test-access-token-1");
        assertThat(r.accessTokenTtl()).isEqualTo(Duration.ofMinutes(15));
        Emissao e = emissoes.get(0);
        assertThat(e.sub()).isEqualTo(ID);
        assertThat(e.roles()).containsExactly("USER", "ADMIN");
        assertThat(e.emitido()).isAfter(antes).isBefore(depois);
        assertThat(Duration.between(e.emitido(), e.expira())).isEqualTo(Duration.ofMinutes(15));
        assertThat(revogadas).isEmpty();
        assertThat(auditados).as("o refresh que vale não é auditado (P5)").isEmpty();
    }

    @Test
    void deve_dar_jti_e_token_diferentes_a_cada_rotacao_quando_roda_duas_vezes() {
        // prova: nada se repete · mata: jti fixo; refresh derivado do apresentado
        gravado = Optional.of(viva());
        RefreshService s = servico();

        LoginResult a = s.refresh(comando());
        LoginResult b = s.refresh(comando());

        assertThat(a.refreshToken()).isNotEqualTo(b.refreshToken());
        assertThat(emissoes.get(0).jti()).isNotEqualTo(emissoes.get(1).jti());
        assertThat(rotacoes.get(0).sucessor().id()).isNotEqualTo(rotacoes.get(1).sucessor().id());
    }

    @Test
    void deve_cortar_a_validade_no_teto_de_30_dias_da_familia_quando_ela_e_antiga() {
        // prova: D7, teto absoluto contado da linha raiz · mata: sempre 14 dias; teto contado do token apresentado
        Instant agora = relogio.instant();
        Instant raiz = agora.minus(Duration.ofDays(27));
        gravado = Optional.of(linha(agora.plus(Duration.ofDays(1)), raiz, null, null));

        LoginResult r = servico().refresh(comando());

        NovoRefreshToken novo = rotacoes.get(0).sucessor();
        assertThat(novo.expiraEm()).isEqualTo(raiz.plus(Duration.ofDays(30)));
        assertThat(r.refreshTokenTtl()).isEqualTo(Duration.between(novo.criadoEm(), novo.expiraEm()));
    }

    @Test
    void deve_recusar_sem_tocar_em_nada_quando_o_token_vence_no_instante_exato() {
        // prova: vale só antes de expira · mata: isAfter no lugar de !isBefore; validade não conferida
        Instant t = relogio.instant();
        gravado = Optional.of(linha(t.plus(TestClock.PASSO), t.minus(Duration.ofDays(1)), null, null));

        assertThatThrownBy(() -> servico().refresh(comando())).isExactlyInstanceOf(NaoAutenticadoException.class);

        nadaMudou();
    }

    @Test
    void deve_recusar_sem_tocar_em_nada_quando_o_token_nao_existe() {
        // prova: desconhecido é 401 sem efeito e sem linha na trilha · mata: auditar ou revogar sem achar
        assertThatThrownBy(() -> servico().refresh(comando())).isExactlyInstanceOf(NaoAutenticadoException.class);

        nadaMudou();
    }

    @Test
    void deve_recusar_sem_revogar_quando_o_token_foi_revogado_sem_ter_sido_usado() {
        // prova: P2 · mata: aceitar token revogado; tratar revogado como reuso
        Instant agora = relogio.instant();
        gravado = Optional.of(linha(agora.plus(Duration.ofDays(1)), agora.minus(Duration.ofDays(1)), null, agora));

        assertThatThrownBy(() -> servico().refresh(comando())).isExactlyInstanceOf(NaoAutenticadoException.class);

        nadaMudou();
    }

    @Test
    void deve_recusar_sem_consumir_o_token_quando_o_usuario_nao_esta_ativo() {
        // prova: P3 · mata: não conferir o usuário; marcar usado antes de conferir (a nova tentativa viraria reuso)
        gravado = Optional.of(viva());
        usuario = Optional.empty();

        assertThatThrownBy(() -> servico().refresh(comando())).isExactlyInstanceOf(NaoAutenticadoException.class);

        nadaMudou();
    }

    private RefreshGravado usada(Instant expira) {
        Instant agora = relogio.instant();
        return linha(expira, agora.minus(Duration.ofDays(1)), agora.minus(Duration.ofHours(1)),
                agora.minus(Duration.ofHours(1)));
    }

    @Test
    void deve_revogar_a_familia_auditar_e_so_depois_lancar_token_reused_quando_o_token_ja_foi_usado() throws Exception {
        // prova: a revogação é confirmada apesar do 401 e a trilha não leva token · mata: lançar dentro da transação;
        // revogar fora dela; não revogar; auditar com o token ou o hash
        gravado = Optional.of(usada(relogio.instant().plus(Duration.ofDays(1))));

        assertThatThrownBy(() -> servico().refresh(comando())).isExactlyInstanceOf(TokenReutilizadoException.class);

        assertThat(desfeita).as("a exceção não pode nascer dentro da transação: desfaria a revogação").isFalse();
        assertThat(revogadas).containsExactly(FAMILIA);
        assertThat(revogadaNaTransacao).containsExactly(true);
        assertThat(rotacoes).isEmpty();
        assertThat(emissoes).isEmpty();
        assertThat(auditados).hasSize(1);
        assertThat(auditadoNaTransacao).containsExactly(true);
        EventoDeAuditoria evento = auditados.get(0);
        assertThat(evento.acao()).isEqualTo("REFRESH_REUSE_DETECTED");
        assertThat(evento.tipoDaEntidade()).isEqualTo("user");
        assertThat(evento.idDaEntidade()).isEqualTo(ID);
        assertThat(evento.ator()).as("quem reapresentou pode não ser o dono").isNull();
        assertThat(evento.ip()).isEqualTo(IP);
        assertThat(String.valueOf(evento.detalhes())).doesNotContain(APRESENTADO)
                .doesNotContain(java.util.HexFormat.of().formatHex(sha256(APRESENTADO)));
    }

    @Test
    void deve_tratar_como_reuso_mesmo_vencido_quando_o_token_ja_foi_usado() {
        // prova: P6 · mata: conferir a validade antes do uso
        gravado = Optional.of(usada(relogio.instant().minus(Duration.ofDays(1))));

        assertThatThrownBy(() -> servico().refresh(comando())).isExactlyInstanceOf(TokenReutilizadoException.class);

        assertThat(revogadas).containsExactly(FAMILIA);
    }

    @Test
    void deve_responder_token_reused_sem_auditar_de_novo_quando_a_familia_ja_estava_revogada() {
        // prova: P5, uma linha por família: quem repete o token não inunda a trilha · mata: auditar sem olhar o retorno
        gravado = Optional.of(usada(relogio.instant().plus(Duration.ofDays(1))));
        linhasVivas = 0;

        assertThatThrownBy(() -> servico().refresh(comando())).isExactlyInstanceOf(TokenReutilizadoException.class);

        assertThat(auditados).isEmpty();
    }

    @Test
    void deve_omitir_o_token_no_toString_do_comando() {
        // prova: nada sensível vai a log por engano · mata: o toString padrão do record; toString vazio
        assertThat(comando().toString()).startsWith("RefreshCommand").doesNotContain(APRESENTADO);
    }
}
