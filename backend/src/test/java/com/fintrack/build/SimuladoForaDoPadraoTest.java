package com.fintrack.build;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.Repo;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** M-0060, Fase 3 seção 3.4, item 5: nada no repositório liga o simulado sozinho. */
class SimuladoForaDoPadraoTest {

    private static final Pattern LIGA = Pattern.compile("(?im)^(?!\\s*#).*("
            + "FINTRACK_AGGREGATOR_PROVIDER\\s*(=|:-|:)\\s*[\"']?[a-z]"
            + "|FINTRACK_AGGREGATOR_ALLOW_SIMULATED\\s*(=|:\\s|:-|:)\\s*[\"']?true"
            + "|^\\s*(provider|allow-simulated)\\s*:\\s*[\"']?(simulado|true))");

    private static List<Path> arquivos() throws IOException {
        List<Path> arquivos = new ArrayList<>();
        try (Stream<Path> recursos = Files.list(Repo.backend().resolve("src/main/resources"))) {
            recursos.filter(p -> p.getFileName().toString().matches("application.*\\.yml")).forEach(arquivos::add);
        }
        Path raiz = Repo.backend().getParent();
        arquivos.add(raiz.resolve("docker-compose.yml"));
        arquivos.add(raiz.resolve(".env.example"));
        return arquivos;
    }

    @Test
    void deve_morder_as_formas_que_ligariam_o_simulado() {
        // prova: a varredura não é cega · mata: padrão que não casa com nada
        assertThat(List.of("FINTRACK_AGGREGATOR_PROVIDER=simulado",
                "      FINTRACK_AGGREGATOR_PROVIDER: ${FINTRACK_AGGREGATOR_PROVIDER:-simulado}",
                "      provider: ${FINTRACK_AGGREGATOR_PROVIDER:simulado}", "    provider: simulado",
                "FINTRACK_AGGREGATOR_ALLOW_SIMULATED=true",
                "    allow-simulated: ${FINTRACK_AGGREGATOR_ALLOW_SIMULATED:true}"))
                .allSatisfy(linha -> assertThat(LIGA.matcher(linha).find()).as(linha).isTrue());
        assertThat(List.of("FINTRACK_AGGREGATOR_PROVIDER=", "    provider: ${FINTRACK_AGGREGATOR_PROVIDER:}",
                "    allow-simulated: ${FINTRACK_AGGREGATOR_ALLOW_SIMULATED:false}",
                "      FINTRACK_AGGREGATOR_PROVIDER: ${FINTRACK_AGGREGATOR_PROVIDER:-}"))
                .allSatisfy(linha -> assertThat(LIGA.matcher(linha).find()).as(linha).isFalse());
    }

    @Test
    void deve_nao_trazer_o_simulado_como_valor_nem_padrao() throws IOException {
        // prova: yml, compose e .env.example · mata: padrão preenchido em algum deles
        for (Path arquivo : arquivos()) {
            assertThat(LIGA.matcher(Repo.ler(arquivo)).find()).as(arquivo.getFileName().toString()).isFalse();
        }
    }

    @Test
    void deve_ler_o_agregador_das_variaveis_de_ambiente_com_padrao_vazio() {
        // prova: os nomes da seção 3.3 · mata: outro nome; padrão preenchido
        String yml = Repo.ler(Repo.backend().resolve("src/main/resources/application.yml"));

        assertThat(yml).contains("${FINTRACK_AGGREGATOR_PROVIDER:}", "${FINTRACK_AGGREGATOR_BASE_URL:}",
                "${FINTRACK_AGGREGATOR_CLIENT_ID:}", "${FINTRACK_AGGREGATOR_CLIENT_SECRET:}",
                "${FINTRACK_WEBHOOK_SECRET_SIMULADO:}", "${FINTRACK_WEBHOOK_SECRET_SIMULADO_PREVIOUS:}");
        assertThat(yml).containsPattern("\\$\\{FINTRACK_AGGREGATOR_ALLOW_SIMULATED:(false)?\\}");
    }
}
