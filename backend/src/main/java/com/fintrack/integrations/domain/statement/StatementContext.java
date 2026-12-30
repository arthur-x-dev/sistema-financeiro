package com.fintrack.integrations.domain.statement;

import com.fintrack.shared.money.CurrencyCode;
import java.time.ZoneId;
import java.util.UUID;

/**
 * O que o arquivo não diz.
 *
 * @param accountId conta local que recebe o extrato
 * @param currency moeda dessa conta
 * @param zone fuso da pessoa
 * @param csv layout informado pela pessoa; nulo no OFX
 */
public record StatementContext(UUID accountId, CurrencyCode currency, ZoneId zone, CsvLayout csv) {
}
