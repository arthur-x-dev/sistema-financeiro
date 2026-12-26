package com.fintrack.users.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fintrack.testsupport.TestClock;
import com.fintrack.users.application.port.in.UserContact;
import com.fintrack.users.application.port.out.PasswordHasher;
import com.fintrack.users.application.port.out.UserStore;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** M-0011, a porta pública de {@code users} que troca a senha: o armazenamento só recebe o hash. */
@Tag("seguranca")
class ChangePasswordServiceTest {

    private static final UUID ID = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b");
    private static final String SENHA = "test-senha-nova-de-teste-123";

    private final UserStore usuarios = mock(UserStore.class);
    private final PasswordHasher hasher = mock(PasswordHasher.class);
    private final TestClock relogio = new TestClock();
    private final ChangePasswordService servico = new ChangePasswordService(usuarios, hasher, relogio);

    @Test
    void deve_gravar_o_hash_e_nunca_a_senha_quando_o_usuario_esta_ativo() {
        // prova: Argon2 antes do banco, instante do Clock · mata: gravar a senha; relógio do sistema; engolir o contato
        UserContact contato = new UserContact(ID, "test-ana@exemplo.com");
        when(hasher.hash(SENHA)).thenReturn("test-hash-novo");
        when(usuarios.trocarSenha(eq(ID), eq("test-hash-novo"), any())).thenReturn(Optional.of(contato));
        Instant antes = relogio.instant();

        Optional<UserContact> r = servico.changePassword(ID, SENHA);

        ArgumentCaptor<Instant> quando = ArgumentCaptor.forClass(Instant.class);
        verify(usuarios).trocarSenha(eq(ID), eq("test-hash-novo"), quando.capture());
        assertThat(quando.getValue()).isAfter(antes).isBefore(relogio.instant());
        assertThat(r).contains(contato);
    }

    @Test
    void deve_devolver_vazio_quando_o_banco_recusa_o_usuario_nao_ativo() {
        // prova: usuário não ativo não troca senha · mata: devolver contato fabricado
        when(hasher.hash(SENHA)).thenReturn("test-hash-novo");
        when(usuarios.trocarSenha(eq(ID), any(), any())).thenReturn(Optional.empty());

        assertThat(servico.changePassword(ID, SENHA)).isEmpty();
    }

    @Test
    void deve_omitir_o_email_no_toString_do_contato() {
        // prova: e-mail não vai a log por engano · mata: toString padrão do record
        assertThat(new UserContact(ID, "test-ana@exemplo.com").toString()).startsWith("UserContact")
                .doesNotContain("test-ana@exemplo.com");
    }
}
