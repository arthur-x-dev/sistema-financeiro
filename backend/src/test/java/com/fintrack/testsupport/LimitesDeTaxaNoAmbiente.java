package com.fintrack.testsupport;

import java.util.Map;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

/**
 * Limites por IP altos para TODA aplicação Spring que a suíte sobe (M-0010; ADR-0002 M12): os testes saem todos de
 * {@code 127.0.0.1} e dividem um Redis. Vai pelos nomes das variáveis de ambiente, como {@link ChaveJwtNoAmbiente}: quem
 * testa o limite sobrescreve {@code fintrack.rate-limit.*}. O padrão de produção (30, 10 e, na M-0011, 10 pedidos de redefinição) continua no
 * {@code application.yml} e é conferido pelo {@code LimiteConfiguracaoTest}.
 */
public class LimitesDeTaxaNoAmbiente implements EnvironmentPostProcessor {

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment ambiente, SpringApplication aplicacao) {
        ambiente.getPropertySources().addFirst(new MapPropertySource("limites-de-taxa-de-teste", Map.of(
                "FINTRACK_LOGIN_LIMIT_PER_IP", "1000000",
                "FINTRACK_SIGNUP_LIMIT_PER_IP", "1000000",
                "FINTRACK_FORGOT_LIMIT_PER_IP", "1000000")));
    }
}
