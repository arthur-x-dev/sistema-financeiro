package com.fintrack.integrations.infrastructure.aggregator;

import com.fintrack.integrations.infrastructure.aggregator.http.Enderecos;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * As recusas de partida do agregador (Fase 3, seções 3.3 e 3.4). Sem provedor, nada é conferido. A recusa diz o nome da
 * variável e nunca o valor. Os adaptadores são conhecidos só pelo id.
 */
public final class EscolhaDoAgregador {

    private static final Logger LOG = LoggerFactory.getLogger(EscolhaDoAgregador.class);
    private static final String SIMULADO = "simulado";
    private static final String PREFIXO = "fintrack.integrations.";
    private static final String SEGREDO_DO_WEBHOOK = "FINTRACK_WEBHOOK_SECRET_SIMULADO";
    private static final int MINIMO_DO_SEGREDO = 32;

    private EscolhaDoAgregador() {
    }

    /**
     * Confere a configuração do provedor escolhido.
     *
     * @param propriedade valor de uma propriedade, ou vazio
     * @param producao    se o perfil {@code prod} está ativo
     * @throws IllegalStateException quando a partida não pode seguir
     */
    public static void conferir(Function<String, String> propriedade, boolean producao) {
        String provedor = propriedade.apply(PREFIXO + "aggregator.provider");
        if (provedor.isBlank()) {
            return;
        }
        if (!SIMULADO.equals(provedor)) {
            throw new IllegalStateException("FINTRACK_AGGREGATOR_PROVIDER com um provedor desconhecido");
        }
        if (producao && !"true".equals(propriedade.apply(PREFIXO + "aggregator.allow-simulated"))) {
            throw new IllegalStateException(
                    "FINTRACK_AGGREGATOR_ALLOW_SIMULATED precisa ser true para o simulado em prod");
        }
        if (Enderecos.base(propriedade.apply(PREFIXO + "aggregator.base-url")).isEmpty()) {
            throw new IllegalStateException("FINTRACK_AGGREGATOR_BASE_URL ausente ou fora da forma: "
                    + "http ou https, com host, sem caminho, credencial, consulta nem fragmento");
        }
        exigir(propriedade.apply(PREFIXO + "aggregator.client-id"), "FINTRACK_AGGREGATOR_CLIENT_ID");
        exigir(propriedade.apply(PREFIXO + "aggregator.client-secret"), "FINTRACK_AGGREGATOR_CLIENT_SECRET");
        exigirSegredo(propriedade.apply(PREFIXO + "webhook.simulado.secret"), SEGREDO_DO_WEBHOOK);
        String anterior = propriedade.apply(PREFIXO + "webhook.simulado.previous-secret");
        if (!anterior.isBlank()) {
            exigirSegredo(anterior, SEGREDO_DO_WEBHOOK + "_PREVIOUS");
        }
        // o formato das chaves e a ativa são do cofre; aqui só se exige que ele exista
        exigir(propriedade.apply(PREFIXO + "crypto.keys"), "FINTRACK_CRYPTO_KEYS");
        LOG.warn("agregador bancario simulado ligado: contas e transacoes sao ficticias");
    }

    private static void exigir(String valor, String variavel) {
        if (valor.isBlank()) {
            throw new IllegalStateException(variavel + " ausente");
        }
    }

    private static void exigirSegredo(String valor, String variavel) {
        if (valor.isBlank() || valor.length() < MINIMO_DO_SEGREDO) {
            throw new IllegalStateException(variavel + " ausente ou com menos de " + MINIMO_DO_SEGREDO
                    + " caracteres");
        }
    }
}
