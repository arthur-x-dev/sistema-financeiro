package com.fintrack.auth.api;

import com.fintrack.users.application.port.in.ConsentPurpose;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

/** Nulo é do {@code @NotNull}; aqui só o conteúdo. */
class ConsentimentosObrigatoriosValidator implements ConstraintValidator<ConsentimentosObrigatorios, Set<ConsentPurpose>> {

    private static final Set<ConsentPurpose> OBRIGATORIOS = Arrays.stream(ConsentPurpose.values())
            .filter(ConsentPurpose::mandatory).collect(Collectors.toSet());

    @Override
    public boolean isValid(Set<ConsentPurpose> consentimentos, ConstraintValidatorContext contexto) {
        return consentimentos == null || OBRIGATORIOS.equals(consentimentos);
    }
}
