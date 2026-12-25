package com.fintrack.shared;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.IntegrationTest;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.yaml.snakeyaml.Yaml;

/**
 * ADR-0001 seção 2 (logs) e ADR-0002 B15: log em JSON, com {@code correlationId} do MDC, e dado pessoal mascarado.
 * Aqui só a ligação: o encoder JSON está no pipeline do Logback, o MDC chega ao JSON, e a função
 * {@code Mascaramento.mascarar} (testada caso a caso em {@code MascaramentoTest}) é aplicada à mensagem e à
 * mensagem de exceção. O valor original nunca aparece na saída.
 */
@IntegrationTest
@Tag("observabilidade")
@ExtendWith(OutputCaptureExtension.class)
class LogMascaramentoIT {

    private static final Logger LOG = LoggerFactory.getLogger("com.fintrack.testes.mascaramento");

    record Pessoa(String nome, String email, String cpf, String numeroConta, String numeroCartao,
            String accessToken, String authorization) {
    }

    @Test
    void deve_mascarar_todos_os_campos_sensiveis_e_manter_os_demais_quando_loga_um_dto_inteiro(CapturedOutput saida) {
        // dado
        String marcador = "marcador-dto";
        Pessoa dto = new Pessoa("Fulana Teste", "test.beltrana@exemplo.test", "529.982.247-25", "24680-1",
                "5555 5555 5555 4444", "test-token-0987654321zyx", "Bearer test-bearer-abcdefghijklmnop");

        // quando
        LOG.info("{} dto={}", marcador, dto);

        // então
        assertThat(saida.getAll()).contains(marcador).contains("Fulana Teste")
                .doesNotContain("test.beltrana@exemplo.test", "529.982.247-25", "24680-1", "5555 5555 5555 4444",
                        "test-token-0987654321zyx", "test-bearer-abcdefghijklmnop");
    }

    @Test
    void deve_mascarar_o_valor_sensivel_quando_ele_esta_na_mensagem_de_uma_excecao(CapturedOutput saida) {
        // dado
        String marcador = "marcador-excecao";
        var erro = new IllegalStateException("usuário test.ciclano@exemplo.test com cartão 5105 1051 0510 5100");

        // quando
        LOG.error(marcador + " falhou", erro);

        // então
        assertThat(saida.getAll()).contains(marcador).contains("IllegalStateException")
                .doesNotContain("test.ciclano@exemplo.test", "5105 1051 0510 5100");
    }

    @Test
    void deve_preservar_o_que_nao_e_sensivel_quando_a_mensagem_tem_numeros_e_valores(CapturedOutput saida) {
        // dado
        String marcador = "marcador-numeros";

        // quando
        LOG.info("{} pedido 12345 no valor de 10.00 BRL para a cliente Fulana", marcador);

        // então: máscara que apaga tudo não serve para diagnosticar nada
        assertThat(saida.getAll()).contains("pedido 12345 no valor de 10.00 BRL para a cliente Fulana");
    }

    @Test
    @SuppressWarnings("unchecked")
    void deve_emitir_json_com_message_e_correlation_id_do_mdc_quando_loga_com_o_mdc_preenchido(CapturedOutput saida) {
        // dado
        String marcador = "marcador-json";
        // M-0030: os 16 primeiros dígitos deste UUID parecem um cartão; sorteado, o defeito aparecia uma vez em centenas
        String correlationId = "72298592-1365-4387-b7e6-d4730c4cb3de";

        // quando
        MDC.put("correlationId", correlationId);
        try {
            LOG.info("{} evento de teste", marcador);
        } finally {
            MDC.remove("correlationId");
        }

        // então
        String linha = saida.getAll().lines().filter(l -> l.contains(marcador)).findFirst().orElseThrow();
        assertThat(linha.trim()).startsWith("{").endsWith("}");
        Object json = new Yaml().load(linha);
        assertThat(json).isInstanceOf(Map.class);
        assertThat(acharValor(json, "correlationId")).as("correlationId em qualquer nível do JSON").isEqualTo(correlationId);
        assertThat(json.toString()).contains(marcador);
    }

    /** Procura a chave em qualquer nível: o formato do encoder (plano, ECS, logstash) não é o assunto aqui. */
    private static Object acharValor(Object no, String chave) {
        if (no instanceof Map<?, ?> m) {
            if (m.containsKey(chave)) {
                return m.get(chave);
            }
            for (Object v : m.values()) {
                Object achado = acharValor(v, chave);
                if (achado != null) {
                    return achado;
                }
            }
        }
        return null;
    }
}
