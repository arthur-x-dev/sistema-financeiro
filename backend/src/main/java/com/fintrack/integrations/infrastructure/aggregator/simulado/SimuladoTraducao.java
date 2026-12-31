package com.fintrack.integrations.infrastructure.aggregator.simulado;

import com.fintrack.integrations.domain.ConnectionStatus;
import com.fintrack.integrations.domain.port.ConnectionCredential;
import com.fintrack.integrations.domain.port.ConnectionStart;
import com.fintrack.integrations.domain.port.ConnectionState;
import com.fintrack.integrations.domain.port.ExternalAccount;
import com.fintrack.integrations.domain.port.ExternalTransaction;
import com.fintrack.integrations.domain.port.Handoff;
import com.fintrack.integrations.domain.port.InvalidPayloadException;
import com.fintrack.integrations.infrastructure.aggregator.http.Enderecos;
import com.fintrack.shared.money.CurrencyCode;
import com.fintrack.shared.money.Money;
import java.math.BigDecimal;
import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;

/** Do formato do contrato simulado para o modelo da casa (docs/integrations.md, seção 3). */
final class SimuladoTraducao {

    private static final Pattern DINHEIRO = Pattern.compile("-?[0-9]{1,15}(\\.[0-9]{1,4})?");
    private static final Pattern QUATRO_DIGITOS = Pattern.compile("[0-9]{4}");
    /** Vai num cabeçalho: só ASCII visível. */
    private static final Pattern CREDENCIAL = Pattern.compile("[\\x21-\\x7E]{1,512}");
    private static final int MAXIMO_DE_TEXTO = 100;
    private static final int MAXIMO_DE_CONTAS = 100;

    private SimuladoTraducao() {
    }

    static ConnectionStart inicio(JsonNode corpo) {
        String referencia = Campos.id(corpo, "connectionId");
        return new ConnectionStart(referencia, credencial(Campos.texto(corpo, "connectionSecret")),
                handoff(Campos.objeto(corpo.get("handoff"))));
    }

    static ConnectionCredential credencial(String valor) {
        if (valor == null || !CREDENCIAL.matcher(valor).matches()) {
            throw new InvalidPayloadException();
        }
        return new ConnectionCredential(valor);
    }

    private static Handoff handoff(JsonNode no) {
        Instant prazo = Campos.instante(no, "expiresAt");
        return switch (Campos.texto(no, "type")) {
            case "REDIRECT" -> {
                // o front redireciona para ele: só http ou https
                URI endereco = Enderecos.daWeb(Campos.texto(no, "url")).orElseThrow(InvalidPayloadException::new);
                yield new Handoff(Handoff.Type.REDIRECT, endereco, null, prazo);
            }
            case "WIDGET" -> {
                String token = Campos.texto(no, "token");
                if (token.isEmpty()) {
                    throw new InvalidPayloadException();
                }
                yield new Handoff(Handoff.Type.WIDGET, null, token, prazo);
            }
            default -> throw new InvalidPayloadException();
        };
    }

    static ConnectionState estado(JsonNode corpo) {
        ConnectionStatus estado = switch (Campos.texto(corpo, "status")) {
            case "PENDING" -> ConnectionStatus.PENDING;
            case "ACTIVE" -> ConnectionStatus.ACTIVE;
            case "EXPIRED" -> ConnectionStatus.EXPIRED;
            case "REVOKED" -> ConnectionStatus.REVOKED;
            default -> throw new InvalidPayloadException();
        };
        String prazo = Campos.opcional(corpo, "consentExpiresAt");
        if (prazo == null && (estado == ConnectionStatus.ACTIVE || estado == ConnectionStatus.EXPIRED)) {
            throw new InvalidPayloadException();
        }
        return new ConnectionState(estado, prazo == null ? null : Campos.instante(prazo));
    }

    /** Uma conta inválida invalida a resposta: conta que some em silêncio é pior que sincronização parada. */
    static List<ExternalAccount> contas(JsonNode corpo) {
        JsonNode itens = Campos.lista(corpo, "items");
        if (itens.size() > MAXIMO_DE_CONTAS) {
            throw new InvalidPayloadException();
        }
        List<ExternalAccount> contas = new ArrayList<>(itens.size());
        for (JsonNode item : itens.values()) {
            contas.add(conta(Campos.objeto(item)));
        }
        return List.copyOf(contas);
    }

    private static ExternalAccount conta(JsonNode item) {
        ExternalAccount.Type tipo = switch (Campos.texto(item, "type")) {
            case "checking" -> ExternalAccount.Type.CHECKING;
            case "savings" -> ExternalAccount.Type.SAVINGS;
            case "credit_card" -> ExternalAccount.Type.CREDIT_CARD;
            case "investment" -> ExternalAccount.Type.INVESTMENT;
            default -> ExternalAccount.Type.OTHER;
        };
        String digitos = Campos.opcional(item, "lastFour");
        if (digitos != null && !QUATRO_DIGITOS.matcher(digitos).matches()) {
            throw new InvalidPayloadException();
        }
        CurrencyCode moeda = moeda(item);
        String informado = Campos.opcional(item, "balance");
        Money saldo = null;
        if (informado != null) {
            BigDecimal valor = decimal(informado);
            // no cartão o provedor manda a dívida, positiva quando a pessoa deve
            saldo = dinheiro(tipo == ExternalAccount.Type.CREDIT_CARD ? valor.negate() : valor, moeda);
        }
        return new ExternalAccount(Campos.id(item, "accountId"), tipo,
                Campos.texto(item, "name", MAXIMO_DE_TEXTO), digitos, moeda, saldo);
    }

    static ExternalTransaction transacao(JsonNode no) {
        JsonNode item = Campos.objeto(no);
        ExternalTransaction.Status estado = switch (Campos.texto(item, "status")) {
            case "pending" -> ExternalTransaction.Status.PENDING;
            case "posted" -> ExternalTransaction.Status.POSTED;
            default -> throw new InvalidPayloadException();
        };
        BigDecimal valor = decimal(Campos.texto(item, "amount"));
        if (valor.signum() == 0) {
            throw new InvalidPayloadException();
        }
        String estabelecimento = Campos.opcional(item, "merchantName");
        return new ExternalTransaction(Campos.id(item, "transactionId"), Campos.id(item, "accountId"),
                dinheiro(valor.abs(), moeda(item)),
                valor.signum() < 0 ? ExternalTransaction.Direction.DEBIT : ExternalTransaction.Direction.CREDIT,
                estado, Campos.instante(item, "bookedAt"), Campos.texto(item, "description", MAXIMO_DE_TEXTO),
                estabelecimento == null ? null : Campos.limitado(estabelecimento, MAXIMO_DE_TEXTO));
    }

    private static BigDecimal decimal(String texto) {
        if (!DINHEIRO.matcher(texto).matches()) {
            throw new InvalidPayloadException();
        }
        return new BigDecimal(texto);
    }

    private static CurrencyCode moeda(JsonNode item) {
        try {
            return new CurrencyCode(Campos.texto(item, "currency"));
        } catch (IllegalArgumentException e) {
            throw new InvalidPayloadException();
        }
    }

    /** Dígito além das casas da moeda é inválido, nunca arredondado. */
    private static Money dinheiro(BigDecimal valor, CurrencyCode moeda) {
        try {
            return new Money(valor, moeda);
        } catch (IllegalArgumentException e) {
            throw new InvalidPayloadException();
        }
    }
}
