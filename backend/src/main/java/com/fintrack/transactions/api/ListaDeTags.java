package com.fintrack.transactions.api;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Até 10 tags enviadas, cada uma na regra de {@link TextoDeTag}. Um erro só, no campo da lista. Nulo passa. */
@Documented
@Constraint(validatedBy = ListaDeTagsValidator.class)
@Target(ElementType.FIELD)
@Retention(RetentionPolicy.RUNTIME)
@interface ListaDeTags {

    int MAXIMO = 10;

    String message() default "{validation.tags}";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
}
