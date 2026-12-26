package com.fintrack.auth.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fintrack.auth.application.port.in.LogoutCommand;
import com.fintrack.auth.application.port.out.AccessTokensRevogados;
import com.fintrack.auth.application.port.out.CacheDeRevogados;
import com.fintrack.auth.application.port.out.RefreshGravado;
import com.fintrack.auth.application.port.out.RefreshTokenStore;
import com.fintrack.shared.audit.EventoDeAuditoria;
import com.fintrack.shared.problem.ServicoIndisponivelException;
import com.fintrack.testsupport.TestClock;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mockito;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

/** M-0009, o logout: o que ele revoga, de quem, em que ordem e o que acontece quando o banco não responde. */
@Tag("seguranca")
class LogoutServiceTest {

    private static final UUID ANA = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b");
    private static final UUID BIA = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-bbbbbbbbbbbb");
    private static final UUID JTI = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-ffffffffffff");
    private static final UUID FAMILIA = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-aaaaaaaaaaaa");
    private static final Instant EXPIRA = TestClock.INICIO.plus(Duration.ofMinutes(9));
    private static final String REFRESH = "test-refresh-da-sessao";
    private static final String IP = "203.0.113.7";

    private final List<String> passos = new ArrayList<>();
    private final List<EventoDeAuditoria> auditados = new ArrayList<>();
    private final List<byte[]> procurados = new ArrayList<>();
    private boolean emTransacao;
    private Optional<RefreshGravado> achado = Optional.of(sessaoDe(ANA, null, null, EXPIRA.plusSeconds(999)));
    private int linhasEncerradas = 1;
    private boolean jtiNovo = true;
    private RuntimeException falhaDoBanco;

    private static RefreshGravado sessaoDe(UUID dono, Instant usado, Instant revogado, Instant expira) {
        return new RefreshGravado(UUID.randomUUID(), dono, FAMILIA, expira, TestClock.INICIO, usado, revogado);
    }

    private String marca() {
        return emTransacao ? " na transacao" : " fora";
    }

    private final RefreshTokenStore tokens = Mockito.mock(RefreshTokenStore.class, chamada -> {
        switch (chamada.getMethod().getName()) {
            case "travarFamilia" -> {
                procurados.add(chamada.getArgument(0));
                passos.add("travar" + marca());
                return achado;
            }
            case "encerrarFamilia" -> {
                passos.add("encerrar " + chamada.getArgument(0) + marca());
                return linhasEncerradas;
            }
            default -> throw new AssertionError("o logout não usa " + chamada.getMethod().getName());
        }
    });

    private final AccessTokensRevogados revogados = new AccessTokensRevogados() {
        @Override
        public boolean gravar(UUID jti, Instant expiraEm) {
            if (falhaDoBanco != null) {
                throw falhaDoBanco;
            }
            passos.add("gravar " + jti + " " + expiraEm + marca());
            return jtiNovo;
        }

        @Override
        public boolean existe(UUID jti) {
            throw new AssertionError("o logout não consulta");
        }

        @Override
        public int apagarVencidos(Instant ate, int maximo) {
            throw new AssertionError("o logout não expurga");
        }
    };

    private final CacheDeRevogados cache = new CacheDeRevogados() {
        @Override
        public void marcar(UUID jti, Instant expiraEm) {
            passos.add("marcar " + jti + " " + expiraEm + marca());
        }

        @Override
        public boolean marcado(UUID jti) {
            throw new AssertionError("o logout não consulta");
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

    private void sair(String refresh) {
        new LogoutService(tokens, revogados, cache, evento -> {
            passos.add("auditar" + marca());
            auditados.add(evento);
        }, new TestClock(), transacao).logout(new LogoutCommand(ANA, JTI, EXPIRA, refresh, IP));
    }

    private static final String ENCERRAR = "encerrar " + FAMILIA + " na transacao";
    private static final String GRAVAR = "gravar " + JTI + " " + EXPIRA + " na transacao";
    private static final String MARCAR = "marcar " + JTI + " " + EXPIRA + " fora";

    @Test
    void deve_encerrar_a_familia_gravar_o_jti_auditar_e_so_depois_do_commit_marcar_no_redis() throws Exception {
        // prova: tudo que é durável numa transação e o Redis depois dela · mata: Redis antes do commit; família fora da
        // transação; trava depois do UPDATE; hash errado
        sair(REFRESH);

        assertThat(passos).containsExactlyInAnyOrder("travar na transacao", ENCERRAR, GRAVAR,
                "auditar na transacao", MARCAR);
        assertThat(passos.indexOf("travar na transacao")).isLessThan(passos.indexOf(ENCERRAR));
        assertThat(passos).last().isEqualTo(MARCAR);
        assertThat(procurados.get(0)).isEqualTo(sha256(REFRESH));
        assertThat(auditados).singleElement().satisfies(e -> {
            assertThat(e.acao()).isEqualTo("LOGOUT");
            assertThat(e.ator()).isEqualTo(ANA);
            assertThat(e.tipoDaEntidade()).isEqualTo("user");
            assertThat(e.idDaEntidade()).isEqualTo(ANA);
            assertThat(e.ip()).isEqualTo(IP);
            assertThat(String.valueOf(e.detalhes())).doesNotContain(REFRESH).doesNotContain(JTI.toString());
        });
    }

    @Test
    void deve_revogar_so_o_jti_quando_o_pedido_vem_sem_cookie() {
        // prova: sem cookie ainda se sai · mata: NullPointer no hash; 401 sem cookie
        sair(null);

        assertThat(passos).containsExactlyInAnyOrder(GRAVAR, "auditar na transacao", MARCAR);
    }

    @Test
    void deve_revogar_so_o_jti_quando_o_cookie_nao_e_conhecido() {
        // prova: cookie velho ou inventado não impede a saída · mata: exigir a família
        achado = Optional.empty();

        sair("test-refresh-inventado");

        assertThat(passos).containsExactlyInAnyOrder("travar na transacao", GRAVAR, "auditar na transacao", MARCAR);
    }

    @Test
    void deve_deixar_a_sessao_alheia_em_paz_quando_o_cookie_e_de_outro_usuario() {
        // prova: ADR-0001 §4, todo recurso filtrado pelo usuário do token · mata: encerrar a família sem olhar o dono
        achado = Optional.of(sessaoDe(BIA, null, null, EXPIRA));

        sair(REFRESH);

        assertThat(passos).containsExactlyInAnyOrder("travar na transacao", GRAVAR, "auditar na transacao", MARCAR);
        assertThat(auditados).singleElement().satisfies(e -> assertThat(e.idDaEntidade()).isEqualTo(ANA));
    }

    @ParameterizedTest
    @ValueSource(strings = {"usado", "revogado", "vencido"})
    void deve_encerrar_a_familia_quando_o_cookie_e_um_token_dela_que_ja_nao_renova(String estado) {
        // prova: quem tem um token da própria família a encerra, o sucessor vivo cai junto · mata: repetir os filtros
        // do refresh (usado, revogado, vencido) no logout
        Instant passado = TestClock.INICIO.minusSeconds(5);
        achado = Optional.of(sessaoDe(ANA, estado.equals("usado") ? passado : null,
                estado.equals("revogado") ? passado : null,
                estado.equals("vencido") ? passado : EXPIRA));

        sair(REFRESH);

        assertThat(passos).contains(ENCERRAR, GRAVAR);
    }

    @Test
    void deve_auditar_quando_so_a_familia_e_nova_ou_so_o_jti_e_novo_e_calar_quando_nada_mudou() {
        // prova: uma linha por saída que revogou algo · mata: auditar sempre; auditar só pelo jti ou só pela família
        jtiNovo = false;
        sair(REFRESH);
        assertThat(auditados).as("só a família").hasSize(1);

        jtiNovo = true;
        linhasEncerradas = 0;
        sair(REFRESH);
        assertThat(auditados).as("só o jti").hasSize(2);

        jtiNovo = false;
        sair(REFRESH);
        assertThat(auditados).as("nada").hasSize(2);
    }

    static List<RuntimeException> bancoForaDoAr() {
        return List.of(new DataAccessResourceFailureException("test"), new QueryTimeoutException("test"),
                new CannotCreateTransactionException("test"));
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.MethodSource("bancoForaDoAr")
    void deve_dizer_indisponivel_e_nao_marcar_no_redis_quando_o_banco_nao_responde(RuntimeException falha) {
        // prova: nunca «saiu» sem gravação durável; 503, não 500 · mata: engolir a falha; marcar no Redis e responder ok
        falhaDoBanco = falha;

        assertThatThrownBy(() -> sair(REFRESH)).isInstanceOf(ServicoIndisponivelException.class).hasCause(falha);
        assertThat(passos).noneMatch(p -> p.startsWith("marcar"));
    }

    @Test
    void deve_deixar_o_defeito_de_programacao_subir_como_veio_quando_o_sql_e_invalido() {
        // prova: 503 é só indisponibilidade · mata: catch de DataAccessException inteira
        falhaDoBanco = new BadSqlGrammarException("test", "select", new java.sql.SQLException("test"));

        assertThatThrownBy(() -> sair(REFRESH)).isSameAs(falhaDoBanco);
    }

    @Test
    void deve_descrever_o_comando_sem_o_refresh_e_sem_o_ip_quando_vira_texto() {
        // prova: comando que cai num log não leva o segredo nem dado pessoal · mata: o toString padrão do record
        assertThat(new LogoutCommand(ANA, JTI, EXPIRA, REFRESH, IP).toString()).contains(ANA.toString())
                .doesNotContain(REFRESH, IP);
    }

    private static byte[] sha256(String texto) throws NoSuchAlgorithmException {
        return MessageDigest.getInstance("SHA-256").digest(texto.getBytes(StandardCharsets.UTF_8));
    }
}
