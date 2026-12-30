package com.fintrack.integrations.domain.statement;

import com.fintrack.integrations.domain.port.ExternalTransaction;
import com.fintrack.shared.money.CurrencyCode;
import java.util.List;

/** O extrato lido: a moeda, as transações na ordem do arquivo e as linhas recusadas. */
public record Statement(CurrencyCode currency, List<ExternalTransaction> items, List<LineError> errors) {

    public Statement {
        items = List.copyOf(items);
        errors = List.copyOf(errors);
    }
}
