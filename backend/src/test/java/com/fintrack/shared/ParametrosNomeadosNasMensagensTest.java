package com.fintrack.shared;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.Repo;
import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Properties;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * M-0037 (mutante 21 da M-0004): os parâmetros nomeados do Bean Validation. O {@code I18nCompletude} só compara os
 * numerados ({@code {0}}), e um {@code {value}} que sumisse da tradução passava.
 */
class ParametrosNomeadosNasMensagensTest {

    @ParameterizedTest
    @CsvSource({
        "Min, {value}", "Max, {value}", "DecimalMin, {value}", "DecimalMax, {value}", "Size, {min}", "Size, {max}"})
    void deve_interpolar_o_limite_nos_dois_bundles(String restricao, String parametro) throws IOException {
        // prova: a mensagem diz o limite em qualquer idioma · mata: tradução sem o `{value}`, o `{min}` ou o `{max}`
        for (String arquivo : new String[] {"messages.properties", "messages_pt_BR.properties"}) {
            Properties bundle = new Properties();
            try (Reader leitor = Files.newBufferedReader(Repo.backend().resolve("src/main/resources/" + arquivo),
                    StandardCharsets.UTF_8)) {
                bundle.load(leitor);
            }
            assertThat(bundle.getProperty("jakarta.validation.constraints." + restricao + ".message"))
                    .as(arquivo).contains(parametro);
        }
    }
}
