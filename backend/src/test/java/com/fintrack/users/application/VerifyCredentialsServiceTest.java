package com.fintrack.users.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.users.application.port.in.ConsentPurpose;
import com.fintrack.users.application.port.in.UserContact;
import com.fintrack.users.application.port.in.VerifiedUser;
import com.fintrack.users.application.port.out.CredencialArmazenada;
import com.fintrack.users.application.port.out.NovoUsuario;
import com.fintrack.users.application.port.out.PasswordHasher;
import com.fintrack.users.application.port.out.UserStore;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * M-0007, a porta pública de {@code users} que confere e-mail e senha. O que a anti-enumeração promete (ADR-0002 4.2):
 * o hash roda UMA vez em todo caminho, e contra um hash de verdade também quando o usuário não existe (contra um texto
 * qualquer o Argon2 responde na hora e o tempo entrega a diferença).
 */
@Tag("seguranca")
class VerifyCredentialsServiceTest {

    private static final String EMAIL = "test-ana@exemplo.com";
    private static final String SENHA = "test-senha-de-login-12345";
    private static final UUID ID = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b");

    /** Hash de mentira: o texto do hash diz de qual senha veio, e cada chamada fica registrada. */
    private static final class Hasher implements PasswordHasher {

        private final List<String> produzidos = new ArrayList<>();
        private final List<String> conferidos = new ArrayList<>();

        @Override
        public String hash(CharSequence senha) {
            String hash = "hash-" + produzidos.size() + "-de:" + senha;
            produzidos.add(hash);
            return hash;
        }

        @Override
        public boolean matches(CharSequence senha, String hash) {
            conferidos.add(hash);
            return hash != null && hash.endsWith("-de:" + senha);
        }
    }

    private static final class Usuarios implements UserStore {
        @Override
        public Optional<com.fintrack.users.application.port.in.UserProfile> buscarPerfil(UUID id) {
            throw new UnsupportedOperationException();
        }


        private final Map<String, CredencialArmazenada> porEmail = new HashMap<>();

        @Override
        public Optional<CredencialArmazenada> buscarPorEmail(String email) {
            return Optional.ofNullable(porEmail.get(email));
        }

        @Override
        public Optional<VerifiedUser> buscarAtivo(UUID id) {
            throw new AssertionError("o login não busca por id");
        }

        private final List<String> travas = new ArrayList<>();
        private boolean inalterado = true;

        @Override
        public boolean travarSeInalterado(UUID id, String carimbo) {
            travas.add(id + " " + carimbo);
            return inalterado;
        }

        @Override
        public Optional<com.fintrack.users.application.port.in.UserProfile> atualizarPerfil(UUID id, long versao,
                String displayName, String locale, String timezone, Instant quando) {
            throw new AssertionError("o login não edita perfil");
        }

        @Override
        public Optional<CredencialArmazenada> buscarCredencial(UUID id) {
            throw new AssertionError("o login não busca credencial por id");
        }

        @Override
        public boolean trocarSenhaSeInalterada(UUID id, String carimbo, String passwordHash, Instant quando) {
            throw new AssertionError("o login não troca senha");
        }

        @Override
        public Optional<UserContact> buscarContatoAtivo(String email) {
            throw new AssertionError("o login não busca contato");
        }

        @Override
        public Optional<UserContact> trocarSenha(UUID id, String passwordHash, Instant quando) {
            throw new AssertionError("o login não troca senha");
        }

        @Override
        public void travarCadastro() {
            throw new AssertionError("o login não cadastra");
        }

        @Override
        public boolean existeAlgumUsuario() {
            throw new AssertionError("o login não cadastra");
        }

        @Override
        public void inserir(NovoUsuario usuario) {
            throw new AssertionError("o login não cadastra");
        }

        @Override
        public void inserirConsentimento(UUID usuario, ConsentPurpose finalidade, String versao, Instant quando) {
            throw new AssertionError("o login não cadastra");
        }
    }

    private final Hasher hasher = new Hasher();
    private final Usuarios usuarios = new Usuarios();
    private final VerifyCredentialsService servico = new VerifyCredentialsService(usuarios, hasher);

    private String cadastrado(String status) {
        String hash = hasher.hash(SENHA);
        usuarios.porEmail.put(EMAIL, new CredencialArmazenada(ID, hash, status, List.of("USER", "ADMIN"), "test-carimbo-3"));
        return hash;
    }

    @Test
    void deve_devolver_id_e_papeis_quando_a_senha_confere_e_o_usuario_esta_ativo() {
        // prova: o caminho feliz · mata: devolver sempre vazio; perder papel; trocar o id
        String hash = cadastrado("ACTIVE");

        Optional<VerifiedUser> r = servico.verify(EMAIL, SENHA);

        assertThat(r).hasValueSatisfying(u -> {
            assertThat(u.id()).isEqualTo(ID);
            assertThat(u.roles()).containsExactly("USER", "ADMIN");
        });
        assertThat(hasher.conferidos).containsExactly(hash);
    }

    @Test
    void deve_recusar_quando_a_senha_esta_errada() {
        // prova: senha errada não entra · mata: ignorar o resultado de matches
        String hash = cadastrado("ACTIVE");

        assertThat(servico.verify(EMAIL, "test-senha-errada-1234")).isEmpty();
        assertThat(hasher.conferidos).containsExactly(hash);
    }

    @Test
    void deve_rodar_o_hash_contra_um_hash_de_verdade_quando_o_email_nao_existe() {
        // prova: anti-enumeração · mata: retornar antes do matches; matches contra "" ou nulo (o Argon2 responde na hora)
        assertThat(servico.verify("test-ninguem@exemplo.com", SENHA)).isEmpty();

        assertThat(hasher.conferidos).hasSize(1);
        assertThat(hasher.produzidos).as("o hash conferido saiu do próprio PasswordHasher")
                .contains(hasher.conferidos.get(0));
    }

    @Test
    void deve_omitir_o_hash_no_toString_da_credencial_lida_do_banco() {
        // prova: o hash não vai a log por engano · mata: o toString padrão do record
        CredencialArmazenada credencial = new CredencialArmazenada(ID, "test-hash-armazenado", "ACTIVE", List.of("USER"), "test-carimbo-0");

        assertThat(credencial.toString()).startsWith("CredencialArmazenada").contains(ID.toString())
                .doesNotContain("test-hash-armazenado");
    }

    @ParameterizedTest
    @ValueSource(strings = {"LOCKED", "PENDING_DELETION"})
    void deve_recusar_com_a_senha_certa_quando_o_usuario_nao_esta_ativo(String status) {
        // prova: só ACTIVE entra, e o hash roda antes de olhar o status · mata: aceitar LOCKED; checar status antes do hash
        String hash = cadastrado(status);

        assertThat(servico.verify(EMAIL, SENHA)).isEmpty();
        assertThat(hasher.conferidos).containsExactly(hash);
    }

    @Test
    void deve_levar_o_carimbo_da_credencial_e_conferir_no_banco_que_ela_nao_mudou() {
        // prova: M-0011, quem abre a sessão confirma que a senha conferida ainda é a atual · mata: stillValid fixo em
        // true; carimbo não levado (ou fixo) até o banco
        cadastrado("ACTIVE");
        VerifiedUser usuario = servico.verify(EMAIL, SENHA).orElseThrow();

        assertThat(usuario.carimbo()).isEqualTo("test-carimbo-3");
        assertThat(servico.stillValid(usuario)).isTrue();
        usuarios.inalterado = false;
        assertThat(servico.stillValid(usuario)).isFalse();
        assertThat(usuarios.travas).containsExactly(ID + " test-carimbo-3", ID + " test-carimbo-3");
    }
}
