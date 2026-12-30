package com.fintrack.transactions.attachments;

import static com.fintrack.testsupport.BytesDeAnexo.jpeg;
import static com.fintrack.testsupport.BytesDeAnexo.juntar;
import static com.fintrack.testsupport.BytesDeAnexo.pdf;
import static com.fintrack.testsupport.BytesDeAnexo.pdfDe;
import static com.fintrack.testsupport.BytesDeAnexo.png;
import static com.fintrack.testsupport.BytesDeAnexo.texto;
import static com.fintrack.transactions.attachments.ApoioDosAnexos.FRONTEIRA;
import static com.fintrack.transactions.attachments.ApoioDosAnexos.MULTIPART;
import static com.fintrack.transactions.attachments.ApoioDosAnexos.TRANSACOES;
import static com.fintrack.transactions.attachments.ApoioDosAnexos.anexos;
import static com.fintrack.transactions.attachments.ApoioDosAnexos.fim;
import static com.fintrack.transactions.attachments.ApoioDosAnexos.formulario;
import static com.fintrack.transactions.attachments.ApoioDosAnexos.parte;
import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.ApiClient;
import com.fintrack.testsupport.E2ETest;
import com.fintrack.testsupport.ProblemaMatchers;
import com.fintrack.transactions.attachments.ApoioDosAnexos.Pessoa;
import com.fintrack.transactions.attachments.ApoioDosAnexos.Resposta;
import com.jayway.jsonpath.JsonPath;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.ContentDisposition;

/** M-0057: anexar, listar, baixar e apagar comprovantes, pela rota, com o disco e o banco de verdade. */
@E2ETest
@Tag("contrato")
@Tag("seguranca")
@ExtendWith(OutputCaptureExtension.class)
class AnexosE2E {

    private static final int DEZ_MIB = 10 * 1024 * 1024;

    @Autowired
    JdbcTemplate jdbc;

    @Value("${fintrack.attachments.dir:target/anexos}")
    String raiz;

    private ApoioDosAnexos api;

    @BeforeEach
    void preparar(ApiClient cliente) {
        api = new ApoioDosAnexos(cliente.porta());
    }

    private static void problema(Resposta r, int status, String codigo, String instance) {
        assertThat(r.status()).as("status (corpo: %s)", r.corpo()).isEqualTo(status);
        assertThat(r.cabecalho("content-type")).startsWith("application/problem+json");
        assertThat(r.texto("$.type")).isEqualTo("urn:fintrack:problem:" + codigo);
        assertThat(r.texto("$.instance")).isEqualTo(instance);
        assertThat(r.texto("$.correlationId")).isEqualTo(r.cabecalho("x-correlation-id"));
        ProblemaMatchers.semVazamento(r.corpo());
    }

    private Path arquivo(Pessoa quem, String anexo) {
        return Path.of(raiz, quem.id().toString(), anexo);
    }

    private void nadaGuardado(Pessoa quem) throws IOException {
        assertThat(jdbc.queryForObject("select count(*) from attachments where user_id = ?", Integer.class,
                quem.id())).isZero();
        Path dele = Path.of(raiz, quem.id().toString());
        if (Files.exists(dele)) {
            try (Stream<Path> arquivos = Files.list(dele)) {
                assertThat(arquivos).isEmpty();
            }
        }
    }

    // prova: o caminho inteiro: 201, lista, bytes iguais, arquivo no caminho dos ids, trilha sem nome, 204, segunda vez
    // 404 e o arquivo fora do disco · mata: resposta sem persistir; nome no caminho; exclusão que deixa o arquivo ou
    // apaga a linha de vez (ADR-0001: «sd»); nome na trilha ou no log
    @Test
    void deve_anexar_listar_baixar_e_apagar(ApiClient cliente, CapturedOutput log) throws IOException {
        Pessoa ana = api.pessoa();
        UUID transacao = api.transacao(ana);

        Resposta criado = api.anexar(ana, transacao, "test-recibo-zuleica.pdf", pdf());

        assertThat(criado.status()).as(criado.corpo()).isEqualTo(201);
        String id = criado.texto("$.id");
        Map<String, Object> corpo = JsonPath.read(criado.corpo(), "$");
        assertThat(corpo).containsOnlyKeys("id", "transactionId", "fileName", "contentType", "size", "createdAt")
                .containsEntry("transactionId", transacao.toString())
                .containsEntry("fileName", "test-recibo-zuleica.pdf").containsEntry("contentType", "application/pdf")
                .containsEntry("size", pdf().length);
        assertThat(Files.readAllBytes(arquivo(ana, id))).isEqualTo(pdf());
        // a lista passa pelo filtro de contrato
        String lista = cliente.requisicao().header("Authorization", "Bearer " + ana.token()).get(anexos(transacao))
                .then().statusCode(200).extract().asString();
        assertThat(JsonPath.<List<String>>read(lista, "$[*].id")).containsExactly(id);

        Resposta baixado = api.pedir("GET", anexos(transacao) + "/" + id, ana);

        assertThat(baixado.status()).isEqualTo(200);
        assertThat(baixado.bytes()).isEqualTo(pdf());
        assertThat(baixado.cabecalho("content-type")).isEqualTo("application/pdf");
        assertThat(baixado.cabecalho("x-content-type-options")).isEqualTo("nosniff");
        assertThat(baixado.cabecalho("content-disposition")).startsWith("attachment;");
        assertThat(baixado.cabecalho("cache-control")).contains("no-store");

        assertThat(api.pedir("DELETE", anexos(transacao) + "/" + id, ana).status()).isEqualTo(204);
        assertThat(arquivo(ana, id)).doesNotExist();
        problema(api.pedir("DELETE", anexos(transacao) + "/" + id, ana), 404, "not-found",
                anexos(transacao) + "/" + id);
        problema(api.pedir("GET", anexos(transacao) + "/" + id, ana), 404, "not-found", anexos(transacao) + "/" + id);
        assertThat(api.pedir("GET", anexos(transacao), ana).corpo()).isEqualTo("[]");
        assertThat(jdbc.queryForObject("select deleted_at is not null from attachments where id = cast(? as uuid)",
                Boolean.class, id)).isTrue();
        assertThat(jdbc.queryForList("select action from audit_log where entity_type = 'attachment' and entity_id = "
                + "cast(? as uuid) order by id", String.class, id))
                .containsExactly("ATTACHMENT_ADDED", "ATTACHMENT_DELETED");
        assertThat(jdbc.queryForList("select details::text from audit_log where entity_id = cast(? as uuid)",
                String.class, id)).allSatisfy(d -> assertThat(d).doesNotContain("zuleica"));
        assertThat(log.getAll()).doesNotContain("zuleica");
    }

    // prova: o tipo sai dos bytes: PNG chamado .pdf sai como PNG, e HTML chamado .pdf com Content-Type de PDF é 400 ·
    // mata: confiar na extensão ou no cabeçalho da parte
    @Test
    void deve_decidir_o_tipo_pelos_bytes(CapturedOutput log) throws IOException {
        Pessoa ana = api.pessoa();
        UUID transacao = api.transacao(ana);

        Resposta foto = api.anexar(ana, transacao, "nota.pdf", png());
        assertThat(foto.status()).as(foto.corpo()).isEqualTo(201);
        assertThat(foto.texto("$.contentType")).isEqualTo("image/png");
        assertThat(api.pedir("GET", anexos(transacao) + "/" + foto.texto("$.id"), ana).cabecalho("content-type"))
                .isEqualTo("image/png");
        assertThat(api.anexar(ana, transacao, "a.txt", jpeg()).texto("$.contentType")).isEqualTo("image/jpeg");

        Pessoa bia = api.pessoa();
        UUID outra = api.transacao(bia);
        for (byte[] ruim : List.of(new byte[0], texto("<svg xmlns=\"x\"/>"), texto("<script>alert(1)</script>"),
                juntar(texto("\n"), pdf()), texto("%PDF-1.7\nsem fim"))) {
            Resposta r = api.anexar(bia, outra, "nota.pdf", ruim);
            problema(r, 400, "validation", anexos(outra));
            assertThat(r.texto("$.errors[0].field")).isEqualTo("file");
        }
        nadaGuardado(bia);
    }

    static Stream<Arguments> nomes() {
        return Stream.of(
                Arguments.of("filename=\"../../../escapou.pdf\"", "escapou.pdf"),
                Arguments.of("filename=\"..\\\\..\\\\escapou.pdf\"", "escapou.pdf"),
                Arguments.of("filename=\"a\\\"b.pdf\"", "a\"b.pdf"),
                Arguments.of("filename*=UTF-8''a%0D%0ASet-Cookie%3A%20x%3D1.pdf", "aSet-Cookie: x=1.pdf"),
                Arguments.of("filename*=UTF-8''recibo%20mar%C3%A7o%20%F0%9F%A7%BE.pdf",
                        "recibo março \uD83E\uDDFE.pdf"),
                Arguments.of("filename=\"\"", "anexo.pdf"));
    }

    // prova: nome hostil é limpo, o arquivo fica no caminho dos ids e o cabeçalho do download não é injetado · mata:
    // nome no caminho; CR/LF no
    // cabeçalho; nome não ASCII virando «?»
    @ParameterizedTest(name = "{0}")
    @MethodSource("nomes")
    void deve_limpar_o_nome_e_nao_deixar_ele_mandar_em_nada(String enviado, String guardado) throws IOException {
        Pessoa ana = api.pessoa();
        UUID transacao = api.transacao(ana);

        Resposta r = api.enviar(ana, transacao, MULTIPART, juntar(parte("name=\"file\"; " + enviado, pdf()), fim()));

        assertThat(r.status()).as(r.corpo()).isEqualTo(201);
        assertThat(r.texto("$.fileName")).isEqualTo(guardado);
        assertThat(arquivo(ana, r.texto("$.id"))).exists();
        Resposta baixado = api.pedir("GET", anexos(transacao) + "/" + r.texto("$.id"), ana);
        assertThat(baixado.status()).isEqualTo(200);
        assertThat(baixado.cabecalho("set-cookie")).isEmpty();
        assertThat(ContentDisposition.parse(baixado.cabecalho("content-disposition")).getFilename())
                .isEqualTo(guardado);
    }

    // prova: 10 MiB cabe e um byte a mais é 413, sem guardar nada · mata: limite padrão de 1 MB; limite em 10 000 000;
    // sem limite; conexão derrubada antes de a resposta sair (max-swallow-size)
    @Test
    void deve_aceitar_10_mib_e_recusar_um_byte_a_mais() throws IOException {
        Pessoa ana = api.pessoa();
        UUID transacao = api.transacao(ana);

        Resposta demais = api.anexar(ana, transacao, "g.pdf", pdfDe(DEZ_MIB + 1));

        problema(demais, 413, "content-too-large", anexos(transacao));
        nadaGuardado(ana);
        assertThat(api.anexar(ana, transacao, "g.pdf", pdfDe(DEZ_MIB)).status()).isEqualTo(201);
    }

    // prova: o tamanho anunciado já recusa, sem esperar o corpo, e o anunciado que não chega é 400 · mata: sem
    // max-request-size; 500 na conexão cortada
    @Test
    void deve_recusar_o_pedido_que_mente_o_tamanho() throws IOException {
        Pessoa ana = api.pessoa();
        UUID transacao = api.transacao(ana);
        String[] cabecalhos = {"Content-Type: " + MULTIPART, ana.autorizacao()};
        byte[] comeco = parte("name=\"file\"; filename=\"a.pdf\"", pdf());

        problema(api.cru("POST", anexos(transacao), comeco, 500L * 1024 * 1024, cabecalhos), 413,
                "content-too-large", anexos(transacao));
        problema(api.cru("POST", anexos(transacao), comeco, comeco.length + 5000L, cabecalhos), 400,
                "request-rejected", anexos(transacao));
        nadaGuardado(ana);
    }

    static Stream<Arguments> quebrados() {
        String abre = "--" + FRONTEIRA + "\r\n";
        return Stream.of(
                Arguments.of("truncado", MULTIPART, parte("name=\"file\"; filename=\"a.pdf\"", pdf())),
                Arguments.of("truncado no cabeçalho", MULTIPART, texto(abre + "Content-Disp")),
                Arguments.of("sem boundary", "multipart/form-data", formulario("a.pdf", pdf())),
                Arguments.of("nome com U+0000, que o Tomcat recusa", MULTIPART,
                        juntar(parte("name=\"file\"; filename*=UTF-8''a%00b.pdf", pdf()), fim())),
                Arguments.of("filename* inválido", MULTIPART,
                        juntar(parte("name=\"file\"; filename*=utf-8''%zz", pdf()), fim())));
    }

    // prova: multipart quebrado na rota dele é 400 request-rejected, sem log de erro · mata: MultipartException ou
    // IllegalArgumentException sem tratador (500); validation sem errors
    @ParameterizedTest(name = "{0}")
    @MethodSource("quebrados")
    void deve_responder_400_request_rejected_no_multipart_quebrado(String caso, String tipo, byte[] corpo,
            CapturedOutput log) throws IOException {
        Pessoa ana = api.pessoa();
        UUID transacao = api.transacao(ana);
        int antes = log.getAll().length();

        Resposta r = api.enviar(ana, transacao, tipo, corpo);

        problema(r, 400, "request-rejected", anexos(transacao));
        assertThat(log.getAll().substring(antes)).doesNotContain("Erro inesperado", "MultipartException");
        nadaGuardado(ana);
    }

    // prova: o multipart só é lido depois da autenticação · mata: MultipartFilter antes da segurança (400 ou 413)
    @Test
    void deve_responder_401_sem_ler_o_corpo_de_quem_nao_tem_token() throws IOException {
        String rota = anexos(UUID.randomUUID());
        byte[] comeco = parte("name=\"file\"; filename=\"a.pdf\"", pdf());

        problema(api.cru("POST", rota, comeco, 500L * 1024 * 1024, "Content-Type: " + MULTIPART), 401,
                "unauthenticated", rota);
    }

    // prova: fora da rota de envio o multipart não é aceito nem dá 500 (M-0041) · mata: resolvedor para todas as rotas
    // sem o tratador da MultipartException (500); tratador que responda 400 a todo multipart
    @Test
    void deve_continuar_sem_ler_multipart_nas_outras_rotas(CapturedOutput log) throws IOException {
        Pessoa ana = api.pessoa();
        UUID transacao = api.transacao(ana);
        byte[] truncado = parte("name=\"q\"", texto("x"));
        String[] cabecalhos = {"Content-Type: " + MULTIPART, ana.autorizacao()};
        int antes = log.getAll().length();

        // a rota que lê parâmetro faz o Tomcat ler o corpo (G8): erro do cliente, nunca 500
        problema(api.cru("GET", TRANSACOES + "?size=1", truncado, truncado.length, cabecalhos), 400,
                "request-rejected", TRANSACOES);
        assertThat(api.cru("GET", anexos(transacao), truncado, truncado.length, cabecalhos).status())
                .isEqualTo(200);
        problema(api.cru("POST", TRANSACOES, truncado, truncado.length, cabecalhos), 415, "unsupported-media-type",
                TRANSACOES);
        problema(api.cru("PATCH", anexos(transacao), truncado, truncado.length, cabecalhos), 405,
                "method-not-allowed", anexos(transacao));
        problema(api.enviar(ana, transacao, "application/json", texto("{}")), 415, "unsupported-media-type",
                anexos(transacao));
        assertThat(log.getAll().substring(antes)).doesNotContain("Erro inesperado", "MultipartException");
    }

    // prova: 5 por transação, e apagar abre a vaga · mata: sem teto; teto por pessoa; anexo excluído contando
    @Test
    void deve_aceitar_cinco_por_transacao_e_recusar_o_sexto() throws IOException {
        Pessoa ana = api.pessoa();
        UUID transacao = api.transacao(ana);
        String primeiro = api.anexado(ana, transacao, "1.pdf", pdf());
        for (int i = 2; i <= 5; i++) {
            api.anexado(ana, transacao, i + ".pdf", pdf());
        }

        problema(api.anexar(ana, transacao, "6.pdf", pdf()), 413, "content-too-large", anexos(transacao));

        api.anexado(ana, api.transacao(ana), "outra.pdf", pdf());
        assertThat(api.pedir("DELETE", anexos(transacao) + "/" + primeiro, ana).status()).isEqualTo(204);
        api.anexado(ana, transacao, "6.pdf", pdf());
        assertThat(api.pedir("GET", anexos(transacao), ana).<String>texto("$[*].fileName"))
                .contains("6.pdf").doesNotContain("\"1.pdf\"", "[1.pdf");
    }

    // prova: nome de até 255 pontos de código é aceito e devolvido inteiro, mesmo com o cabeçalho da parte passando de
    // 512 bytes · mata: teto de cabeçalho de parte do Tomcat no padrão (413 num arquivo de poucos bytes)
    @Test
    void deve_aceitar_o_nome_longo_com_acento() throws IOException {
        Pessoa ana = api.pessoa();
        UUID transacao = api.transacao(ana);
        String nome = "ç".repeat(251) + ".pdf";

        Resposta r = api.anexar(ana, transacao, nome, pdf());

        assertThat(r.status()).as(r.corpo()).isEqualTo(201);
        assertThat(r.texto("$.fileName")).isEqualTo(nome);
    }

    // prova: os 255 pontos de código mais caros (4 bytes cada) cabem, e o que passa deles é cortado, não recusado ·
    // mata: teto de cabeçalho de parte curto demais (1 KB)
    @Test
    void deve_cortar_em_255_o_nome_muito_longo_em_vez_de_recusar() throws IOException {
        Pessoa ana = api.pessoa();
        UUID transacao = api.transacao(ana);
        String recibo = "\uD83E\uDDFE";

        Resposta justo = api.anexar(ana, transacao, recibo.repeat(255), pdf());
        Resposta longo = api.anexar(ana, transacao, recibo.repeat(600), pdf());

        assertThat(justo.status()).as(justo.corpo()).isEqualTo(201);
        assertThat(justo.texto("$.fileName")).isEqualTo(recibo.repeat(255));
        assertThat(longo.status()).as(longo.corpo()).isEqualTo(201);
        assertThat(longo.texto("$.fileName")).isEqualTo(recibo.repeat(255));
    }

    // prova: fora da rota de envio, o corpo multipart grande demais que o Tomcat lê é 413 com o código do 413 (ADR-0004,
    // C2) · mata: InvalidParameterException de status 413 caindo em request-rejected
    @Test
    void deve_responder_413_content_too_large_tambem_na_rota_que_le_parametro() throws IOException {
        Pessoa ana = api.pessoa();

        problema(api.cru("GET", TRANSACOES + "?size=1", parte("name=\"q\"", texto("x")), 500L * 1024 * 1024,
                "Content-Type: " + MULTIPART, ana.autorizacao()), 413, "content-too-large", TRANSACOES);
    }

    // prova: a lista vem do mais antigo ao mais novo, e a linha guarda o resumo dos bytes, a chave só de ids e quem
    // criou · mata: «order by created_at desc»; sha256, storage_key ou created_by de outra coisa no insert
    @Test
    void deve_listar_pela_criacao_e_gravar_a_linha_inteira() throws Exception {
        Pessoa ana = api.pessoa();
        UUID transacao = api.transacao(ana);
        List<String> ids = List.of(api.anexado(ana, transacao, "c.pdf", pdf()),
                api.anexado(ana, transacao, "a.png", png()), api.anexado(ana, transacao, "b.pdf", pdf()));

        assertThat(JsonPath.<List<String>>read(api.pedir("GET", anexos(transacao), ana).corpo(), "$[*].id"))
                .containsExactlyElementsOf(ids);
        Map<String, Object> linha = jdbc.queryForMap("select storage_key, sha256, created_by, size_bytes from "
                + "attachments where id = cast(? as uuid)", ids.get(1));
        assertThat(linha.get("storage_key")).isEqualTo(ana.id() + "/" + ids.get(1));
        assertThat((byte[]) linha.get("sha256")).isEqualTo(MessageDigest.getInstance("SHA-256").digest(png()));
        assertThat(linha.get("created_by")).isEqualTo(ana.id());
        assertThat(linha.get("size_bytes")).isEqualTo((long) png().length);
    }

    // prova: B não vê, não envia, não baixa e não apaga nas quatro rotas; anexo alheio por dentro da própria transação
    // e anexo de outra transação da mesma pessoa são 404 · mata: consulta sem user_id; consulta sem transaction_id;
    // 403; lista vazia no lugar de 404
    @Test
    void deve_responder_404_ao_que_nao_e_da_pessoa_ou_nao_e_daquela_transacao() throws IOException {
        Pessoa ana = api.pessoa();
        Pessoa bia = api.pessoa();
        UUID deAna = api.transacao(ana);
        UUID outraDeAna = api.transacao(ana);
        UUID deBia = api.transacao(bia);
        String anexo = api.anexado(ana, deAna, "a.pdf", pdf());

        problema(api.anexar(bia, deAna, "b.pdf", pdf()), 404, "not-found", anexos(deAna));
        problema(api.pedir("GET", anexos(deAna), bia), 404, "not-found", anexos(deAna));
        for (String metodo : List.of("GET", "DELETE")) {
            problema(api.pedir(metodo, anexos(deAna) + "/" + anexo, bia), 404, "not-found", anexos(deAna) + "/" + anexo);
            problema(api.pedir(metodo, anexos(deBia) + "/" + anexo, bia), 404, "not-found", anexos(deBia) + "/" + anexo);
            problema(api.pedir(metodo, anexos(outraDeAna) + "/" + anexo, ana), 404, "not-found",
                    anexos(outraDeAna) + "/" + anexo);
        }
        assertThat(api.pedir("GET", anexos(deAna) + "/" + anexo, ana).bytes()).isEqualTo(pdf());
        assertThat(jdbc.queryForObject("select count(*) from attachments where user_id = ?", Integer.class, bia.id()))
                .isZero();
    }

    // prova: transação excluída leva os anexos para fora das quatro rotas; o que foi guardado fica até o expurgo (G1) ·
    // mata: join sem «deleted_at is null»
    @Test
    void deve_esconder_os_anexos_da_transacao_excluida() throws IOException {
        Pessoa ana = api.pessoa();
        UUID transacao = api.transacao(ana);
        String anexo = api.anexado(ana, transacao, "a.pdf", pdf());

        assertThat(api.pedir("DELETE", TRANSACOES + "/" + transacao, ana).status()).isEqualTo(204);

        problema(api.pedir("GET", anexos(transacao), ana), 404, "not-found", anexos(transacao));
        problema(api.anexar(ana, transacao, "b.pdf", pdf()), 404, "not-found", anexos(transacao));
        for (String metodo : List.of("GET", "DELETE")) {
            problema(api.pedir(metodo, anexos(transacao) + "/" + anexo, ana), 404, "not-found",
                    anexos(transacao) + "/" + anexo);
        }
        assertThat(arquivo(ana, anexo)).exists();
    }

    // prova: o Accept do próprio tipo baixa, o que não é de nenhum dos três é 406, e o erro continua problem+json ·
    // mata: produces application/octet-stream ou JSON no download
    @Test
    void deve_negociar_o_accept_do_download() throws IOException {
        Pessoa ana = api.pessoa();
        UUID transacao = api.transacao(ana);
        String rota = anexos(transacao) + "/" + api.anexado(ana, transacao, "a.png", png());

        Resposta comoImagem = api.pedir("GET", rota, ana, "Accept: image/png");
        assertThat(comoImagem.status()).isEqualTo(200);
        assertThat(comoImagem.bytes()).isEqualTo(png());
        assertThat(api.pedir("GET", rota, ana, "Accept: image/*").status()).isEqualTo(200);
        problema(api.pedir("GET", rota, ana, "Accept: application/json"), 406, "not-acceptable", rota);
        String nenhum = anexos(transacao) + "/" + UUID.randomUUID();
        problema(api.pedir("GET", nenhum, ana, "Accept: image/png"), 404, "not-found", nenhum);
    }
}
