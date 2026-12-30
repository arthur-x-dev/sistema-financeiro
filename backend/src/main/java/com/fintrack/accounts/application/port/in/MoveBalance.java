package com.fintrack.accounts.application.port.in;

import com.fintrack.shared.money.Money;
import java.util.UUID;

/**
 * Para os outros módulos: soma {@code delta}, que pode ser negativo e está na moeda da conta, ao saldo de uma conta viva
 * da pessoa, dentro da transação de banco de quem chama. A versão da conta não sobe.
 *
 * <p>Saldo que passa do que o banco guarda lança {@code ConflitoException}.
 */
public interface MoveBalance {

    /** {@code false} se não havia conta viva do dono com este id, e então nada mudou. */
    boolean move(UUID userId, UUID accountId, Money delta);
}
