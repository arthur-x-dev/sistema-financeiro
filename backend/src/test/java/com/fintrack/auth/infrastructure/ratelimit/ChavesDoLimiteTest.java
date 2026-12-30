package com.fintrack.auth.infrastructure.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.auth.application.port.out.Cota;
import com.fintrack.shared.audit.IpHmac;
import java.util.Base64;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** M-0037 (reforço da M-0011): a chave da cota por e-mail vê a caixa como o {@code citext}. */
@Tag("seguranca")
class ChavesDoLimiteTest {

    private final ChavesDoLimite chaves = new ChavesDoLimite(new IpHmac(
            Base64.getEncoder().encodeToString("test-chave-de-hmac-com-32-bytes!".getBytes())));

    @Test
    void deve_contar_na_mesma_cota_quando_o_email_usa_o_i_maiusculo_com_ponto() {
        // prova: «İ» e «I» não dão um balde novo à mesma conta · mata: cota com String.toLowerCase, com Locale.ROOT
        // (leva «İ» a dois caracteres) ou no locale turco da suíte (leva «I» a «ı»)
        assertThat(chaves.daCota(Cota.ESQUECI_POR_EMAIL, 3, "test-\u0130RIS@exemplo.com"))
                .isEqualTo(chaves.daCota(Cota.ESQUECI_POR_EMAIL, 3, "test-iris@exemplo.com"));
    }
}
