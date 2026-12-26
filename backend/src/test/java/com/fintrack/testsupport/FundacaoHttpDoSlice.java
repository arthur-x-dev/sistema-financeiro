package com.fintrack.testsupport;

import com.fintrack.auth.application.port.in.Authenticate;
import exemplo.fundacaohttp.ControladorDeContrato;
import java.util.Optional;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Import;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;

/**
 * Monta, na fatia {@code @WebMvcTest}, TUDO o que a M-0004 põe nos pacotes de fundação (web, problem, paging, i18n e
 * security), sem depender de o implementador ter escolhido {@code @ControllerAdvice}, {@code @Component} ou
 * {@code @Configuration}: a fatia padrão só carrega as duas primeiras formas. Junta o controller de teste, que mora
 * fora de {@code com.fintrack}, e liga a segurança por método para o caso do 403.
 */
@TestConfiguration(proxyBeanMethods = false)
@EnableMethodSecurity
@ComponentScan(basePackages = {
    "com.fintrack.shared.web", "com.fintrack.shared.problem", "com.fintrack.shared.paging",
    "com.fintrack.shared.i18n", "com.fintrack.security"},
        excludeFilters = @ComponentScan.Filter(type = FilterType.ANNOTATION, classes = TestConfiguration.class))
@Import(ControladorDeContrato.class)
public class FundacaoHttpDoSlice {

    /**
     * A cadeia de segurança consome a porta {@link Authenticate} (M-0029). Na fatia sem {@code auth.application}, nenhum
     * bearer vale; quem testa o bearer a troca por {@code @MockitoBean}.
     */
    @Bean
    Authenticate nenhumBearerVale() {
        return token -> Optional.empty();
    }
}
