package com.fintrack.integrations.infrastructure.aggregator.simulado;

import com.fintrack.integrations.domain.port.InvalidPayloadException;
import com.fintrack.integrations.infrastructure.aggregator.http.Canal;
import com.fintrack.integrations.infrastructure.aggregator.http.Resposta;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** O token de cliente: só em memória, um pedido por vez, trocado quando vence ou quando o provedor o recusa. */
final class SimuladoTokens {

    /** Vai num cabeçalho: só ASCII visível. */
    private static final Pattern FORMA = Pattern.compile("[\\x21-\\x7E]{1,2048}");
    private static final long VALIDADE_MAXIMA = 86_400;

    private final String clientId;
    private final String clientSecret;
    private final Clock relogio;
    private final JsonMapper json;
    private final ReentrantLock trava = new ReentrantLock();
    private volatile Token atual;

    SimuladoTokens(String clientId, String clientSecret, Clock relogio, JsonMapper json) {
        this.clientId = clientId;
        this.clientSecret = clientSecret;
        this.relogio = relogio;
        this.json = json;
    }

    /** O token guardado, ou um novo se não há, venceu ou é o {@code recusado}. */
    Token obter(Canal canal, Token recusado) {
        Token guardado = atual;
        if (serve(guardado, recusado)) {
            return guardado;
        }
        trava.lock();
        try {
            // outra thread pode ter renovado enquanto esta esperava
            if (!serve(atual, recusado)) {
                atual = pedir(canal);
            }
            return atual;
        } finally {
            trava.unlock();
        }
    }

    private boolean serve(Token token, Token recusado) {
        return token != null && token != recusado && relogio.instant().isBefore(token.venceEm);
    }

    private Token pedir(Canal canal) {
        Instant pedidoEm = relogio.instant();
        Resposta resposta = canal.enviar("POST", "/sim/v1/token", Map.of(),
                json.writeValueAsBytes(Map.of("clientId", clientId, "clientSecret", clientSecret)));
        if (resposta.status() != 200) {
            throw SimuladoErros.de(SimuladoErros.Rota.TOKEN, resposta, json);
        }
        JsonNode corpo = Campos.objeto(json, resposta.corpo());
        String valor = Campos.texto(corpo, "accessToken");
        JsonNode validade = corpo.get("expiresIn");
        if (!FORMA.matcher(valor).matches() || !"Bearer".equals(Campos.texto(corpo, "tokenType"))
                || validade == null || !validade.isIntegralNumber() || !validade.canConvertToLong()
                || validade.longValue() <= 0) {
            throw new InvalidPayloadException();
        }
        return new Token(valor, pedidoEm.plusSeconds(Math.min(validade.longValue(), VALIDADE_MAXIMA)));
    }

    /** Sem {@code toString} com o valor, e comparado por identidade. */
    static final class Token {

        private final String valor;
        private final Instant venceEm;

        private Token(String valor, Instant venceEm) {
            this.valor = valor;
            this.venceEm = venceEm;
        }

        String cabecalho() {
            return "Bearer " + valor;
        }
    }
}
