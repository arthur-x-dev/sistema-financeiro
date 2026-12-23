package com.fintrack.testsupport;

import java.util.Map;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

/**
 * Entrega a chave de {@link ChaveJwtDeTeste} a TODA aplicação Spring que a suíte sobe (registrado em
 * {@code META-INF/spring.factories}), pelos nomes das variáveis de ambiente: o {@code application.yml} as lê por
 * {@code ${...}}. Vem antes do ambiente da máquina, para a suíte não depender de quem a roda. Quem testa a chave
 * ausente ou inválida sobrescreve a propriedade {@code fintrack.jwt.*}.
 */
public class ChaveJwtNoAmbiente implements EnvironmentPostProcessor {

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment ambiente, SpringApplication aplicacao) {
        ambiente.getPropertySources().addFirst(new MapPropertySource("chave-jwt-de-teste", Map.of(
                "FINTRACK_JWT_PRIVATE_KEY", ChaveJwtDeTeste.emBase64(ChaveJwtDeTeste.PAR),
                "FINTRACK_JWT_KEY_ID", ChaveJwtDeTeste.KID)));
    }
}
