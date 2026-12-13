package exemplo.plantadas.reports.application;

import exemplo.plantadas.transactions.application.port.in.TransactionCommand;

/** R6a: reports usa uma porta que não é *Query. */
public class ReportsEscreve {
    TransactionCommand transacoes;
}
