package com.fintrack.transactions.api;

import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import com.fintrack.shared.money.Money;
import com.fintrack.shared.web.NomeDeExibicao;
import com.fintrack.shared.web.TextoEstrito;
import com.fintrack.transactions.domain.Direction;
import com.fintrack.transactions.domain.Frequency;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import tools.jackson.databind.annotation.JsonDeserialize;

/**
 * Campo ausente fica como está; {@code null} limpa um opcional e é recusado nos demais. Não é um record porque só o
 * setter, chamado apenas quando o campo vem, distingue o ausente do nulo.
 */
@Schema(name = "UpdateRecurrenceRequest")
class UpdateRecurrenceRequest {

    @Schema(description = "openapi.recorrencias.accountId")
    private UUID accountId;

    @Schema(description = "openapi.recorrencias.amount")
    private Money amount;

    @Schema(description = "openapi.recorrencias.direction")
    private Direction direction;

    @NomeDeExibicao
    @Schema(description = "openapi.recorrencias.description", minLength = 1, maxLength = 100, example = "Aluguel")
    private String description;

    @NomeDeExibicao
    @Schema(description = "openapi.recorrencias.merchantName", types = {"string", "null"}, minLength = 1,
            maxLength = 100)
    private String merchantName;

    @Schema(description = "openapi.recorrencias.categoryId", types = {"string", "null"}, format = "uuid")
    private UUID categoryId;

    @Schema(description = "openapi.recorrencias.frequency")
    private Frequency frequency;

    @Schema(description = "openapi.recorrencias.endDate", types = {"string", "null"}, format = "date")
    private LocalDate endDate;

    private final Set<String> limpos = new HashSet<>();

    public UUID getAccountId() {
        return accountId;
    }

    @JsonSetter(nulls = Nulls.FAIL)
    public void setAccountId(UUID accountId) {
        this.accountId = accountId;
    }

    public Money getAmount() {
        return amount;
    }

    @JsonSetter(nulls = Nulls.FAIL)
    public void setAmount(Money amount) {
        this.amount = amount;
    }

    public Direction getDirection() {
        return direction;
    }

    @JsonSetter(nulls = Nulls.FAIL)
    @JsonDeserialize(using = EntradaEstrita.Sentido.class)
    public void setDirection(Direction direction) {
        this.direction = direction;
    }

    public String getDescription() {
        return description;
    }

    @JsonSetter(nulls = Nulls.FAIL)
    @JsonDeserialize(using = TextoEstrito.class)
    public void setDescription(String description) {
        this.description = description.strip();
    }

    public String getMerchantName() {
        return merchantName;
    }

    @JsonDeserialize(using = TextoEstrito.class)
    public void setMerchantName(String merchantName) {
        this.merchantName = merchantName == null ? null : merchantName.strip();
        anotar("merchantName", merchantName);
    }

    public UUID getCategoryId() {
        return categoryId;
    }

    public void setCategoryId(UUID categoryId) {
        this.categoryId = categoryId;
        anotar("categoryId", categoryId);
    }

    public Frequency getFrequency() {
        return frequency;
    }

    @JsonSetter(nulls = Nulls.FAIL)
    @JsonDeserialize(using = EntradaEstrita.Periodicidade.class)
    public void setFrequency(Frequency frequency) {
        this.frequency = frequency;
    }

    public LocalDate getEndDate() {
        return endDate;
    }

    @JsonDeserialize(using = EntradaEstrita.Dia.class)
    public void setEndDate(LocalDate endDate) {
        this.endDate = endDate;
        anotar("endDate", endDate);
    }

    /** Os opcionais que vieram como {@code null}. */
    Set<String> limpos() {
        return Set.copyOf(limpos);
    }

    boolean semCampos() {
        return accountId == null && amount == null && direction == null && description == null
                && merchantName == null && categoryId == null && frequency == null && endDate == null
                && limpos.isEmpty();
    }

    private void anotar(String campo, Object valor) {
        if (valor == null) {
            limpos.add(campo);
        }
    }
}
