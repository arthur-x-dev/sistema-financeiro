package com.fintrack.auth.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.auth.application.port.in.PurgeExpiredTokens.Expurgo;
import com.fintrack.auth.application.port.out.AccessTokensRevogados;
import com.fintrack.auth.application.port.out.PasswordResetTokenStore;
import com.fintrack.auth.application.port.out.RefreshTokenStore;
import com.fintrack.testsupport.TestClock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

/** M-0009, o expurgo: com que limite cada tabela é chamada, até quando insiste e o que conta. */
class PurgeExpiredTokensServiceTest {

    private final List<String> chamadas = new ArrayList<>();

    private <T> T loteado(Class<T> porta, String metodo, Integer... respostas) {
        Deque<Integer> fila = new ArrayDeque<>(List.of(respostas));
        return Mockito.mock(porta, chamada -> {
            assertThat(chamada.getMethod().getName()).isEqualTo(metodo);
            Instant ate = chamada.getArgument(0);
            int maximo = chamada.getArgument(1);
            chamadas.add(porta.getSimpleName() + " " + ate + " " + maximo);
            return fila.isEmpty() ? 0 : fila.pop();
        });
    }

    @Test
    void deve_apagar_em_lotes_ate_nao_sobrar_com_um_minuto_de_folga_e_somar_cada_tabela() {
        // prova: limite = agora - 1 min, lote de 500, repete até 0 · mata: uma só passada; parar no lote incompleto
        // (no refresh o lote é de famílias e a resposta é de linhas); limite sem a folga; contagens trocadas
        var acessos = loteado(AccessTokensRevogados.class, "apagarVencidos", 500, 500, 3);
        var refresh = loteado(RefreshTokenStore.class, "apagarFamiliasVencidas", 2, 7);
        var senha = loteado(PasswordResetTokenStore.class, "apagarVencidos", 1);
        String limite = TestClock.INICIO.minus(Duration.ofMinutes(1)).toString();

        Expurgo expurgo = new PurgeExpiredTokensService(acessos, refresh, senha, new TestClock()).purge();

        assertThat(expurgo).isEqualTo(new Expurgo(1003, 9, 1));
        assertThat(chamadas).filteredOn(c -> c.startsWith("AccessTokensRevogados")).hasSize(4)
                .containsOnly("AccessTokensRevogados " + limite + " 500");
        assertThat(chamadas).filteredOn(c -> c.startsWith("RefreshTokenStore")).hasSize(3)
                .containsOnly("RefreshTokenStore " + limite + " 500");
        assertThat(chamadas).filteredOn(c -> c.startsWith("PasswordResetTokenStore")).hasSize(2)
                .containsOnly("PasswordResetTokenStore " + limite + " 500");
    }
}
