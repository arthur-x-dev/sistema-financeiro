package com.fintrack.auth.infrastructure.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.auth.application.port.out.Cota;
import com.fintrack.auth.application.port.out.LimiteDeTaxa;
import com.fintrack.testsupport.TestClock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * M-0010, o contrato do limite com os números de produção (30 logins por minuto, 10 cadastros por hora; D6), o
 * mesmo para a reserva em memória e para o que a aplicação monta sobre o Redis. Balde de fichas com reposição contínua
 * pelo {@link TestClock}: uma ficha a cada 2 s no login, a cada 6 min no cadastro.
 */
@Tag("seguranca")
abstract class LimiteDeTaxaContrato {

    abstract LimiteDeTaxa limite();

    abstract TestClock relogio();

    static String ip() {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        return "2001:db8::" + Integer.toHexString(r.nextInt(0x10000)) + ":" + Integer.toHexString(r.nextInt(0x10000));
    }

    private Optional<Duration> consumir(Cota cota, String ip) {
        return limite().consumir(cota, ip);
    }

    private void esgotar(Cota cota, String ip, int quantos) {
        for (int i = 1; i <= quantos; i++) {
            assertThat(consumir(cota, ip)).as("%s, pedido %d", cota, i).isEmpty();
        }
    }

    @Test
    void deve_recusar_o_31o_login_do_mesmo_ip_no_minuto_e_repor_uma_ficha_em_2_segundos() {
        // prova: 30/min por IP, com a espera certa · mata: outro teto; janela de 1 h; espera da janela inteira
        String ip = ip();
        esgotar(Cota.LOGIN_POR_IP, ip, 30);

        Duration espera = consumir(Cota.LOGIN_POR_IP, ip).orElseThrow();

        assertThat(espera).isPositive().isLessThanOrEqualTo(Duration.ofSeconds(2));
        relogio().avancar(Duration.ofSeconds(2));
        assertThat(consumir(Cota.LOGIN_POR_IP, ip)).isEmpty();
        assertThat(consumir(Cota.LOGIN_POR_IP, ip)).isPresent();
    }

    @Test
    void deve_recusar_o_11o_cadastro_do_mesmo_ip_na_hora_e_repor_uma_ficha_em_6_minutos() {
        // prova: 10/h por IP · mata: cadastro com o teto ou a janela do login
        String ip = ip();
        esgotar(Cota.CADASTRO_POR_IP, ip, 10);

        Duration espera = consumir(Cota.CADASTRO_POR_IP, ip).orElseThrow();

        assertThat(espera).isGreaterThan(Duration.ofSeconds(350)).isLessThanOrEqualTo(Duration.ofSeconds(360));
        relogio().avancar(Duration.ofMinutes(6));
        assertThat(consumir(Cota.CADASTRO_POR_IP, ip)).isEmpty();
        assertThat(consumir(Cota.CADASTRO_POR_IP, ip)).isPresent();
    }

    @Test
    void deve_nao_gastar_ficha_quando_recusa() {
        // prova: quem insiste não se prende para sempre · mata: recusa que consome (saldo negativo)
        String ip = ip();
        esgotar(Cota.LOGIN_POR_IP, ip, 30);
        for (int i = 0; i < 50; i++) {
            assertThat(consumir(Cota.LOGIN_POR_IP, ip)).isPresent();
        }

        relogio().avancar(Duration.ofSeconds(2));

        assertThat(consumir(Cota.LOGIN_POR_IP, ip)).isEmpty();
    }

    @Test
    void deve_separar_as_cotas_e_os_ips() {
        // prova: esgotar o login não esgota o cadastro nem o vizinho · mata: um balde só
        String ip = ip();
        esgotar(Cota.LOGIN_POR_IP, ip, 30);

        assertThat(consumir(Cota.CADASTRO_POR_IP, ip)).isEmpty();
        assertThat(consumir(Cota.LOGIN_POR_IP, ip())).isEmpty();
        assertThat(consumir(Cota.LOGIN_POR_IP, ip)).isPresent();
    }

    @Test
    void deve_deixar_passar_exatamente_30_quando_60_pedidos_chegam_juntos() throws Exception {
        // prova: o consumo é atômico · mata: ler o saldo e gravar depois
        String ip = ip();
        ExecutorService piscina = Executors.newFixedThreadPool(20);
        try {
            List<Future<Optional<Duration>>> futuras = new ArrayList<>();
            for (int i = 0; i < 60; i++) {
                futuras.add(piscina.submit(() -> consumir(Cota.LOGIN_POR_IP, ip)));
            }
            int passaram = 0;
            for (Future<Optional<Duration>> f : futuras) {
                passaram += f.get().isEmpty() ? 1 : 0;
            }

            assertThat(passaram).isEqualTo(30);
        } finally {
            piscina.shutdownNow();
        }
    }

    private static String email() {
        return "test-" + java.util.UUID.randomUUID() + "@exemplo.com";
    }

    @Test
    void deve_recusar_o_11o_pedido_de_redefinicao_do_mesmo_ip_na_hora() {
        // prova: M-0011, 10/h por IP (D6) · mata: teto ou janela de outra cota
        String ip = ip();
        esgotar(Cota.ESQUECI_POR_IP, ip, 10);

        Duration espera = consumir(Cota.ESQUECI_POR_IP, ip).orElseThrow();

        assertThat(espera).isGreaterThan(Duration.ofSeconds(350)).isLessThanOrEqualTo(Duration.ofSeconds(360));
        assertThat(consumir(Cota.CADASTRO_POR_IP, ip)).isEmpty();
    }

    @Test
    void deve_recusar_o_4o_pedido_de_redefinicao_do_mesmo_email_em_qualquer_caixa_na_hora() {
        // prova: 3/h por e-mail, sem inundar a caixa de ninguém · mata: chave sensível à caixa; teto do IP no e-mail
        String email = email();
        esgotar(Cota.ESQUECI_POR_EMAIL, email, 3);

        Duration espera = consumir(Cota.ESQUECI_POR_EMAIL, email.toUpperCase(java.util.Locale.ROOT)).orElseThrow();

        assertThat(espera).isGreaterThan(Duration.ofSeconds(1150)).isLessThanOrEqualTo(Duration.ofSeconds(1200));
        assertThat(consumir(Cota.ESQUECI_POR_EMAIL, email())).isEmpty();
        relogio().avancar(Duration.ofMinutes(20));
        assertThat(consumir(Cota.ESQUECI_POR_EMAIL, email)).isEmpty();
        assertThat(consumir(Cota.ESQUECI_POR_EMAIL, email)).isPresent();
    }
}
