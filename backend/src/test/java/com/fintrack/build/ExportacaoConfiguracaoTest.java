package com.fintrack.build;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.Repo;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

/** M-0014: a exportação é atendida a cada minuto fora da suíte e nunca sozinha dentro dela. */
class ExportacaoConfiguracaoTest {

    private static Object cron(String arquivo) {
        Map<String, Object> no = new Yaml().load(Repo.ler(Repo.backend().resolve("src/main/resources/" + arquivo)));
        for (String chave : new String[] {"fintrack", "exportacao"}) {
            no = filho(no, chave);
        }
        return no.get("cron");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> filho(Map<String, Object> no, String chave) {
        return (Map<String, Object>) no.getOrDefault(chave, new LinkedHashMap<>());
    }

    @Test
    void deve_agendar_a_cada_minuto_na_aplicacao_e_desligar_no_perfil_de_teste() {
        // prova: a agenda adotada · mata: sem agenda; agenda ligada na suíte (o job atenderia o pedido no meio do teste)
        assertThat(cron("application.yml")).isEqualTo("0 * * * * *");
        assertThat(cron("application-test.yml")).isEqualTo("-");
    }
}
