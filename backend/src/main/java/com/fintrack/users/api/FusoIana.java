package com.fintrack.users.api;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Um identificador da base IANA, com a caixa exata; deslocamento como {@code +03:00} não serve. Nulo passa. */
@Documented
@Constraint(validatedBy = FusoIanaValidator.class)
@Target(ElementType.FIELD)
@Retention(RetentionPolicy.RUNTIME)
@interface FusoIana {

    String message() default "{validation.fuso}";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
}
