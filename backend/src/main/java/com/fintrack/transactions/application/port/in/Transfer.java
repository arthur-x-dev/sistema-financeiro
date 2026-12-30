package com.fintrack.transactions.application.port.in;

import java.util.UUID;

/** As duas pernas de uma transferência; o {@code toString} de cada uma não traz valor nem texto. */
public record Transfer(UUID transferGroupId, Transaction debit, Transaction credit) {
}
