package com.fintrack.shared;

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

/**
 * ADR-0002 B20, «nenhuma mensagem ao usuário sem chave»; fase-1, regra 8. Heurística de texto: literal de string
 * com letra acentuada em código de produção (fora de comentário) é mensagem em português que não passou pelo
 * bundle. Limite declarado: mensagem sem acento passa; o que pega o resto é a leitura do diff no confronto.
 */
class SemMensagemSoltaTest {

    private static final Pattern LITERAL_ACENTUADO =
            Pattern.compile("\"[^\"\\n]*[áéíóúâêôãõçÁÉÍÓÚÂÊÔÃÕÇ][^\"\\n]*\"");

    static List<String> literaisSoltos(String fonte) {
        List<String> achados = new ArrayList<>();
        boolean emBloco = false;
        for (String linha : fonte.split("\n", -1)) {
            String t = linha.strip();
            if (emBloco) {
                emBloco = !t.contains("*/");
                continue;
            }
            if (t.startsWith("/*") || t.startsWith("/**")) {
                emBloco = !t.contains("*/");
                continue;
            }
            if (t.startsWith("//") || t.startsWith("*")) {
                continue;
            }
            if (LITERAL_ACENTUADO.matcher(t).find()) {
                achados.add(t);
            }
        }
        return achados;
    }

    @Test
    void deve_nao_ter_texto_em_portugues_embutido_quando_varre_o_codigo_de_producao() throws IOException {
        // dado
        Path raiz = Repo.backend().resolve("src/main/java");
        List<String> soltos = new ArrayList<>();

        // quando
        try (Stream<Path> arquivos = Files.walk(raiz)) {
            for (Path arquivo : arquivos.filter(a -> a.toString().endsWith(".java")).toList()) {
                for (String achado : literaisSoltos(Files.readString(arquivo))) {
                    soltos.add(raiz.relativize(arquivo) + ": " + achado);
                }
            }
        }

        // então
        assertThat(soltos).as("mensagem ao usuário só por chave de messages*.properties").isEmpty();
    }

    @Test
    void deve_acusar_o_literal_acentuado_quando_ele_esta_em_codigo_e_ignorar_comentario() {
        // dado
        String fonte = """
                /** Texto «Não autenticado» em javadoc não conta. */
                class X {
                    // "Não conta" em comentário de linha
                    String a = "Não autenticado";
                    String b = "sem acento passa";
                    /*
                     * "Bloco também não conta"
                     */
                    String c = "É preciso";
                }
                """;

        // então
        assertThat(literaisSoltos(fonte)).containsExactly("String a = \"Não autenticado\";", "String c = \"É preciso\";");
    }
}
