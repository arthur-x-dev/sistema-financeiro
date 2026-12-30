package com.fintrack.contract;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.IntegrationTest;
import com.fintrack.testsupport.Repo;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.representer.Representer;
import org.yaml.snakeyaml.resolver.Resolver;

/**
 * ADR-0002 B7: o OpenAPI que a aplicação gera é IGUAL ao versionado em {@code docs/artifacts/api.yml}. O
 * {@code servers} sai da comparação (a porta do teste é aleatória); o resto tem que bater. Divergiu: rode
 * {@code task api:export} e commite o arquivo junto com a mudança do controller.
 */
@IntegrationTest
@Tag("contrato")
class OpenApiSnapshotIT {

    @Value("${local.server.port}")
    int porta;

    @Test
    void deve_ser_igual_ao_snapshot_versionado_quando_a_aplicacao_gera_o_openapi() throws Exception {
        // dado
        Path snapshot = Repo.doRepositorio("docs/artifacts/api.yml");
        assertThat(snapshot).as("docs/artifacts/api.yml (gerado por task api:export)").isRegularFile();

        // quando
        Map<String, Object> gerado = lerGerado();
        Map<String, Object> versionado = lerYaml(Files.readString(snapshot));
        gerado.remove("servers");
        versionado.remove("servers");

        // então
        assertThat(diferencas("", versionado, gerado))
                .as("o snapshot está desatualizado: rode `task api:export` e commite docs/artifacts/api.yml")
                .isEmpty();
    }

    @Test
    void deve_ser_openapi_3_com_info_e_paths_quando_a_aplicacao_gera_o_documento() throws Exception {
        // quando
        Map<String, Object> gerado = lerGerado();

        // então
        assertThat(String.valueOf(gerado.get("openapi"))).startsWith("3.");
        assertThat(gerado).containsKeys("info", "paths");
    }

    private Map<String, Object> lerGerado() throws IOException, InterruptedException {
        HttpResponse<String> r = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + porta + "/v3/api-docs")).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(r.statusCode()).isEqualTo(200);
        return lerYaml(r.body());
    }

    /**
     * Dia e instante saem como o texto escrito. O leitor padrão faz dos dois um {@code Date}, cujo {@code toString()}
     * depende do fuso da JVM (M-0013) e que não distingue {@code 2026-02-10} de {@code 2026-02-10T00:00:00Z} (M-0056);
     * no documento gerado o mesmo valor é texto entre aspas.
     */
    @SuppressWarnings("unchecked")
    static Map<String, Object> lerYaml(String texto) {
        Resolver semDatas = new Resolver() {
            @Override
            public void addImplicitResolver(org.yaml.snakeyaml.nodes.Tag tag, Pattern regexp, String first, int limit) {
                if (!org.yaml.snakeyaml.nodes.Tag.TIMESTAMP.equals(tag)) {
                    super.addImplicitResolver(tag, regexp, first, limit);
                }
            }
        };
        LoaderOptions leitura = new LoaderOptions();
        DumperOptions escrita = new DumperOptions();
        return (Map<String, Object>) new Yaml(new SafeConstructor(leitura), new Representer(escrita), escrita, leitura,
                semDatas).load(texto);
    }

    @Test
    void deve_distinguir_o_dia_do_instante_a_meia_noite_quando_o_yaml_vem_sem_aspas() {
        // prova: M-0056, o exemplo de dia bate com o texto gerado · mata: dia lido como instante; data ignorada
        Map<String, Object> versionado = lerYaml("quando: 2026-02-10");

        assertThat(diferencas("", versionado, Map.of("quando", "2026-02-10"))).isEmpty();
        assertThat(diferencas("", versionado, Map.of("quando", "2026-02-10T00:00:00Z"))).hasSize(1);
        assertThat(diferencas("", versionado, Map.of("quando", "2026-02-11"))).hasSize(1);
        assertThat(diferencas("", lerYaml("quando: 2026-02-10T00:00:00Z"), Map.of("quando", "2026-02-10"))).hasSize(1);
    }

    @Test
    void deve_tratar_o_instante_lido_do_yaml_como_o_mesmo_texto_e_ainda_acusar_o_que_mudou() {
        // prova: a comparação não depende do fuso · mata: comparar o toString() do Date; ignorar toda data
        Map<String, Object> versionado = lerYaml("quando: 2026-01-15T12:00:00Z");

        assertThat(diferencas("", versionado, Map.of("quando", "2026-01-15T12:00:00Z"))).isEmpty();
        assertThat(diferencas("", versionado, Map.of("quando", "2026-01-15T12:00:01Z"))).hasSize(1);
    }

    @SuppressWarnings("unchecked")
    static List<String> diferencas(String caminho, Object esperado, Object obtido) {
        List<String> d = new ArrayList<>();
        if (esperado instanceof Map<?, ?> me && obtido instanceof Map<?, ?> mo) {
            for (Object chave : me.keySet()) {
                if (!mo.containsKey(chave)) {
                    d.add(caminho + "/" + chave + ": no snapshot, ausente no gerado");
                } else {
                    d.addAll(diferencas(caminho + "/" + chave, me.get(chave), mo.get(chave)));
                }
            }
            for (Object chave : mo.keySet()) {
                if (!me.containsKey(chave)) {
                    d.add(caminho + "/" + chave + ": no gerado, ausente no snapshot");
                }
            }
        } else if (esperado instanceof List<?> le && obtido instanceof List<?> lo) {
            if (le.size() != lo.size()) {
                d.add(caminho + ": " + le.size() + " itens no snapshot, " + lo.size() + " no gerado");
            } else {
                for (int i = 0; i < le.size(); i++) {
                    d.addAll(diferencas(caminho + "[" + i + "]", le.get(i), lo.get(i)));
                }
            }
        } else if (!String.valueOf(esperado).equals(String.valueOf(obtido))) {
            d.add(caminho + ": snapshot=" + esperado + " gerado=" + obtido);
        }
        return d;
    }
}
