package com.fintrack.testsupport;

import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.ParameterContext;
import org.junit.jupiter.api.extension.ParameterResolutionException;
import org.junit.jupiter.api.extension.ParameterResolver;
import org.springframework.test.context.junit.jupiter.SpringExtension;

/** Injeta {@link ApiClient} (com contrato) em parâmetros de método de teste anotado com {@code @E2ETest}. */
public final class ApiClientResolver implements ParameterResolver {

    @Override
    public boolean supportsParameter(ParameterContext parametro, ExtensionContext contexto) {
        return parametro.getParameter().getType() == ApiClient.class;
    }

    @Override
    public Object resolveParameter(ParameterContext parametro, ExtensionContext contexto) {
        String porta = SpringExtension.getApplicationContext(contexto).getEnvironment().getProperty("local.server.port");
        if (porta == null) {
            throw new ParameterResolutionException("local.server.port ausente: o teste precisa de RANDOM_PORT");
        }
        return ApiClient.comContrato(Integer.parseInt(porta), Repo.doRepositorio("docs/artifacts/api.yml"));
    }
}
