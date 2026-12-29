package com.fintrack.build;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.Repo;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

/** M-0015: o expurgo das contas roda de hora em hora fora da suíte e nunca sozinho dentro dela. */
class ExpurgoConfiguracaoTest {

    private static Object cron(String arquivo) {
        Map<String, Object> no = new Yaml().load(Repo.ler(Repo.backend().resolve("src/main/resources/" + arquivo)));
        for (String chave : new String[] {"fintrack", "expurgo-de-contas"}) {
            no = filho(no, chave);
        }
        return no.get("cron");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> filho(Map<String, Object> no, String chave) {
        return (Map<String, Object>) no.getOrDefault(chave, new LinkedHashMap<>());
    }

    @Test
    void deve_agendar_de_hora_em_hora_na_aplicacao_e_desligar_no_perfil_de_teste() {
        // prova: a agenda adotada · mata: sem agenda (ninguém seria expurgado); agenda ligada na suíte
        assertThat(cron("application.yml")).isEqualTo("0 37 * * * *");
        assertThat(cron("application-test.yml")).isEqualTo("-");
    }
}
