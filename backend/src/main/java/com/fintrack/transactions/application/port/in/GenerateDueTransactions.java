package com.fintrack.transactions.application.port.in;

/** Cria as transações das recorrências cujo dia chegou no fuso de cada pessoa. */
public interface GenerateDueTransactions {

    /** Quantas transações foram criadas nesta rodada. */
    int generateDue();
}
