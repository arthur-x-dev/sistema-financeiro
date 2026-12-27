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
import java.util.Date;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.yaml.snakeyaml.Yaml;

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

    @SuppressWarnings("unchecked")
    private static Map<String, Object> lerYaml(String texto) {
        return (Map<String, Object>) new Yaml().load(texto);
    }

    /**
     * Um instante sem aspas no YAML versionado vira {@link Date}, cujo {@code toString()} depende do fuso da JVM; no
     * documento gerado o mesmo valor é texto (M-0013, o primeiro exemplo com data e hora).
     */
    private static String texto(Object valor) {
        return valor instanceof Date d ? d.toInstant().toString() : String.valueOf(valor);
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
        } else if (!texto(esperado).equals(texto(obtido))) {
            d.add(caminho + ": snapshot=" + esperado + " gerado=" + obtido);
        }
        return d;
    }
}
