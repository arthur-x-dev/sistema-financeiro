package com.fintrack.users.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fintrack.testsupport.TestClock;
import com.fintrack.users.application.port.in.VerifiedUser;
import com.fintrack.users.application.port.out.CredencialArmazenada;
import com.fintrack.users.application.port.out.PasswordHasher;
import com.fintrack.users.application.port.out.UserStore;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** M-0012, a porta pública de {@code users} que confere a senha atual e a troca só se ela ainda for a conferida. */
@Tag("seguranca")
class OwnPasswordServiceTest {

    private static final UUID ID = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b");
    private static final String ATUAL = "test-senha-atual-de-teste-1";
    private static final String NOVA = "test-senha-nova-de-teste-123";

    private final UserStore usuarios = mock(UserStore.class);
    private final PasswordHasher hasher = mock(PasswordHasher.class);
    private final TestClock relogio = new TestClock();
    private final OwnPasswordService servico = new OwnPasswordService(usuarios, hasher, relogio);

    private void armazenado() {
        when(usuarios.buscarCredencial(ID)).thenReturn(Optional.of(new CredencialArmazenada(ID, "test-hash-atual",
                "ACTIVE", List.of("USER", "ADMIN"), "test-carimbo-1")));
    }

    @Test
    void deve_devolver_o_usuario_com_o_carimbo_quando_a_senha_atual_confere() {
        // prova: a conferência é contra o hash guardado daquele id · mata: aceitar sem conferir; perder papel ou carimbo
        armazenado();
        when(hasher.matches(ATUAL, "test-hash-atual")).thenReturn(true);

        assertThat(servico.check(ID, ATUAL))
                .contains(new VerifiedUser(ID, List.of("USER", "ADMIN"), "test-carimbo-1"));
    }

    @Test
    void deve_devolver_vazio_quando_a_senha_atual_nao_confere_ou_a_conta_nao_esta_ativa() {
        // prova: recusa · mata: devolver o usuário sem olhar o matches
        armazenado();
        when(hasher.matches(any(), any())).thenReturn(false);
        assertThat(servico.check(ID, "test-senha-errada-123456")).isEmpty();

        when(usuarios.buscarCredencial(ID)).thenReturn(Optional.empty());
        assertThat(servico.check(ID, ATUAL)).isEmpty();
    }

    @Test
    void deve_gravar_o_hash_da_nova_presa_ao_carimbo_conferido_quando_troca() {
        // prova: troca condicional, hash e Clock · mata: gravar a senha; trocar sem o carimbo; relógio do sistema
        when(hasher.hash(NOVA)).thenReturn("test-hash-novo");
        when(usuarios.trocarSenhaSeInalterada(eq(ID), eq("test-carimbo-1"), eq("test-hash-novo"), any()))
                .thenReturn(true);
        Instant antes = relogio.instant();

        boolean trocou = servico.replace(new VerifiedUser(ID, List.of("USER"), "test-carimbo-1"), NOVA);

        ArgumentCaptor<Instant> quando = ArgumentCaptor.forClass(Instant.class);
        verify(usuarios).trocarSenhaSeInalterada(eq(ID), eq("test-carimbo-1"), eq("test-hash-novo"), quando.capture());
        assertThat(quando.getValue()).isAfter(antes).isBefore(relogio.instant());
        assertThat(trocou).isTrue();
        verify(usuarios, never()).trocarSenha(any(), any(), any());
    }

    @Test
    void deve_dizer_que_nao_trocou_quando_a_senha_ja_mudou_no_meio() {
        // prova: quem perde a corrida sabe · mata: true fixo
        when(hasher.hash(NOVA)).thenReturn("test-hash-novo");

        assertThat(servico.replace(new VerifiedUser(ID, List.of("USER"), "test-carimbo-velho"), NOVA)).isFalse();
    }

    @Test
    void deve_omitir_o_carimbo_no_toString_de_quem_provou_a_senha() {
        // prova: o carimbo é derivado do hash e não vai a log · mata: toString padrão do record
        assertThat(new VerifiedUser(ID, List.of("USER"), "test-carimbo-1").toString())
                .doesNotContain("test-carimbo-1");
    }
}
