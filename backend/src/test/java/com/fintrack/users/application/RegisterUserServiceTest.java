package com.fintrack.users.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fintrack.shared.audit.EventoDeAuditoria;
import com.fintrack.shared.audit.TrilhaDeAuditoria;
import com.fintrack.shared.problem.AcessoProibidoException;
import com.fintrack.testsupport.TestClock;
import com.fintrack.users.application.port.in.ConsentPurpose;
import com.fintrack.users.application.port.in.RegisterUserCommand;
import com.fintrack.users.application.port.in.RegisteredUser;
import com.fintrack.users.application.port.in.UserProfile;
import com.fintrack.users.application.port.out.NovoUsuario;
import com.fintrack.users.application.port.out.PasswordHasher;
import com.fintrack.users.application.port.out.UserStore;
import com.fintrack.users.domain.event.UserRegistered;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

/** M-0037 (buraco declarado na M-0006): o cadastro no caso de uso, para o gate de mutação ver a classe. */
@Tag("seguranca")
class RegisterUserServiceTest {

    private static final String SENHA = "test-senha-de-cadastro-12345";
    private static final String DIGITADO = "Test-Ana@Exemplo.com";
    /** De propósito diferente do digitado em mais que a caixa: só quem lê o perfil gravado devolve este. */
    private static final String GRAVADO = "test-ana-como-o-banco-guardou@exemplo.com";

    private final List<String> passos = new ArrayList<>();
    private final List<NovoUsuario> gravados = new ArrayList<>();
    private final List<EventoDeAuditoria> auditados = new ArrayList<>();
    private final List<Object> publicados = new ArrayList<>();
    private final UserStore usuarios = mock(UserStore.class);
    private boolean emTransacao;

    private RegisteredUser cadastrar(SignupMode modo) {
        doAnswer(i -> passos.add("travar")).when(usuarios).travarCadastro();
        doAnswer(i -> {
            passos.add("inserir" + (emTransacao ? " na transacao" : ""));
            return gravados.add(i.getArgument(0));
        }).when(usuarios).inserir(any());
        doAnswer(i -> passos.add("consentir " + i.getArgument(1) + " " + i.getArgument(2)))
                .when(usuarios).inserirConsentimento(any(), any(), any(), any());
        when(usuarios.buscarPerfil(any())).thenAnswer(i -> {
            passos.add("ler o perfil" + (emTransacao ? " na transacao" : ""));
            // só existe o que já foi inserido, com o id de quem foi inserido
            return gravados.stream().filter(u -> u.id().equals(i.getArgument(0))).findFirst()
                    .map(u -> new UserProfile(u.id(), GRAVADO, u.displayName(), u.roles(), "pt-BR",
                            "America/Sao_Paulo", 0));
        });
        PasswordHasher hasher = mock(PasswordHasher.class);
        when(hasher.hash(SENHA)).thenReturn("test-hash");
        TrilhaDeAuditoria trilha = evento -> {
            passos.add("auditar" + (emTransacao ? " na transacao" : ""));
            auditados.add(evento);
        };
        ApplicationEventPublisher eventos = evento -> {
            passos.add("publicar" + (emTransacao ? " na transacao" : ""));
            publicados.add(evento);
        };
        TransactionOperations transacao = new TransactionOperations() {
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
        return new RegisterUserService(usuarios, hasher, trilha, new TestClock(), transacao, eventos, modo,
                "test-politica-v1").register(new RegisterUserCommand(DIGITADO, SENHA, "Teste",
                        Set.of(ConsentPurpose.TERMS), "203.0.113.7"));
    }

    @Test
    void deve_gravar_usuario_consentimento_e_trilha_e_so_depois_publicar() {
        // prova: papel USER, a resposta leva o e-mail gravado, só o hash, evento depois do commit · mata: sem
        // consentimento, sem trilha, sem evento; evento dentro da transação; senha em claro; travar no cadastro aberto;
        // devolver o e-mail digitado, ou baixar a caixa na aplicação em vez de deixar para o banco
        RegisteredUser r = cadastrar(SignupMode.OPEN);

        assertThat(passos).containsExactly("inserir na transacao", "consentir TERMS test-politica-v1",
                "auditar na transacao", "ler o perfil na transacao", "publicar");
        assertThat(r.email()).isEqualTo(GRAVADO);
        assertThat(r.roles()).containsExactly("USER");
        NovoUsuario gravado = gravados.get(0);
        assertThat(gravado.id()).isEqualTo(r.id());
        assertThat(gravado.email()).isEqualTo(DIGITADO);
        assertThat(gravado.passwordHash()).isEqualTo("test-hash");
        assertThat(auditados.get(0).acao()).isEqualTo("USER_REGISTERED");
        assertThat(auditados.get(0).idDaEntidade()).isEqualTo(r.id());
        assertThat(publicados).singleElement()
                .isInstanceOfSatisfying(UserRegistered.class, e -> assertThat(e.userId()).isEqualTo(r.id()));
    }

    @Test
    void deve_travar_antes_de_conferir_e_dar_admin_ao_primeiro_usuario() {
        // prova: o primeiro vira ADMIN, atrás da trava · mata: sem trava; sempre USER
        when(usuarios.existeAlgumUsuario()).thenAnswer(i -> !passos.contains("travar"));

        RegisteredUser r = cadastrar(SignupMode.FIRST_USER_ONLY);

        assertThat(r.roles()).containsExactly("USER", "ADMIN");
        assertThat(passos).startsWith("travar", "inserir na transacao");
    }

    @Test
    void deve_recusar_o_segundo_cadastro_quando_o_modo_e_do_primeiro_usuario() {
        // prova: fechado depois do primeiro · mata: conferência removida ou invertida
        when(usuarios.existeAlgumUsuario()).thenReturn(true);

        assertThatThrownBy(() -> cadastrar(SignupMode.FIRST_USER_ONLY)).isInstanceOf(AcessoProibidoException.class);

        assertThat(gravados).isEmpty();
        assertThat(publicados).isEmpty();
    }
}
