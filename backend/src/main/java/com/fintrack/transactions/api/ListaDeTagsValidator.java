package com.fintrack.transactions.api;

import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import java.util.List;

public class ListaDeTagsValidator implements ConstraintValidator<ListaDeTags, List<String>> {

    @Override
    public boolean isValid(List<String> tags, ConstraintValidatorContext contexto) {
        return tags == null || tags.size() <= ListaDeTags.MAXIMO && tags.stream().allMatch(TextoDeTag::valido);
    }
}
