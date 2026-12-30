package com.fintrack.accounts.api;

import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import com.fintrack.shared.money.Money;
import com.fintrack.shared.web.NomeDeExibicao;
import com.fintrack.shared.web.TextoEstrito;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import tools.jackson.databind.annotation.JsonDeserialize;

/**
 * Campo ausente fica como está; {@code null} limpa um opcional e é recusado nos demais. Não é um record porque só o
 * setter, chamado apenas quando o campo vem, distingue o ausente do nulo.
 */
@Schema(name = "UpdateAccountRequest")
class UpdateAccountRequest {

    @NomeDeExibicao
    @Schema(description = "openapi.contas.name", minLength = 1, maxLength = 100, example = "Conta principal")
    private String name;

    @Schema(description = "openapi.contas.openingBalance")
    private Money openingBalance;

    @Schema(description = "openapi.contas.institutionId", types = {"string", "null"}, format = "uuid")
    private UUID institutionId;

    @Pattern(regexp = "^[0-9]{4}$", message = "{validation.quatro-digitos}")
    @Schema(description = "openapi.contas.numberLast4", types = {"string", "null"}, example = "1234")
    private String numberLast4;

    @Schema(description = "openapi.contas.creditLimit")
    private Money creditLimit;

    @Min(1) @Max(31)
    @Schema(description = "openapi.contas.closingDay", types = {"integer", "null"}, format = "int32", minimum = "1",
            maximum = "31")
    private Integer closingDay;

    @Min(1) @Max(31)
    @Schema(description = "openapi.contas.dueDay", types = {"integer", "null"}, format = "int32", minimum = "1",
            maximum = "31")
    private Integer dueDay;

    private final Set<String> limpos = new HashSet<>();

    public String getName() {
        return name;
    }

    @JsonSetter(nulls = Nulls.FAIL)
    @JsonDeserialize(using = TextoEstrito.class)
    public void setName(String name) {
        this.name = name.strip();
    }

    public Money getOpeningBalance() {
        return openingBalance;
    }

    @JsonSetter(nulls = Nulls.FAIL)
    public void setOpeningBalance(Money openingBalance) {
        this.openingBalance = openingBalance;
    }

    public UUID getInstitutionId() {
        return institutionId;
    }

    public void setInstitutionId(UUID institutionId) {
        this.institutionId = institutionId;
        anotar("institutionId", institutionId);
    }

    public String getNumberLast4() {
        return numberLast4;
    }

    @JsonDeserialize(using = TextoEstrito.class)
    public void setNumberLast4(String numberLast4) {
        this.numberLast4 = numberLast4;
        anotar("numberLast4", numberLast4);
    }

    public Money getCreditLimit() {
        return creditLimit;
    }

    public void setCreditLimit(Money creditLimit) {
        this.creditLimit = creditLimit;
        anotar("creditLimit", creditLimit);
    }

    public Integer getClosingDay() {
        return closingDay;
    }

    @JsonDeserialize(using = EntradaEstrita.Inteiro.class)
    public void setClosingDay(Integer closingDay) {
        this.closingDay = closingDay;
        anotar("closingDay", closingDay);
    }

    public Integer getDueDay() {
        return dueDay;
    }

    @JsonDeserialize(using = EntradaEstrita.Inteiro.class)
    public void setDueDay(Integer dueDay) {
        this.dueDay = dueDay;
        anotar("dueDay", dueDay);
    }

    /** Os opcionais que vieram como {@code null}. */
    Set<String> limpos() {
        return Set.copyOf(limpos);
    }

    boolean semCampos() {
        return name == null && openingBalance == null && institutionId == null && numberLast4 == null
                && creditLimit == null && closingDay == null && dueDay == null && limpos.isEmpty();
    }

    private void anotar(String campo, Object valor) {
        if (valor == null) {
            limpos.add(campo);
        }
    }
}
