package com.fintrack.integrations.contrato;

import com.fintrack.testsupport.TestClock;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Base64;
import java.util.Locale;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.context.annotation.Configurations;
import org.springframework.boot.convert.ApplicationConversionService;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import org.springframework.core.env.MapPropertySource;

/**
 * M-0060: monta a fiação de {@code integrations.infrastructure} como a aplicação a monta, só pelas variáveis de
 * ambiente da Fase 3 (seção 3.3). Não nomeia classe nem propriedade do adaptador. Do contexto, o adaptador recebe só o
 * {@link Clock} e o que o Jackson do Boot publica.
 */
public final class AgregadorDeTeste {

    private static final SecureRandom SORTEIO = new SecureRandom();

    private AgregadorDeTeste() {
    }

    /** {@code @TestConfiguration}: a varredura da aplicação real não a enxerga. */
    @TestConfiguration(proxyBeanMethods = false)
    @ComponentScan(basePackages = "com.fintrack.integrations.infrastructure",
            // M-0064: a fiação das conexões precisa de banco, e este contexto só tem o relógio e o Jackson
            // M-0068: a do webhook também (banco e broker)
            excludeFilters = @ComponentScan.Filter(type = FilterType.REGEX,
                    pattern = "com\\.fintrack\\.integrations\\.infrastructure\\.(connections|webhook)\\..*"))
    public static class Fiacao {
    }

    public static String segredo() {
        byte[] bytes = new byte[24];
        SORTEIO.nextBytes(bytes);
        return "segredo-test-" + HexFormat.of().formatHex(bytes);
    }

    /** O conjunto completo e válido para o provedor; o teste troca o que quiser. */
    public static Map<String, Object> variaveis(String provedor, String enderecoBase) {
        byte[] chave = new byte[32];
        SORTEIO.nextBytes(chave);
        String nome = provedor.toUpperCase(Locale.ROOT).replace('-', '_');
        Map<String, Object> variaveis = new LinkedHashMap<>();
        variaveis.put("FINTRACK_AGGREGATOR_PROVIDER", provedor);
        variaveis.put("FINTRACK_AGGREGATOR_BASE_URL", enderecoBase);
        variaveis.put("FINTRACK_AGGREGATOR_CLIENT_ID", "test-cliente");
        variaveis.put("FINTRACK_AGGREGATOR_CLIENT_SECRET", segredo());
        variaveis.put("FINTRACK_WEBHOOK_SECRET_" + nome, segredo());
        variaveis.put("FINTRACK_CRYPTO_KEYS", "k1:" + Base64.getEncoder().encodeToString(chave));
        variaveis.put("FINTRACK_CRYPTO_ACTIVE_KEY_ID", "k1");
        return variaveis;
    }

    public static AnnotationConfigApplicationContext abrir(Map<String, Object> variaveis, TestClock relogio) {
        AnnotationConfigApplicationContext contexto = new AnnotationConfigApplicationContext();
        contexto.getBeanFactory().setConversionService(ApplicationConversionService.getSharedInstance());
        contexto.getEnvironment().getPropertySources()
                .addFirst(new MapPropertySource("variaveis-do-teste", new HashMap<>(variaveis)));
        new ConfigDataApplicationContextInitializer().initialize(contexto);
        contexto.registerBean(Clock.class, () -> relogio);
        contexto.register(Configurations.getClasses(AutoConfigurations.of(JacksonAutoConfiguration.class)));
        contexto.register(Fiacao.class);
        contexto.refresh();
        return contexto;
    }
}
