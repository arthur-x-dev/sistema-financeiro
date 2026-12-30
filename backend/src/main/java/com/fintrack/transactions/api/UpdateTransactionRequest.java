package com.fintrack.transactions.api;

import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import com.fintrack.shared.money.Money;
import com.fintrack.shared.web.NomeDeExibicao;
import com.fintrack.shared.web.TextoEstrito;
import com.fintrack.transactions.domain.Direction;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import tools.jackson.databind.annotation.JsonDeserialize;

/**
 * Campo ausente fica como está; {@code null} limpa um opcional e é recusado nos demais. Em {@code tags}, {@code null} e a
 * lista vazia limpam. Não é um record porque só o
 * setter, chamado apenas quando o campo vem, distingue o ausente do nulo.
 */
@Schema(name = "UpdateTransactionRequest")
class UpdateTransactionRequest {

    @Schema(description = "openapi.transacoes.accountId")
    private UUID accountId;

    @Schema(description = "openapi.transacoes.amount")
    private Money amount;

    @Schema(description = "openapi.transacoes.direction")
    private Direction direction;

    @Schema(description = "openapi.transacoes.bookedAt")
    private Instant bookedAt;

    @NomeDeExibicao
    @Schema(description = "openapi.transacoes.description", minLength = 1, maxLength = 100,
            example = "Compra no mercado")
    private String description;

    @NomeDeExibicao
    @Schema(description = "openapi.transacoes.merchantName", types = {"string", "null"}, minLength = 1,
            maxLength = 100)
    private String merchantName;

    @Schema(description = "openapi.transacoes.categoryId", types = {"string", "null"}, format = "uuid")
    private UUID categoryId;

    @Size(max = 500, message = "{validation.nota}")
    @Schema(description = "openapi.transacoes.notes", types = {"string", "null"}, maxLength = 500)
    private String notes;

    @Schema(description = "openapi.transacoes.international")
    private Boolean international;

    @ListaDeTags
    // o types do arraySchema o springdoc ignora: o null entra por esta anotação
    @Schema(types = {"array", "null"})
    @ArraySchema(maxItems = ListaDeTags.MAXIMO,
            arraySchema = @Schema(description = "openapi.transacoes.tags-edicao"),
            schema = @Schema(type = "string", minLength = 1, maxLength = TextoDeTag.MAXIMO, example = "viagem"))
    private List<String> tags;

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

    public Instant getBookedAt() {
        return bookedAt;
    }

    @JsonSetter(nulls = Nulls.FAIL)
    @JsonDeserialize(using = EntradaEstrita.Instante.class)
    public void setBookedAt(Instant bookedAt) {
        this.bookedAt = bookedAt;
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

    public String getNotes() {
        return notes;
    }

    @JsonDeserialize(using = TextoEstrito.class)
    public void setNotes(String notes) {
        this.notes = notes;
        anotar("notes", notes);
    }

    public Boolean getInternational() {
        return international;
    }

    @JsonSetter(nulls = Nulls.FAIL)
    @JsonDeserialize(using = EntradaEstrita.Booleano.class)
    public void setInternational(Boolean international) {
        this.international = international;
    }

    /** Nulo se o campo não veio; vazia se veio para limpar. */
    public List<String> getTags() {
        return tags == null ? null : List.copyOf(tags);
    }

    @JsonDeserialize(using = EntradaEstrita.Tags.class)
    public void setTags(List<String> tags) {
        this.tags = tags == null ? List.of() : List.copyOf(tags);
    }

    /** Os opcionais que vieram como {@code null}. */
    Set<String> limpos() {
        return Set.copyOf(limpos);
    }

    boolean semCampos() {
        return accountId == null && amount == null && direction == null && bookedAt == null && description == null
                && merchantName == null && categoryId == null && notes == null && international == null
                && tags == null && limpos.isEmpty();
    }

    private void anotar(String campo, Object valor) {
        if (valor == null) {
            limpos.add(campo);
        }
    }
}
