package com.fintrack.shared.openapi;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * O campo que o exemplo de 400 da rota mostra, quando o que o {@link OpenApiConfig} deriva da operação informa menos.
 * {@code chave} é a do bundle, nunca o texto.
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface ExemploDeCampo {

    String campo();

    String chave();
}
