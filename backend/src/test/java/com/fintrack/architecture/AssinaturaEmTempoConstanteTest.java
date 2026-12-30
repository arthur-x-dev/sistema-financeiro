package com.fintrack.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaMethodCall;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * M-0060: nenhum caso de comportamento vê a diferença entre {@code MessageDigest.isEqual} e {@code equals}. A conferência
 * aqui é estrutural, e só diz que o pacote que calcula o HMAC compara em tempo constante e não por vetor ingênuo.
 */
class AssinaturaEmTempoConstanteTest {

    @Test
    void deve_comparar_a_assinatura_em_tempo_constante() {
        // prova: comparação em tempo constante · mata: Arrays.equals ou equals do hexadecimal no lugar de isEqual
        List<JavaClass> agregador = new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages("com.fintrack.integrations.infrastructure.aggregator").stream().toList();
        List<String> chamadas = agregador.stream().flatMap(c -> c.getMethodCallsFromSelf().stream())
                .map(JavaMethodCall::getTarget).map(t -> t.getOwner().getName() + "." + t.getName()).toList();

        assertThat(chamadas).as("o adaptador calcula o HMAC").contains("javax.crypto.Mac.doFinal");
        assertThat(chamadas).contains("java.security.MessageDigest.isEqual").doesNotContain("java.util.Arrays.equals");
    }
}
