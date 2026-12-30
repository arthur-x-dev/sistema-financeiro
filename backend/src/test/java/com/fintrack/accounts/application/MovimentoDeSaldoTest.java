package com.fintrack.accounts.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fintrack.accounts.application.port.in.MoveBalance;
import com.fintrack.accounts.application.port.out.AccountStore;
import com.fintrack.accounts.application.port.out.InstitutionStore;
import com.fintrack.shared.audit.TrilhaDeAuditoria;
import com.fintrack.shared.money.Money;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.support.TransactionOperations;

/** M-0049: a porta que move o saldo, na aplicação de {@code accounts}. O SQL é do {@code SaldoConcorrenteIT}. */
class MovimentoDeSaldoTest {

    private static final Instant AGORA = Instant.parse("2026-03-04T05:06:07Z");

    @Test
    void deve_repassar_o_movimento_com_a_hora_do_relogio_e_devolver_se_havia_conta_viva() {
        // prova: o que chega ao banco e a resposta · mata: true fixo; delta trocado; Instant.now(); trilha por
        // movimento
        AccountStore contas = mock(AccountStore.class);
        TrilhaDeAuditoria trilha = mock(TrilhaDeAuditoria.class);
        MoveBalance saldo = new AccountService(contas, mock(InstitutionStore.class), trilha,
                Clock.fixed(AGORA, ZoneOffset.UTC), TransactionOperations.withoutTransaction(),
                mock(ApplicationEventPublisher.class));
        UUID dono = UUID.randomUUID();
        UUID conta = UUID.randomUUID();
        Money delta = Money.of("-3.00", "BRL");
        when(contas.move(dono, conta, delta, AGORA)).thenReturn(true);

        assertThat(saldo.move(dono, conta, delta)).isTrue();
        assertThat(saldo.move(dono, dono, delta)).isFalse();

        verify(contas).move(dono, conta, delta, AGORA);
        verifyNoInteractions(trilha);
    }
}
