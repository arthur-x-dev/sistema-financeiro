package com.fintrack.transactions.domain;

import com.fintrack.shared.money.Money;

/** O sentido do lançamento: o crédito soma ao saldo da conta e o débito subtrai, em qualquer tipo de conta. */
public enum Direction {

    CREDIT, DEBIT;

    /** Quanto um lançamento deste sentido e deste valor muda o saldo. */
    public Money effect(Money amount) {
        return this == CREDIT ? amount : new Money(amount.amount().negate(), amount.currency());
    }
}
