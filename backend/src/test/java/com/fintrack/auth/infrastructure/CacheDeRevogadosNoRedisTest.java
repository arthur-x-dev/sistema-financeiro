package com.fintrack.auth.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fintrack.testsupport.TestClock;
import java.time.Duration;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.slf4j.LoggerFactory;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

/** M-0009, o atalho no Redis: a chave e a vida que ela tem, o que acontece quando o Redis falha e o que vai para o log. */
@Tag("seguranca")
class CacheDeRevogadosNoRedisTest {

    private static final UUID JTI = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-ffffffffffff");
    private static final String CHAVE = "fintrack:revogado:0198a1b2-c3d4-7e5f-8a9b-ffffffffffff";

    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    @SuppressWarnings("unchecked")
    private final ValueOperations<String, String> valores = mock(ValueOperations.class);
    private final Logger log = (Logger) LoggerFactory.getLogger(CacheDeRevogadosNoRedis.class);
    private final ListAppender<ILoggingEvent> linhas = new ListAppender<>();
    private Level nivelDeAntes;

    @BeforeEach
    void preparar() {
        when(redis.opsForValue()).thenReturn(valores);
        nivelDeAntes = log.getLevel();
        log.setLevel(Level.DEBUG);
        linhas.start();
        log.addAppender(linhas);
    }

    @AfterEach
    void soltarOLog() {
        log.detachAppender(linhas);
        log.setLevel(nivelDeAntes);
    }

    /** O primeiro {@code instant()} do relógio é {@link TestClock#INICIO}: a conta da validade fica exata. */
    private CacheDeRevogadosNoRedis cache() {
        return new CacheDeRevogadosNoRedis(redis, new TestClock());
    }

    static Stream<Duration> sobras() {
        return Stream.of(Duration.ofMillis(1), Duration.ofMillis(1500), Duration.ofMinutes(9));
    }

    @ParameterizedTest
    @MethodSource("sobras")
    void deve_gravar_a_chave_do_jti_com_o_tempo_que_resta_quando_o_token_ainda_vale(Duration resta) {
        // prova: chave, valor e TTL exatos; 1 ms ainda é vida · mata: outra chave; TTL fixo ou em segundos; «<= 1»
        cache().marcar(JTI, TestClock.INICIO.plus(resta));

        verify(valores).set(CHAVE, "1", resta);
        verifyNoMoreInteractions(valores);
    }

    static Stream<Duration> vencidos() {
        return Stream.of(Duration.ZERO, Duration.ofNanos(999_999), Duration.ofMillis(-1), Duration.ofHours(-1));
    }

    @ParameterizedTest
    @MethodSource("vencidos")
    void deve_nao_gravar_nada_quando_o_token_ja_venceu(Duration resta) {
        // prova: chave sem vida não vai ao Redis, que recusaria TTL zero · mata: «< 0»; TTL nulo ou negativo gravado
        cache().marcar(JTI, TestClock.INICIO.plus(resta));

        verifyNoInteractions(redis, valores);
        assertThat(linhas.list).isEmpty();
    }

    static Stream<RuntimeException> falhas() {
        return Stream.of(new RedisConnectionFailureException("test fora"), new QueryTimeoutException("test demorou"),
                new IllegalStateException("test qualquer"));
    }

    @ParameterizedTest
    @MethodSource("falhas")
    void deve_seguir_sem_lancar_e_dizer_que_nao_esta_quando_o_redis_falha(RuntimeException falha) {
        // prova: o Redis é atalho, quem decide é o banco (M3) · mata: falha que sobe; «está» na dúvida
        doThrow(falha).when(valores).set(any(), any(), any(Duration.class));
        when(redis.hasKey(CHAVE)).thenThrow(falha);
        CacheDeRevogadosNoRedis cache = cache();

        assertThatCode(() -> cache.marcar(JTI, TestClock.INICIO.plusSeconds(60))).doesNotThrowAnyException();
        assertThat(cache.marcado(JTI)).isFalse();
    }

    @Test
    void deve_dizer_que_esta_so_quando_o_redis_afirma_que_a_chave_existe() {
        // prova: nulo e falso são «não está» · mata: devolver sempre o mesmo; desempacotar o nulo; outra chave
        when(redis.hasKey(CHAVE)).thenReturn(Boolean.TRUE, Boolean.FALSE, null);
        CacheDeRevogadosNoRedis cache = cache();

        assertThat(cache.marcado(JTI)).isTrue();
        assertThat(cache.marcado(JTI)).isFalse();
        assertThat(cache.marcado(JTI)).isFalse();
    }

    @Test
    void deve_logar_so_quando_o_estado_muda_e_sem_o_jti() {
        // prova: um Redis fora não inunda o log, e o identificador do token não vai nele · mata: WARN a cada pedido; sem
        // aviso da volta; INFO a cada acerto; logar a mensagem da exceção, que traz a chave
        RuntimeException falha = new RedisConnectionFailureException("test sem resposta para " + CHAVE);
        when(redis.hasKey(CHAVE)).thenReturn(false).thenThrow(falha).thenReturn(false, true).thenThrow(falha);
        doThrow(falha).when(valores).set(any(), any(), any(Duration.class));
        CacheDeRevogadosNoRedis cache = cache();

        cache.marcado(JTI);
        assertThat(linhas.list).as("no ar desde o começo: nada a dizer").isEmpty();
        cache.marcado(JTI);
        cache.marcar(JTI, TestClock.INICIO.plusSeconds(60));
        assertThat(linhas.list).extracting(ILoggingEvent::getLevel).containsExactly(Level.WARN);
        cache.marcado(JTI);
        cache.marcado(JTI);
        assertThat(linhas.list).extracting(ILoggingEvent::getLevel).containsExactly(Level.WARN, Level.INFO);
        cache.marcado(JTI);

        assertThat(linhas.list).extracting(ILoggingEvent::getLevel).containsExactly(Level.WARN, Level.INFO, Level.WARN);
        assertThat(linhas.list).allSatisfy(linha -> {
            assertThat(linha.getFormattedMessage()).doesNotContain(JTI.toString());
            assertThat(linha.getThrowableProxy()).isNull();
        });
        assertThat(linhas.list.get(0).getFormattedMessage()).contains(RedisConnectionFailureException.class.getName());
    }

    @Test
    void deve_avisar_da_queda_e_da_volta_quando_quem_percebe_e_a_gravacao() {
        // prova: o logout grava, e a queda ou a volta que ele vê primeiro também sai no log · mata: só a leitura avisar
        doThrow(new RedisConnectionFailureException("test fora")).doNothing()
                .when(valores).set(any(), any(), any(Duration.class));
        CacheDeRevogadosNoRedis cache = cache();

        cache.marcar(JTI, TestClock.INICIO.plusSeconds(60));
        assertThat(linhas.list).extracting(ILoggingEvent::getLevel).containsExactly(Level.WARN);
        cache.marcar(JTI, TestClock.INICIO.plusSeconds(60));

        assertThat(linhas.list).extracting(ILoggingEvent::getLevel).containsExactly(Level.WARN, Level.INFO);
    }
}
