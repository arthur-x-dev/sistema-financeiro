package com.fintrack.auth.infrastructure.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.auth.application.port.out.BloqueioDeLogin;
import com.fintrack.auth.application.port.out.Reserva;
import com.fintrack.testsupport.TestClock;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * M-0010, o contrato do bloqueio progressivo (D6), o mesmo para o adaptador em memória ({@code BloqueioEmMemoriaTest}) e
 * para o que a aplicação monta sobre o Redis ({@code BloqueioNoRedisIT}). O tempo é o do {@link TestClock}: nada de
 * espera real. Cada caso usa um e-mail próprio, porque o Redis é compartilhado.
 */
@Tag("seguranca")
abstract class BloqueioDeLoginContrato {

    abstract BloqueioDeLogin bloqueio();

    abstract TestClock relogio();

    /** O mesmo adaptador lendo outro relógio, para os casos em que o {@link TestClock}, que só avança, não serve. */
    abstract BloqueioDeLogin bloqueioCom(Clock relogio);

    static String email() {
        return "test-" + UUID.randomUUID() + "@exemplo.com";
    }

    private Reserva reservar(String email) {
        return bloqueio().reservar(email);
    }

    /** As 5 primeiras tentativas, todas permitidas. */
    private void cincoTentativas(String email) {
        for (int i = 0; i < 5; i++) {
            assertThat(reservar(email).permitida()).as("tentativa %d", i + 1).isTrue();
        }
    }

    private void exigeBloqueio(String email, Duration esperado) {
        Reserva r = reservar(email);
        assertThat(r.permitida()).as("bloqueado por %s", esperado).isFalse();
        // o TestClock anda 1 ms por leitura: a espera restante é um pouco menor que a duração do bloqueio
        assertThat(r.espera()).isLessThanOrEqualTo(esperado).isGreaterThan(esperado.minusSeconds(1));
    }

    @Test
    void deve_permitir_5_tentativas_e_recusar_a_6a_por_1_minuto() {
        // prova: D6 · mata: limiar 4 ou 6; bloqueio de outra duração; espera zero na recusa
        String email = email();

        for (int i = 1; i <= 5; i++) {
            Reserva r = reservar(email);
            assertThat(r.permitida()).as("tentativa %d", i).isTrue();
            assertThat(r.espera()).isEqualTo(Duration.ZERO);
            assertThat(r.bloqueiaSeFalhar()).as("só a 5ª arma o bloqueio (tentativa %d)", i).isEqualTo(i == 5);
        }

        exigeBloqueio(email, Duration.ofMinutes(1));
    }

    @Test
    void deve_dobrar_a_cada_nova_falha_ate_15_minutos_quando_o_bloqueio_anterior_vence() {
        // prova: 1, 2, 4, 8, 15, 15 · mata: sem dobrar; sem teto (16, 32); exigir mais 5 falhas; contagem zerada ao vencer
        String email = email();
        cincoTentativas(email);
        List<Integer> minutos = List.of(1, 2, 4, 8, 15, 15, 15);

        for (int i = 0; i < minutos.size(); i++) {
            exigeBloqueio(email, Duration.ofMinutes(minutos.get(i)));
            relogio().avancar(Duration.ofMinutes(minutos.get(i)));
            if (i + 1 < minutos.size()) {
                Reserva r = reservar(email);
                assertThat(r.permitida()).as("uma tentativa depois do bloqueio %d", i + 1).isTrue();
                assertThat(r.bloqueiaSeFalhar()).isTrue();
            }
        }
    }

    @Test
    void deve_contar_a_espera_regressiva_e_liberar_so_quando_o_bloqueio_vence() {
        // prova: Retry-After é o que falta, não a duração cheia · mata: espera constante; liberar antes da hora
        String email = email();
        cincoTentativas(email);

        relogio().avancar(Duration.ofSeconds(30));
        assertThat(reservar(email).espera()).isBetween(Duration.ofSeconds(29), Duration.ofSeconds(30));

        relogio().avancar(Duration.ofSeconds(29));
        assertThat(reservar(email).permitida()).as("falta menos de 1 s").isFalse();

        relogio().avancar(Duration.ofSeconds(1));
        assertThat(reservar(email).permitida()).isTrue();
    }

    @Test
    void deve_nao_contar_nem_esticar_o_bloqueio_quando_a_tentativa_e_recusada() {
        // prova: martelar a conta não a prende para sempre nem sobe a escada · mata: recusa que conta ou renova
        String email = email();
        cincoTentativas(email);
        relogio().avancar(Duration.ofSeconds(50));
        for (int i = 0; i < 20; i++) {
            assertThat(reservar(email).permitida()).isFalse();
        }

        relogio().avancar(Duration.ofSeconds(10));

        assertThat(reservar(email).permitida()).isTrue();
        exigeBloqueio(email, Duration.ofMinutes(2));
    }

    @Test
    void deve_zerar_a_contagem_e_a_escada_quando_o_login_vale() {
        // prova: «zera no login certo» · mata: liberar só o bloqueio e manter o nível
        String email = email();
        cincoTentativas(email);
        relogio().avancar(Duration.ofMinutes(1));
        assertThat(reservar(email).permitida()).isTrue();

        bloqueio().liberar(email);

        cincoTentativas(email);
        exigeBloqueio(email, Duration.ofMinutes(1));
    }

    @Test
    void deve_guardar_a_contagem_por_24_horas_depois_da_ultima_falha() {
        // prova: esperar pouco não zera a escada · mata: memória de 15 min (TTL = bloqueio); janela fixa desde a 1ª falha
        String email = email();
        for (int i = 0; i < 4; i++) {
            reservar(email);
        }
        relogio().avancar(Duration.ofHours(23).plusMinutes(59));

        Reserva quinta = reservar(email);

        assertThat(quinta.permitida()).isTrue();
        assertThat(quinta.bloqueiaSeFalhar()).isTrue();

        relogio().avancar(Duration.ofHours(23).plusMinutes(59));
        assertThat(reservar(email).permitida()).as("a 6ª, quase 48 h depois da 1ª").isTrue();
        exigeBloqueio(email, Duration.ofMinutes(2));
    }

    @Test
    void deve_esquecer_a_contagem_e_a_escada_depois_de_24_horas_sem_falha() {
        // prova: erro de anteontem não bloqueia hoje · mata: contagem que nunca expira
        String email = email();
        cincoTentativas(email);
        relogio().avancar(Duration.ofHours(24));

        cincoTentativas(email);

        exigeBloqueio(email, Duration.ofMinutes(1));
    }

    @Test
    void deve_contar_por_email_sem_misturar_um_com_o_outro() {
        // prova: a chave é o e-mail · mata: contador global
        String a = email();
        cincoTentativas(a);

        assertThat(reservar(email()).permitida()).isTrue();
        assertThat(reservar(a).permitida()).isFalse();
    }

    @Test
    void deve_contar_junto_as_grafias_que_o_citext_trata_como_o_mesmo_email() {
        // prova: a caixa não fura o limite; o Postgres leva İ para i, o Kelvin para k e Σ para σ (nunca ς) · mata: chave
        // sem normalizar; toLowerCase() no locale turco; String.toLowerCase (İ vira dois caracteres; Σ final vira ς)
        String marca = UUID.randomUUID().toString();
        String base = "test-iki-" + marca + "@exemplo.com";
        cincoTentativas(base);
        for (String variante : List.of(base.toUpperCase(Locale.ROOT), "Test-İki-" + marca + "@Exemplo.com",
                "test-i\u212Ai-" + marca + "@exemplo.com")) {
            assertThat(reservar(variante).permitida()).as(variante).isFalse();
        }

        String grego = "test-οδοσ-" + marca + "@exemplo.com";
        cincoTentativas(grego);
        assertThat(reservar("test-ΟΔΟΣ-" + marca + "@exemplo.com").permitida()).isFalse();
    }

    @Test
    void deve_permitir_e_contar_quando_o_instante_lido_e_anterior_ao_da_ultima_tentativa_abaixo_do_limiar() {
        // prova: 1ª à 4ª não bloqueiam, mesmo que quem leu o relógio antes seja atendido depois (concorrência, relógio
        // acertado para trás) · mata: recusar só porque «agora» é anterior à última; deixar passar sem contar
        Instant inicio = TestClock.INICIO;
        RelogioAjustavel relogio = new RelogioAjustavel(inicio);
        BloqueioDeLogin bloqueio = bloqueioCom(relogio);
        String email = email();
        assertThat(bloqueio.reservar(email).permitida()).isTrue();

        relogio.agora = inicio.minusMillis(1);
        Reserva atrasada = bloqueio.reservar(email);

        assertThat(atrasada.permitida()).as("2ª tentativa, com 1 falha contada").isTrue();
        assertThat(atrasada.espera()).isEqualTo(Duration.ZERO);
        assertThat(atrasada.bloqueiaSeFalhar()).isFalse();

        relogio.agora = inicio;
        assertThat(bloqueio.reservar(email).bloqueiaSeFalhar()).as("3ª").isFalse();
        assertThat(bloqueio.reservar(email).bloqueiaSeFalhar()).as("4ª").isFalse();
        assertThat(bloqueio.reservar(email).bloqueiaSeFalhar()).as("5ª: a atrasada contou").isTrue();
        assertThat(bloqueio.reservar(email).permitida()).as("6ª").isFalse();
    }

    @Test
    void deve_permitir_exatamente_5_quando_20_tentativas_chegam_juntas() throws Exception {
        // prova: conferir e contar é um passo só · mata: ler o contador e gravar depois
        String email = email();
        int total = 20;
        CountDownLatch largada = new CountDownLatch(1);
        ExecutorService piscina = Executors.newFixedThreadPool(total);
        try {
            List<Future<Reserva>> futuras = new ArrayList<>();
            for (int i = 0; i < total; i++) {
                Callable<Reserva> tentativa = () -> {
                    largada.await();
                    return reservar(email);
                };
                futuras.add(piscina.submit(tentativa));
            }
            largada.countDown();
            List<Reserva> respostas = new ArrayList<>();
            for (Future<Reserva> f : futuras) {
                respostas.add(f.get());
            }

            assertThat(respostas.stream().filter(Reserva::permitida)).hasSize(5);
            assertThat(respostas.stream().filter(Reserva::bloqueiaSeFalhar).filter(Reserva::permitida)).hasSize(1);
        } finally {
            piscina.shutdownNow();
        }
    }

    /** Relógio que o caso põe onde quiser, inclusive para trás. */
    private static final class RelogioAjustavel extends Clock {

        private Instant agora;

        private RelogioAjustavel(Instant agora) {
            this.agora = agora;
        }

        @Override
        public Instant instant() {
            return agora;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zona) {
            return this;
        }
    }
}
