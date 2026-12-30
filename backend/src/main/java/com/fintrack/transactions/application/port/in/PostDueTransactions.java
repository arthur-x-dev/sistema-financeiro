package com.fintrack.transactions.application.port.in;

/**
 * Efetiva as pendentes de todas as pessoas cujo dia chegou no fuso de cada uma, somando-as ao saldo. Quem não está ativo
 * fica para quando voltar, e a que falha, para a próxima rodada.
 */
public interface PostDueTransactions {

    /** Quantas foram efetivadas. */
    int postDue();
}
