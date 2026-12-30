package com.fintrack.shared.web;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** De 1 a 100 caracteres, com algo visível e sem controle, quebra de linha ou inversor de escrita. Nulo passa. */
@Documented
@Constraint(validatedBy = NomeDeExibicaoValidator.class)
@Target(ElementType.FIELD)
@Retention(RetentionPolicy.RUNTIME)
public @interface NomeDeExibicao {

    String message() default "{validation.nome}";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
}
