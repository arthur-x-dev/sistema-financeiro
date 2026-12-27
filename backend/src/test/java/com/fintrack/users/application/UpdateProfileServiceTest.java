package com.fintrack.users.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fintrack.shared.audit.EventoDeAuditoria;
import com.fintrack.shared.audit.TrilhaDeAuditoria;
import com.fintrack.shared.problem.ConflitoException;
import com.fintrack.shared.problem.NaoAutenticadoException;
import com.fintrack.testsupport.TestClock;
import com.fintrack.users.application.port.in.UpdateProfileCommand;
import com.fintrack.users.application.port.in.UserProfile;
import com.fintrack.users.application.port.out.UserStore;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

/** M-0012, editar o próprio perfil: o que vai ao armazenamento, o que se audita e o que vira cada recusa. */
@Tag("seguranca")
@Tag("lgpd")
class UpdateProfileServiceTest {

    private static final UUID ID = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b");
    private static final String IP = "203.0.113.7";
    private static final UserProfile DEPOIS = new UserProfile(ID, "test-ana@exemplo.com", "Teste Nova", List.of("USER"),
            "pt-BR", "America/Recife", 8);

    private final UserStore usuarios = mock(UserStore.class);
    private final List<EventoDeAuditoria> auditados = new ArrayList<>();
    private final List<Boolean> auditadoNaTransacao = new ArrayList<>();
    private final TestClock relogio = new TestClock();
    private boolean emTransacao;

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
        auditados.add(evento);
        auditadoNaTransacao.add(emTransacao);
    };

    private final UpdateProfileService servico = new UpdateProfileService(usuarios, trilha, relogio, transacao);

    @Test
    void deve_mandar_ao_armazenamento_a_versao_e_so_os_campos_enviados_quando_edita() {
        // prova: campo ausente vai nulo, instante do Clock · mata: preencher o ausente; perder a versão; relógio do sistema
        List<Boolean> gravouNaTransacao = new ArrayList<>();
        when(usuarios.atualizarPerfil(any(), anyLong(), any(), any(), any(), any())).thenAnswer(c -> {
            gravouNaTransacao.add(emTransacao);
            return Optional.of(DEPOIS);
        });
        Instant antes = relogio.instant();

        UserProfile r = servico.update(new UpdateProfileCommand(ID, 7, "Teste Nova", null, "America/Recife", IP));

        ArgumentCaptor<Instant> quando = ArgumentCaptor.forClass(Instant.class);
        Mockito.verify(usuarios).atualizarPerfil(Mockito.eq(ID), Mockito.eq(7L), Mockito.eq("Teste Nova"),
                Mockito.isNull(), Mockito.eq("America/Recife"), quando.capture());
        assertThat(quando.getValue()).isAfter(antes).isBefore(relogio.instant());
        assertThat(gravouNaTransacao).containsExactly(true);
        assertThat(r).isEqualTo(DEPOIS);
    }

    @Test
    void deve_auditar_os_nomes_dos_campos_e_nunca_os_valores_na_mesma_transacao_quando_edita() {
        // prova: trilha sem dado pessoal · mata: valores no details; auditar fora da transação; ator errado
        when(usuarios.atualizarPerfil(any(), anyLong(), any(), any(), any(), any())).thenReturn(Optional.of(DEPOIS));

        servico.update(new UpdateProfileCommand(ID, 7, "Teste Nova", null, "America/Recife", IP));

        assertThat(auditadoNaTransacao).containsExactly(true);
        EventoDeAuditoria e = auditados.get(0);
        assertThat(e.acao()).isEqualTo("PROFILE_UPDATED");
        assertThat(e.tipoDaEntidade()).isEqualTo("user");
        assertThat(e.ator()).isEqualTo(ID);
        assertThat(e.idDaEntidade()).isEqualTo(ID);
        assertThat(e.ip()).isEqualTo(IP);
        assertThat(e.detalhes()).isEqualTo(Map.of("fields", List.of("displayName", "timezone")));
        assertThat(String.valueOf(e.detalhes())).doesNotContain("Teste Nova").doesNotContain("Recife");
    }

    @Test
    void deve_dar_conflito_sem_auditar_quando_a_versao_ficou_para_tras() {
        // prova: lock otimista é 409 · mata: 200 com nada gravado; 401; auditar o que não aconteceu
        when(usuarios.atualizarPerfil(any(), anyLong(), any(), any(), any(), any())).thenReturn(Optional.empty());
        when(usuarios.buscarPerfil(ID)).thenReturn(Optional.of(DEPOIS));

        assertThatThrownBy(() -> servico.update(new UpdateProfileCommand(ID, 7, "Teste Nova", null, null, IP)))
                .isInstanceOf(ConflitoException.class);
        assertThat(auditados).isEmpty();
    }

    @Test
    void deve_recusar_como_nao_autenticado_quando_o_usuario_deixou_de_valer_no_meio_do_pedido() {
        // prova: conta que sumiu não é conflito de versão · mata: 409 para todo zero linhas
        when(usuarios.atualizarPerfil(any(), anyLong(), any(), any(), any(), any())).thenReturn(Optional.empty());
        when(usuarios.buscarPerfil(ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> servico.update(new UpdateProfileCommand(ID, 7, "Teste Nova", null, null, IP)))
                .isInstanceOf(NaoAutenticadoException.class);
        assertThat(auditados).isEmpty();
    }

    @Test
    void deve_omitir_o_nome_e_o_ip_no_toString_do_comando() {
        // prova: dado pessoal não vai a log por engano · mata: toString padrão do record
        assertThat(new UpdateProfileCommand(ID, 7, "Teste Nova", "pt-BR", "America/Recife", IP).toString())
                .doesNotContain("Teste Nova").doesNotContain(IP);
    }
}
