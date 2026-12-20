package com.fintrack.shared;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.Repo;
import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Properties;
import java.util.TreeMap;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * ADR-0002 B20, sobre os arquivos REAIS de {@code src/main/resources}: toda chave de {@code messages.properties}
 * existe em {@code messages_pt_BR} (e em {@code messages_en}, se houver) e vice-versa; os códigos de erro do ADR-0001
 * seção 2 têm {@code problem.<codigo>.title} e {@code .detail}; nada de valor vazio, igual à chave ou com
 * acentuação corrompida. Que cada checagem morde é provado em {@link I18nCompletudeMordeTest}.
 */
class I18nCompletudeTest {

    private static Map<String, Properties> bundlesReais() throws IOException {
        Path recursos = Repo.backend().resolve("src/main/resources");
        Map<String, Properties> bundles = new TreeMap<>();
        try (Stream<Path> arquivos = Files.list(recursos)) {
            for (Path arquivo : arquivos.filter(a -> a.getFileName().toString().matches("messages(_[A-Za-z_]+)?\\.properties"))
                    .toList()) {
                Properties p = new Properties();
                try (Reader leitor = Files.newBufferedReader(arquivo, StandardCharsets.UTF_8)) {
                    p.load(leitor);
                }
                bundles.put(arquivo.getFileName().toString(), p);
            }
        }
        return bundles;
    }

    @Test
    void deve_ter_o_bundle_raiz_e_o_pt_br_quando_a_aplicacao_mostra_mensagem_ao_usuario() throws IOException {
        assertThat(bundlesReais().keySet()).contains("messages.properties", "messages_pt_BR.properties");
    }

    @Test
    void deve_nao_ter_divergencia_quando_os_bundles_reais_sao_comparados() throws IOException {
        assertThat(I18nCompletude.divergencias(bundlesReais())).isEmpty();
    }
}
