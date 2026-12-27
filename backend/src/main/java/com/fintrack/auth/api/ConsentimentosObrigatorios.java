package com.fintrack.auth.api;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** O conjunto de consentimentos tem de ser o dos obrigatórios, e só eles: os outros se concedem à parte. */
@Documented
@Constraint(validatedBy = ConsentimentosObrigatoriosValidator.class)
@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.METHOD, ElementType.RECORD_COMPONENT})
@Retention(RetentionPolicy.RUNTIME)
@interface ConsentimentosObrigatorios {

    String message() default "{validation.consents}";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
}
