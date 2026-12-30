package com.fintrack.transactions.api.attachments;

import static com.fintrack.testsupport.BytesDeAnexo.pdf;
import static com.fintrack.testsupport.ProblemaMatchers.problema;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fintrack.auth.application.port.in.Authenticate;
import com.fintrack.auth.application.port.in.AuthenticatedUser;
import com.fintrack.shared.problem.ConteudoGrandeException;
import com.fintrack.shared.problem.RecursoNaoEncontradoException;
import com.fintrack.testsupport.FundacaoHttpDoSlice;
import com.fintrack.transactions.application.attachments.Attachment;
import com.fintrack.transactions.application.attachments.Attachments;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.context.MessageSourceAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.ContentDisposition;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;

/** M-0057: as quatro rotas na fatia: o que entregam ao caso de uso e como respondem. */
@WebMvcTest(controllers = AttachmentController.class)
@Import(FundacaoHttpDoSlice.class)
@ImportAutoConfiguration(MessageSourceAutoConfiguration.class)
@Tag("contrato-http")
@Tag("seguranca")
class AnexosWebTest {

    private static final String BOM = "test-bearer.de-mentira.bom";
    private static final UUID DONO = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-000000000001");
    private static final UUID TRANSACAO = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-000000000002");
    private static final UUID ID = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-000000000003");
    private static final String LISTA = "/api/v1/transactions/" + TRANSACAO + "/attachments";
    private static final String UM = LISTA + "/" + ID;

    @Autowired
    MockMvc mvc;

    @MockitoBean Authenticate autenticar;
    @MockitoBean Attachments anexos;

    private static Attachment anexo(String nome) {
        return new Attachment(ID, TRANSACAO, nome, "application/pdf", 9, Instant.parse("2026-01-15T12:00:00Z"));
    }

    @BeforeEach
    void entrar() {
        when(autenticar.authenticate(BOM)).thenReturn(Optional.of(new AuthenticatedUser(DONO, List.of("USER"),
                UUID.randomUUID(), Instant.parse("2026-01-15T12:15:00Z"))));
    }

    private static <B extends AbstractMockHttpServletRequestBuilder<B>> B comToken(B pedido) {
        return pedido.header("Authorization", "Bearer " + BOM).with(r -> {
            r.setRemoteAddr("203.0.113.7");
            return r;
        });
    }

    private static MockMultipartFile parte(String nomeDaParte, String nomeDoArquivo) {
        return new MockMultipartFile(nomeDaParte, nomeDoArquivo, "text/html", pdf());
    }

    // prova: a parte é «file»; vão o dono do token, o nome como veio e os bytes; o Content-Type da parte não vai · mata:
    // dono do corpo; nome do campo trocado
    @Test
    void deve_entregar_ao_caso_de_uso_o_dono_o_nome_e_os_bytes_e_responder_201() throws Exception {
        when(anexos.add(eq(DONO), eq(TRANSACAO), eq("../n.pdf"), eq(pdf()), eq("203.0.113.7")))
                .thenReturn(anexo("n.pdf"));

        mvc.perform(comToken(multipart(LISTA).file(parte("file", "../n.pdf"))))
                .andExpect(status().isCreated())
                .andExpect(content().json("""
                        {"id": "%s", "transactionId": "%s", "fileName": "n.pdf", "contentType": "application/pdf",
                         "size": 9, "createdAt": "2026-01-15T12:00:00Z"}""".formatted(ID, TRANSACAO), true));
    }

    // prova: sem a parte e com duas, 400 no campo, sem efeito · mata: NPE (500); pegar a primeira em silêncio
    @Test
    void deve_recusar_no_campo_file_o_pedido_sem_a_parte_ou_com_duas() throws Exception {
        for (var pedido : List.of(multipart(LISTA).file(parte("outra", "n.pdf")),
                multipart(LISTA).file(parte("file", "a.pdf")).file(parte("file", "b.pdf")))) {
            mvc.perform(comToken(pedido)).andExpect(problema(400, "validation", LISTA))
                    .andExpect(jsonPath("$.errors[0].field").value("file"));
        }
        verifyNoInteractions(anexos);
    }

    // prova: o teto por transação é 413 no catálogo · mata: exceção sem tratador (500); 409
    @Test
    void deve_responder_413_quando_o_caso_de_uso_recusa_pelo_teto() throws Exception {
        when(anexos.add(any(), any(), any(), any(), any())).thenThrow(new ConteudoGrandeException());

        mvc.perform(comToken(multipart(LISTA).file(parte("file", "n.pdf"))))
                .andExpect(problema(413, "content-too-large", LISTA));
    }

    // prova: a lista é um vetor, com os mesmos campos · mata: caminho ou hash na resposta
    @Test
    void deve_listar_os_anexos_sem_campo_a_mais() throws Exception {
        when(anexos.list(DONO, TRANSACAO)).thenReturn(List.of(anexo("n.pdf")));

        mvc.perform(comToken(get(LISTA))).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].fileName").value("n.pdf"))
                .andExpect(jsonPath("$[0].size").value(9))
                .andExpect(jsonPath("$[0].storageKey").doesNotExist())
                .andExpect(jsonPath("$[0].sha256").doesNotExist());
    }

    // prova: o nome nunca escapa do parâmetro (CR e LF saem antes, no AttachmentName) · mata: concatenar o nome entre
    // aspas; byte não ASCII no cabeçalho; «inline»
    @ParameterizedTest
    @ValueSource(strings = {"nota.pdf", "a\"; filename=\"x.html", "a\\\".pdf",
        "recibo março ção \uD83E\uDDFE.pdf", "a;b%0d%0a.pdf"})
    void deve_baixar_como_anexo_com_o_nome_preso_no_content_disposition(String nome) throws Exception {
        when(anexos.open(DONO, TRANSACAO, ID)).thenReturn(new Attachments.Content(anexo(nome), pdf()));

        var resposta = mvc.perform(comToken(get(UM))).andExpect(status().isOk())
                .andExpect(content().contentType("application/pdf"))
                .andExpect(content().bytes(pdf()))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andReturn().getResponse();

        String cabecalho = resposta.getHeader("Content-Disposition");
        assertThat(cabecalho).startsWith("attachment;").doesNotContain("\r", "\n");
        assertThat(StandardCharsets.US_ASCII.newEncoder().canEncode(cabecalho)).as(cabecalho).isTrue();
        assertThat(resposta.getHeader("Set-Cookie")).isNull();
        ContentDisposition lido = ContentDisposition.parse(cabecalho);
        assertThat(lido.getType()).isEqualTo("attachment");
        assertThat(lido.getFilename()).isEqualTo(nome);
    }

    // prova: exclusão 204 com o dono, a transação e o anexo do caminho · mata: ids trocados
    @Test
    void deve_excluir_com_204() throws Exception {
        mvc.perform(comToken(delete(UM))).andExpect(status().isNoContent()).andExpect(content().string(""));

        verify(anexos).delete(DONO, TRANSACAO, ID, "203.0.113.7");
    }

    // prova: 404 do caso de uso e id que não é UUID · mata: 500 no id torto; 403
    @Test
    void deve_responder_404_do_caso_de_uso_e_400_no_id_que_nao_e_uuid() throws Exception {
        when(anexos.open(DONO, TRANSACAO, ID)).thenThrow(new RecursoNaoEncontradoException());

        mvc.perform(comToken(get(UM)).header("Accept", "image/png")).andExpect(problema(404, "not-found", UM));
        mvc.perform(comToken(get(LISTA + "/x"))).andExpect(problema(400, "validation", LISTA + "/x"))
                .andExpect(jsonPath("$.errors[0].field").value("attachmentId"));
    }
}
