package com.fintrack.users.api;

import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import java.time.ZoneId;

class FusoIanaValidator implements ConstraintValidator<FusoIana, String> {

    @Override
    public boolean isValid(String fuso, ConstraintValidatorContext contexto) {
        return fuso == null || ZoneId.getAvailableZoneIds().contains(fuso);
    }
}
