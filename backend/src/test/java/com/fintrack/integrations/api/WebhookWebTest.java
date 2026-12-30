package com.fintrack.integrations.api;

import static com.fintrack.testsupport.ProblemaMatchers.problema;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fintrack.auth.application.port.in.Authenticate;
import com.fintrack.auth.application.port.in.LimiteDeRecusasDoWebhook;
import com.fintrack.integrations.application.port.in.ReceiveWebhook;
import com.fintrack.integrations.application.port.in.ReceiveWebhook.Receipt;
import com.fintrack.integrations.domain.port.InvalidPayloadException;
import com.fintrack.integrations.domain.port.InvalidSignatureException;
import com.fintrack.integrations.domain.port.WebhookHeaders;
import com.fintrack.shared.problem.LimiteExcedidoException;
import com.fintrack.shared.problem.ServicoIndisponivelException;
import com.fintrack.testsupport.FundacaoHttpDoSlice;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.context.MessageSourceAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.RequestBuilder;

/** M-0068: a ordem da seção 5.3 na borda: 404, 429, 413, e só então os bytes vão a quem confere. */
@WebMvcTest(controllers = WebhookController.class)
@Import(FundacaoHttpDoSlice.class)
@ImportAutoConfiguration(MessageSourceAutoConfiguration.class)
@Tag("contrato-http")
@Tag("seguranca")
class WebhookWebTest {

    private static final String ROTA = "/api/v1/webhooks/simulado";
    private static final String IP = "203.0.113.9";
    private static final int TETO = 256 * 1024;

    @Autowired
    MockMvc mvc;

    @MockitoBean Authenticate autenticar;
    @MockitoBean ReceiveWebhook recepcao;
    @MockitoBean LimiteDeRecusasDoWebhook recusas;

    private final AtomicInteger lidos = new AtomicInteger();

    @BeforeEach
    void ligado() {
        when(recepcao.accepts("simulado")).thenReturn(true);
        when(recepcao.receive(any(), any(), any())).thenReturn(Receipt.ACCEPTED);
    }

    /** Um pedido sem tamanho declarado, cujo corpo conta quantos bytes saíram dele. */
    private RequestBuilder contado(String caminho, int tamanho) {
        return servlet -> {
            ServletInputStream corpo = new ServletInputStream() {
                @Override
                public int read() {
                    if (lidos.get() >= tamanho) {
                        return -1;
                    }
                    lidos.incrementAndGet();
                    return ' ';
                }

                @Override
                public int read(byte[] destino, int de, int quantos) {
                    if (lidos.get() >= tamanho) {
                        return -1;
                    }
                    int n = Math.min(quantos, tamanho - lidos.get());
                    java.util.Arrays.fill(destino, de, de + n, (byte) ' ');
                    lidos.addAndGet(n);
                    return n;
                }

                @Override
                public boolean isFinished() {
                    return lidos.get() >= tamanho;
                }

                @Override
                public boolean isReady() {
                    return true;
                }

                @Override
                public void setReadListener(ReadListener ouvinte) {
                    throw new UnsupportedOperationException();
                }
            };
            MockHttpServletRequest pedido = new MockHttpServletRequest(servlet, "POST", caminho) {
                @Override
                public ServletInputStream getInputStream() {
                    return corpo;
                }
            };
            pedido.setContentType("application/json");
            pedido.setRemoteAddr(IP);
            return pedido;
        };
    }

    @Test
    void deve_parar_de_ler_um_byte_depois_do_teto() throws Exception {
        // prova: passo 3 sem Content-Length · mata: readAllBytes e só então medir; filtro que lê o corpo antes
        mvc.perform(contado(ROTA, 8 * TETO)).andExpect(problema(413, "content-too-large", ROTA));

        assertThat(lidos.get()).isEqualTo(TETO + 1);
        verify(recepcao, never()).receive(any(), any(), any());
        verify(recusas, never()).contar(any());
    }

    @Test
    void deve_entregar_o_corpo_de_exatamente_256_kib() throws Exception {
        // prova: o teto é inclusivo · mata: «>=»
        mvc.perform(contado(ROTA, TETO)).andExpect(status().isAccepted());

        ArgumentCaptor<byte[]> corpo = ArgumentCaptor.forClass(byte[].class);
        verify(recepcao).receive(any(), any(), corpo.capture());
        assertThat(corpo.getValue()).hasSize(TETO);
    }

    @Test
    void deve_responder_404_antes_de_olhar_a_cota_ou_o_corpo() throws Exception {
        // prova: passo 1 · mata: provedor conferido depois da leitura ou da cota
        mvc.perform(contado("/api/v1/webhooks/outro", 100))
                .andExpect(problema(404, "not-found", "/api/v1/webhooks/outro"));

        assertThat(lidos.get()).isZero();
        verifyNoInteractions(recusas);
        verify(recepcao, never()).receive(any(), any(), any());
    }

    @Test
    void deve_barrar_o_ip_sem_ler_o_corpo() throws Exception {
        // prova: passo 2 antes do 3 · mata: ler antes de consultar a cota; 429 sem Retry-After
        doThrow(new LimiteExcedidoException(Duration.ofSeconds(1))).when(recusas).exigir(IP);

        mvc.perform(contado(ROTA, 8 * TETO)).andExpect(problema(429, "rate-limited", ROTA))
                .andExpect(header().string(HttpHeaders.RETRY_AFTER, "1"));

        assertThat(lidos.get()).isZero();
        verify(recepcao, never()).receive(any(), any(), any());
    }

    @Test
    void deve_entregar_os_bytes_crus_e_todos_os_cabecalhos() throws Exception {
        // prova: passo 4 recebe o que chegou · mata: corpo relido como texto; só o primeiro X-Signature
        byte[] cru = "  {\"a\":\"\\u00e9 ç\"}\r\n".getBytes(StandardCharsets.UTF_8);

        mvc.perform(post(ROTA).content(cru).header("X-Signature", "test-um", "test-dois"))
                .andExpect(status().isAccepted()).andExpect(content().string(""));

        ArgumentCaptor<WebhookHeaders> cabecalhos = ArgumentCaptor.forClass(WebhookHeaders.class);
        verify(recepcao).receive(org.mockito.ArgumentMatchers.eq("simulado"), cabecalhos.capture(),
                org.mockito.ArgumentMatchers.eq(cru));
        assertThat(cabecalhos.getValue().all("x-signature")).containsExactly("test-um", "test-dois");
    }

    @Test
    void deve_ignorar_o_bearer_na_rota_publica_e_responder_200_ao_repetido() throws Exception {
        // prova: passo 7 · mata: rota atrás do bearer; repetido como 202 ou 409
        when(recepcao.receive(any(), any(), any())).thenReturn(Receipt.DUPLICATE);

        mvc.perform(post(ROTA).content("{}").header(HttpHeaders.AUTHORIZATION, "Bearer test-bearer.de-mentira"))
                .andExpect(status().isOk()).andExpect(content().string(""));

        verifyNoInteractions(autenticar);
    }

    @Test
    void deve_contar_so_a_recusa_de_assinatura() throws Exception {
        // prova: 401 conta no IP; 400 não · mata: contar o ilegível; não contar a recusa; chave que não é o IP
        when(recepcao.receive(any(), any(), any()))
                .thenThrow(new InvalidSignatureException(InvalidSignatureException.Reason.WINDOW))
                .thenThrow(new InvalidPayloadException());

        mvc.perform(contado(ROTA, 10)).andExpect(problema(401, "unauthenticated", ROTA));
        verify(recusas).contar(IP);

        lidos.set(0);
        mvc.perform(contado(ROTA, 10)).andExpect(problema(400, "request-rejected", ROTA));
        verify(recusas).contar(any());
    }

    @Test
    void deve_responder_503_quando_o_banco_nao_atende() throws Exception {
        // prova: o provedor reenvia · mata: 500
        when(recepcao.receive(any(), any(), any()))
                .thenThrow(new ServicoIndisponivelException(new IllegalStateException("test-fora")));

        mvc.perform(contado(ROTA, 10)).andExpect(problema(503, "provider-unavailable", ROTA));
    }
}
