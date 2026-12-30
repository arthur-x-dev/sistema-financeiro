package com.fintrack.shared.money;

import static org.assertj.core.api.Assertions.assertThat;

import io.swagger.v3.core.converter.AnnotatedType;
import io.swagger.v3.core.converter.ModelConverters;
import io.swagger.v3.oas.models.media.Schema;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * M-0046: o que o OpenAPI vai publicar para um campo {@code Money} é o que o conversor escreve. Sem isto, a primeira
 * rota com dinheiro publica {@code amount} numérico e {@code currency} objeto, lidos dos componentes do record.
 */
class MoneyEsquemaTest {

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void deve_publicar_valor_e_moeda_como_texto_obrigatorio_quando_o_contrato_e_gerado() {
        // prova: o esquema de `Money` · mata: esquema derivado do record (number e objeto); campo sem `required`
        Map<String, Schema> esquemas = ModelConverters.getInstance(true)
                .readAllAsResolvedSchema(new AnnotatedType(Money.class)).referencedSchemas;
        Schema<?> dinheiro = esquemas.get("Money");

        assertThat(dinheiro).as("esquema Money em %s", esquemas.keySet()).isNotNull();
        Map<String, Schema> campos = (Map) dinheiro.getProperties();
        assertThat(campos).containsOnlyKeys("amount", "currency");
        assertThat(campos.get("amount").getTypes()).containsExactly("string");
        assertThat(campos.get("currency").getTypes()).containsExactly("string");
        assertThat(dinheiro.getRequired()).containsExactlyInAnyOrder("amount", "currency");
    }
}
