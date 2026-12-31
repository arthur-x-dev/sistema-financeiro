package com.fintrack.integrations.contrato;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.fintrack.integrations.domain.port.InvalidPayloadException;
import com.fintrack.integrations.domain.port.InvalidSignatureException;
import com.fintrack.integrations.domain.port.VerifiedWebhook;
import com.fintrack.integrations.domain.port.WebhookHeaders;
import com.fintrack.integrations.domain.port.WebhookVerifier;
import com.fintrack.testsupport.TestClock;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

/** M-0060, Fase 3 seção 3.5, grupo «Webhook»: o que todo {@link WebhookVerifier} cumpre. */
@Tag("seguranca")
public abstract class WebhookVerifierContrato {

    protected static final Instant AGORA = Instant.parse("2026-01-15T12:00:00Z");
    protected static final Instant OCORRIDO = Instant.parse("2026-01-15T11:59:00Z");

    private AnnotationConfigApplicationContext contexto;
    private Map<String, Object> variaveis;
    protected WebhookVerifier verificador;
    protected String segredo;

    // ---- o que cada adaptador diz -------------------------------------------------------------------------------

    protected abstract String provedor();

    protected abstract byte[] corpo(String idDoEvento, VerifiedWebhook.Type tipo, String referencia, Instant quando);

    protected abstract WebhookHeaders assinar(String chave, Instant quando, byte[] corpo);

    /** Cabeçalhos com o nome certo e o conteúdo fora da forma, partindo de uma assinatura boa. */
    protected abstract List<WebhookHeaders> malformados(String chave, Instant quando, byte[] corpo);

    // ---- preparo ------------------------------------------------------------------------------------------------

    @BeforeEach
    void preparar() {
        variaveis = AgregadorDeTeste.variaveis(provedor(), "http://localhost:1");
        segredo = (String) variaveis.get(nomeDoSegredo());
        abrir();
    }

    private String nomeDoSegredo() {
        return "FINTRACK_WEBHOOK_SECRET_" + provedor().toUpperCase(Locale.ROOT).replace('-', '_');
    }

    private void abrir() {
        fechar();
        contexto = AgregadorDeTeste.abrir(variaveis, new TestClock());
        verificador = contexto.getBean(WebhookVerifier.class);
    }

    @AfterEach
    void fechar() {
        if (contexto != null) {
            contexto.close();
            contexto = null;
        }
    }

    private byte[] corpoBom() {
        return corpo("test-evento-1", VerifiedWebhook.Type.TRANSACTIONS_AVAILABLE, "test-conexao-1", OCORRIDO);
    }

    private static void recusa(Class<? extends RuntimeException> tipo, ThrowingCallable chamada) {
        Throwable lancado = catchThrowable(chamada);
        assertThat(lancado).isInstanceOf(tipo).hasNoCause();
        assertThat(lancado.getSuppressed()).isEmpty();
    }

    // ---- casos --------------------------------------------------------------------------------------------------

    @ParameterizedTest
    @EnumSource(VerifiedWebhook.Type.class)
    void deve_aceitar_o_aviso_assinado(VerifiedWebhook.Type tipo) {
        // prova: id, tipo, referência e instante saem do corpo; o instante assinado, do cabeçalho (M-0068, coluna
        // signed_at) · mata: tipo trocado; um instante no lugar do outro
        byte[] corpo = corpo("test-evento-1", tipo, "test-conexao-1", OCORRIDO);

        assertThat(verificador.provider().value()).isEqualTo(provedor());
        assertThat(verificador.verify(assinar(segredo, AGORA, corpo), corpo, AGORA))
                .isEqualTo(new VerifiedWebhook("test-evento-1", tipo, "test-conexao-1", OCORRIDO, AGORA));
    }

    @Test
    void deve_conferir_os_bytes_como_chegaram() {
        // prova: assinatura sobre o corpo cru · mata: assinar o JSON relido e reescrito; um byte trocado aceito
        byte[] espacado = ("  " + new String(corpoBom(), StandardCharsets.UTF_8) + "\r\n")
                .getBytes(StandardCharsets.UTF_8);
        WebhookHeaders cabecalhos = assinar(segredo, AGORA, espacado);
        assertThat(verificador.verify(cabecalhos, espacado, AGORA).eventId()).isEqualTo("test-evento-1");

        byte[] trocado = espacado.clone();
        trocado[trocado.length - 1] = ' ';
        recusa(InvalidSignatureException.class, () -> verificador.verify(cabecalhos, trocado, AGORA));
    }

    @Test
    void deve_recusar_sem_assinatura_malformada_ou_de_outro_segredo() {
        // prova: os três motivos · mata: aceitar sem cabeçalho; procurar o trecho em vez de conferir a forma
        byte[] corpo = corpoBom();
        recusa(InvalidSignatureException.class,
                () -> verificador.verify(new WebhookHeaders(Map.of()), corpo, AGORA));
        for (WebhookHeaders ruim : malformados(segredo, AGORA, corpo)) {
            recusa(InvalidSignatureException.class, () -> verificador.verify(ruim, corpo, AGORA));
        }
        WebhookHeaders alheio = assinar(AgregadorDeTeste.segredo(), AGORA, corpo);
        recusa(InvalidSignatureException.class, () -> verificador.verify(alheio, corpo, AGORA));
    }

    @Test
    void deve_recusar_o_cabecalho_repetido() {
        // prova: repetido é ambíguo, ainda que um valha · mata: pegar o primeiro; aceitar se algum confere
        byte[] corpo = corpoBom();
        WebhookHeaders bom = assinar(segredo, AGORA, corpo);
        Map<String, List<String>> dobrado = new HashMap<>();
        bom.values().forEach((nome, valores) -> dobrado.put(nome, List.of(valores.get(0), valores.get(0))));

        recusa(InvalidSignatureException.class,
                () -> verificador.verify(new WebhookHeaders(dobrado), corpo, AGORA));
    }

    @ParameterizedTest
    @CsvSource({"-300, true", "300, true", "-301, false", "301, false"})
    void deve_valer_so_dentro_de_cinco_minutos(long segundos, boolean vale) {
        // prova: a janela, nos dois sentidos · mata: só o passado; >= no lugar de >
        byte[] corpo = corpoBom();
        WebhookHeaders cabecalhos = assinar(segredo, AGORA.plusSeconds(segundos), corpo);

        if (vale) {
            assertThat(verificador.verify(cabecalhos, corpo, AGORA).eventId()).isEqualTo("test-evento-1");
        } else {
            recusa(InvalidSignatureException.class, () -> verificador.verify(cabecalhos, corpo, AGORA));
        }
    }

    @Test
    void deve_aceitar_o_segredo_anterior_so_quando_ele_esta_configurado() {
        // prova: rotação com dois segredos · mata: ignorar o anterior; aceitar o anterior sem estar configurado
        byte[] corpo = corpoBom();
        String anterior = AgregadorDeTeste.segredo();
        recusa(InvalidSignatureException.class,
                () -> verificador.verify(assinar(anterior, AGORA, corpo), corpo, AGORA));

        variaveis.put(nomeDoSegredo() + "_PREVIOUS", anterior);
        abrir();

        assertThat(verificador.verify(assinar(anterior, AGORA, corpo), corpo, AGORA).eventId())
                .isEqualTo("test-evento-1");
        assertThat(verificador.verify(assinar(segredo, AGORA, corpo), corpo, AGORA).eventId())
                .isEqualTo("test-evento-1");
    }

    @Test
    void deve_dizer_o_motivo_da_recusa_so_para_quem_conta() {
        // prova: M-0068: a métrica distingue os três motivos, e a mensagem não · mata: um motivo para tudo; janela
        // conferida antes da assinatura; motivo no texto da exceção
        byte[] corpo = corpoBom();
        Instant velho = AGORA.minusSeconds(301);

        assertThat(List.of(motivo(new WebhookHeaders(Map.of()), corpo),
                motivo(assinar(AgregadorDeTeste.segredo(), AGORA, corpo), corpo),
                motivo(assinar(segredo, velho, corpo), corpo),
                motivo(assinar(AgregadorDeTeste.segredo(), velho, corpo), corpo)))
                .containsExactly(InvalidSignatureException.Reason.HEADER, InvalidSignatureException.Reason.SIGNATURE,
                        InvalidSignatureException.Reason.WINDOW, InvalidSignatureException.Reason.SIGNATURE);
    }

    private InvalidSignatureException.Reason motivo(WebhookHeaders cabecalhos, byte[] corpo) {
        Throwable lancado = catchThrowable(() -> verificador.verify(cabecalhos, corpo, AGORA));
        assertThat(lancado).isInstanceOf(InvalidSignatureException.class).hasMessage("assinatura de webhook invalida");
        return ((InvalidSignatureException) lancado).reason();
    }

    @Test
    void deve_so_ler_o_corpo_depois_de_conferir_a_assinatura() {
        // prova: ilegível sem assinatura é assinatura inválida; assinado, é payload · mata: ler o JSON primeiro
        byte[] lixo = "{quebrado".getBytes(StandardCharsets.UTF_8);
        WebhookHeaders alheio = assinar(AgregadorDeTeste.segredo(), AGORA, lixo);

        recusa(InvalidSignatureException.class, () -> verificador.verify(alheio, lixo, AGORA));
        recusa(InvalidPayloadException.class,
                () -> verificador.verify(assinar(segredo, AGORA, lixo), lixo, AGORA));
    }
}
