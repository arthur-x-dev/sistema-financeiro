package com.fintrack.transactions.api.attachments;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.Repo;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

/** M-0057: o que o {@code api.yml} diz das quatro rotas. */
@Tag("contrato")
class ContratoDosAnexosTest {

    private static final String LISTA = "/api/v1/transactions/{id}/attachments";
    private static final String UM = LISTA + "/{attachmentId}";

    private final Map<String, Object> doc = mapa(new Yaml().load(Repo.ler(Repo.doRepositorio("docs/artifacts/api.yml"))));

    @SuppressWarnings("unchecked")
    private static Map<String, Object> mapa(Object o) {
        assertThat(o).isInstanceOf(Map.class);
        return (Map<String, Object>) o;
    }

    private Map<String, Object> operacao(String caminho, String metodo) {
        return mapa(mapa(mapa(doc.get("paths")).get(caminho)).get(metodo));
    }

    private Map<String, Object> esquema(Object no) {
        Map<String, Object> m = mapa(no);
        return m.get("$ref") instanceof String ref
                ? mapa(mapa(mapa(doc.get("components")).get("schemas")).get(ref.substring(ref.lastIndexOf('/') + 1)))
                : m;
    }

    // prova: nomes próprios para o client gerado · mata: «anexar_1»; método Java repetido entre controllers
    @Test
    void deve_dar_um_operation_id_proprio_a_cada_rota() {
        assertThat(operacao(LISTA, "post")).containsEntry("operationId", "anexarComprovante");
        assertThat(operacao(LISTA, "get")).containsEntry("operationId", "listarComprovantes");
        assertThat(operacao(UM, "get")).containsEntry("operationId", "baixarComprovante");
        assertThat(operacao(UM, "delete")).containsEntry("operationId", "excluirComprovante");
    }

    // prova: o cliente sabe mandar e o que esperar · mata: corpo como JSON; «file» opcional; sem o 413
    @Test
    void deve_publicar_o_multipart_o_413_e_os_campos_obrigatorios() {
        Map<String, Object> anexar = operacao(LISTA, "post");
        Map<String, Object> midia = mapa(mapa(mapa(anexar.get("requestBody")).get("content")).get("multipart/form-data"));
        Map<String, Object> pedido = esquema(midia.get("schema"));
        assertThat((List<?>) pedido.get("required")).map(String::valueOf).containsExactly("file");
        assertThat(mapa(mapa(pedido.get("properties")).get("file"))).containsEntry("format", "binary");
        assertThat(mapa(anexar.get("responses"))).containsKeys("201", "400", "401", "404", "413", "503");

        Map<String, Object> resposta = esquema(mapa(mapa(mapa(mapa(anexar.get("responses")).get("201")).get("content"))
                .get("application/json")).get("schema"));
        assertThat((List<?>) resposta.get("required")).map(String::valueOf).containsExactlyInAnyOrder("id",
                "transactionId", "fileName", "contentType", "size", "createdAt");
        assertThat(mapa(resposta.get("properties"))).containsOnlyKeys("id", "transactionId", "fileName",
                "contentType", "size", "createdAt");
    }

    // prova: o download declara os três tipos · mata: application/json ou */* no download
    @Test
    void deve_publicar_os_tres_tipos_do_download() {
        Map<String, Object> ok = mapa(mapa(operacao(UM, "get").get("responses")).get("200"));
        assertThat(mapa(ok.get("content"))).containsOnlyKeys("application/pdf", "image/png", "image/jpeg");
    }
}
