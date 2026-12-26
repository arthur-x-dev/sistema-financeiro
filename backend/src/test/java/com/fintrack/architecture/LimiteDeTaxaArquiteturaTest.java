package com.fintrack.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

/**
 * M-0010: o caso de uso não conhece Redis nem Bucket4j; fala com as portas de {@code auth.application.port.out}. Nasce
 * verde (hoje ninguém usa essas bibliotecas) e guarda o desenho.
 */
class LimiteDeTaxaArquiteturaTest {

    private static final JavaClasses PRODUCAO = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS).importPackages("com.fintrack");

    @Test
    void deve_manter_redis_e_bucket4j_fora_da_aplicacao_e_da_api_quando_le_o_codigo() {
        // prova: a aplicação fala com as portas · mata: LoginService ou controller falando com o Redis ou com o Bucket4j
        noClasses().that().resideInAnyPackage("com.fintrack..application..", "com.fintrack..api..")
                .should().dependOnClassesThat().resideInAnyPackage("io.github.bucket4j..", "io.lettuce..",
                        "org.springframework.data.redis..")
                .check(PRODUCAO);
    }
}
