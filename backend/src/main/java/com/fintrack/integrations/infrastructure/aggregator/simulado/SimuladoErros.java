package com.fintrack.integrations.infrastructure.aggregator.simulado;

import com.fintrack.integrations.domain.port.BankConnectorException;
import com.fintrack.integrations.domain.port.ConsentExpiredException;
import com.fintrack.integrations.domain.port.ConsentRevokedException;
import com.fintrack.integrations.domain.port.InvalidPayloadException;
import com.fintrack.integrations.domain.port.ProviderUnavailableException;
import com.fintrack.integrations.infrastructure.aggregator.http.Resposta;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** A tabela de erros de docs/integrations.md, seção 4. Só o {@code code} do corpo conta. */
final class SimuladoErros {

    /** O mesmo código quer dizer coisas diferentes conforme a rota. */
    enum Rota {
        TOKEN, INICIO, ESTADO, CONTAS, TRANSACOES, REVOGACAO
    }

    private SimuladoErros() {
    }

    static BankConnectorException de(Rota rota, Resposta resposta, JsonMapper json) {
        int status = resposta.status();
        if (status >= 500 && status <= 599) {
            return new ProviderUnavailableException(resposta.espera());
        }
        String codigo = codigo(resposta, json);
        boolean consulta = rota == Rota.CONTAS || rota == Rota.TRANSACOES;
        if (status == 429 && "too_many_requests".equals(codigo)) {
            return new ProviderUnavailableException(resposta.espera());
        }
        if (status == 401 && ("invalid_client".equals(codigo) || "invalid_token".equals(codigo))) {
            return new ProviderUnavailableException();
        }
        if (status == 403 && "consent_expired".equals(codigo) && consulta) {
            return new ConsentExpiredException();
        }
        if (status == 403 && "consent_revoked".equals(codigo) && (consulta || rota == Rota.INICIO)) {
            return new ConsentRevokedException();
        }
        if (desconhecida(status, codigo) && (consulta || rota == Rota.ESTADO)) {
            return new ConsentRevokedException();
        }
        return new InvalidPayloadException();
    }

    static boolean tokenVencido(Resposta resposta, JsonMapper json) {
        return resposta.status() == 401 && "invalid_token".equals(codigo(resposta, json));
    }

    /** Só com o {@code code}: um 404 sem ele pode ser endereço errado. */
    static boolean conexaoDesconhecida(Resposta resposta, JsonMapper json) {
        return desconhecida(resposta.status(), codigo(resposta, json));
    }

    private static boolean desconhecida(int status, String codigo) {
        return status == 404 && "connection_not_found".equals(codigo);
    }

    private static String codigo(Resposta resposta, JsonMapper json) {
        try {
            JsonNode codigo = json.readTree(resposta.corpo()).get("code");
            return codigo != null && codigo.isString() ? codigo.stringValue() : null;
        } catch (JacksonException e) {
            return null;
        }
    }
}
