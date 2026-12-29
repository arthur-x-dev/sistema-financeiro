package com.fintrack.shared.openapi;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * O valor do parâmetro de caminho no {@code instance} do exemplo de um status, quando o que o {@link OpenApiConfig}
 * escolhe (o primeiro do enum) daria outro status.
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface ExemploDeCaminho {

    String status();

    String parametro();

    String valor();
}
