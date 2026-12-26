package com.fintrack.auth.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import com.fintrack.auth.application.port.in.Login;
import com.fintrack.auth.application.port.in.LoginCommand;
import com.fintrack.auth.application.port.in.Logout;
import com.fintrack.auth.application.port.in.LogoutCommand;
import com.fintrack.auth.application.port.in.Refresh;
import com.fintrack.auth.application.port.in.RefreshCommand;
import com.fintrack.auth.application.port.in.ForgotPasswordCommand;
import com.fintrack.auth.application.port.in.RequestPasswordReset;
import com.fintrack.auth.application.port.in.ResetPassword;
import com.fintrack.auth.application.port.in.ResetPasswordCommand;
import com.fintrack.auth.application.port.out.AccessTokenIssuer;
import com.fintrack.auth.application.port.out.BloqueioDeLogin;
import com.fintrack.auth.application.port.out.LimiteDeTaxa;
import com.fintrack.auth.application.port.out.RefreshTokenStore;
import com.fintrack.shared.audit.TrilhaDeAuditoria;
import com.fintrack.testsupport.ChaveJwtDeTeste;
import com.fintrack.testsupport.JwtForge;
import com.fintrack.testsupport.TestClock;
import com.fintrack.users.application.port.in.FindActiveUser;
import com.fintrack.users.application.port.in.VerifyCredentials;
import java.security.KeyPair;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

/** M-0007, a fiação do {@code auth} sem subir o Spring: o que cada fábrica entrega e o que a partida recusa. */
@Tag("seguranca")
class AuthConfigTest {

    private final KeyPair par = JwtForge.novoParEs256();

    @Test
    void deve_entregar_o_emissor_que_assina_com_a_chave_configurada_quando_chave_e_kid_servem() {
        // prova: o bean é o emissor da chave dada · mata: fábrica que devolve nulo; recusar configuração boa
        AccessTokenIssuer emissor = new AuthConfig.ComBanco()
                .accessTokenIssuer(ChaveJwtDeTeste.emBase64(par), "test-kid");

        String jwt = emissor.issue(UUID.randomUUID(), List.of("USER"), UUID.randomUUID(), Instant.EPOCH,
                Instant.EPOCH.plusSeconds(900));

        assertThat(JwtForge.verificaEs256(par, jwt)).isTrue();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = "  ")
    void deve_recusar_a_partida_com_o_nome_da_variavel_quando_o_kid_falta(String kid) {
        // prova: a mensagem diz o que arrumar · mata: não conferir o kid (ou só o nulo, ou só o branco)
        assertThatThrownBy(() -> AuthConfig.emissor(ChaveJwtDeTeste.emBase64(par), kid))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("FINTRACK_JWT_KEY_ID");
    }

    @Test
    void deve_recusar_a_partida_com_o_nome_da_variavel_quando_a_chave_nao_serve() {
        // prova: a mensagem diz o que arrumar · mata: deixar subir a IllegalArgumentException sem o nome da variável
        assertThatThrownBy(() -> AuthConfig.emissor("", "test-kid"))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("FINTRACK_JWT_PRIVATE_KEY")
                .hasCauseInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void deve_entregar_o_armazenamento_e_o_caso_de_uso_quando_ha_banco() {
        // prova: as duas fábricas montam os objetos · mata: fábrica que devolve nulo
        AuthConfig.ComBanco config = new AuthConfig.ComBanco();

        RefreshTokenStore tokens = config.refreshTokenStore(mock(JdbcTemplate.class));
        Login login = config.login(mock(VerifyCredentials.class), tokens, mock(AccessTokenIssuer.class),
                mock(TrilhaDeAuditoria.class), new TestClock(), mock(PlatformTransactionManager.class),
                mock(LimiteDeTaxa.class), mock(BloqueioDeLogin.class));

        assertThat(tokens).isNotNull();
        assertThat(login).isNotNull();
    }

    @Test
    void deve_entregar_o_refresh_que_funciona_com_banco_e_o_que_so_lanca_no_contrato() {
        // prova: M-0008, as duas fábricas · mata: fábrica nula; stub do openapi que devolve sessão
        Refresh real = new AuthConfig.ComBanco().refresh(mock(FindActiveUser.class), mock(RefreshTokenStore.class),
                mock(AccessTokenIssuer.class), mock(TrilhaDeAuditoria.class), new TestClock(),
                mock(PlatformTransactionManager.class));
        Refresh semBanco = new AuthConfig.SemBanco().refresh();

        assertThat(real).isNotNull();
        assertThatThrownBy(() -> semBanco.refresh(new RefreshCommand("test-refresh", "203.0.113.7")))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void deve_entregar_um_login_que_so_lanca_quando_o_perfil_e_o_do_contrato() {
        // prova: no openapi o controller existe e o caso de uso não funciona · mata: fábrica nula; login que aceita
        Login login = new AuthConfig.SemBanco().login();

        assertThat(login).isNotNull();
        assertThatThrownBy(() -> login.login(new LoginCommand("test@exemplo.com", "test-senha", "203.0.113.7")))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void deve_entregar_redefinicao_que_so_lanca_quando_o_perfil_e_o_do_contrato() {
        // prova: M-0011, no openapi o controller existe e o caso de uso não funciona · mata: fábrica nula; stub que aceita
        RequestPasswordReset pedido = new AuthConfig.SemBanco().requestPasswordReset();
        ResetPassword redefinicao = new AuthConfig.SemBanco().resetPassword();

        assertThatThrownBy(() -> pedido.request(new ForgotPasswordCommand("test@exemplo.com", "203.0.113.7")))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> redefinicao.reset(
                new ResetPasswordCommand("test-token", "test-senha-nova-123", "203.0.113.7")))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void deve_entregar_um_logout_que_so_lanca_quando_o_perfil_e_o_do_contrato() {
        // prova: M-0009, no openapi o controller existe e o caso de uso não funciona · mata: fábrica nula; stub que aceita
        Logout logout = new AuthConfig.SemBanco().logout();

        assertThatThrownBy(() -> logout.logout(new LogoutCommand(UUID.randomUUID(), UUID.randomUUID(), Instant.EPOCH,
                "test-refresh", "203.0.113.7"))).isInstanceOf(UnsupportedOperationException.class);
    }
}
