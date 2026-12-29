package com.fintrack.users.api;

import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import com.fintrack.shared.web.NomeDeExibicao;
import com.fintrack.shared.web.TextoEstrito;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Pattern;
import tools.jackson.databind.annotation.JsonDeserialize;

/**
 * O corpo da edição do perfil: campo ausente fica como está. Não é um record porque {@code null} explícito tem de ser
 * recusado, e só o setter, chamado apenas quando o campo vem, distingue os dois casos.
 */
@Schema(name = "UpdateProfileRequest")
class UpdateProfileRequest {

    @NomeDeExibicao
    @Schema(description = "openapi.perfil.displayName", minLength = 1, maxLength = 100, example = "Ana")
    private String displayName;

    @Pattern(regexp = "pt-BR", message = "{validation.locale}")
    @Schema(description = "openapi.perfil.locale", allowableValues = "pt-BR", example = "pt-BR")
    private String locale;

    @FusoIana
    @Schema(description = "openapi.perfil.timezone", example = "America/Recife")
    private String timezone;

    public String getDisplayName() {
        return displayName;
    }

    @JsonSetter(nulls = Nulls.FAIL)
    @JsonDeserialize(using = TextoEstrito.class)
    public void setDisplayName(String displayName) {
        this.displayName = displayName.strip();
    }

    public String getLocale() {
        return locale;
    }

    @JsonSetter(nulls = Nulls.FAIL)
    @JsonDeserialize(using = TextoEstrito.class)
    public void setLocale(String locale) {
        this.locale = locale;
    }

    public String getTimezone() {
        return timezone;
    }

    @JsonSetter(nulls = Nulls.FAIL)
    @JsonDeserialize(using = TextoEstrito.class)
    public void setTimezone(String timezone) {
        this.timezone = timezone;
    }

    boolean semCampos() {
        return displayName == null && locale == null && timezone == null;
    }
}
