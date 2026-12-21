package com.fintrack.auth.api;

import com.fintrack.users.application.port.in.ConsentPurpose;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import java.util.Set;

/** Nulo é do {@code @NotNull}; aqui só o conteúdo. */
class ConsentimentosObrigatoriosValidator implements ConstraintValidator<ConsentimentosObrigatorios, Set<ConsentPurpose>> {

    @Override
    public boolean isValid(Set<ConsentPurpose> consentimentos, ConstraintValidatorContext contexto) {
        if (consentimentos == null) {
            return true;
        }
        return !consentimentos.contains(null) && consentimentos.contains(ConsentPurpose.TERMS)
                && consentimentos.contains(ConsentPurpose.DATA_PROCESSING);
    }
}
