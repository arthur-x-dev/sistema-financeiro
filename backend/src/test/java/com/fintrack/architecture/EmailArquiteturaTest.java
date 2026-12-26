package com.fintrack.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

/**
 * M-0011: só o adaptador de {@code notifications} fala SMTP; os outros módulos usam a porta {@code NotificationSender}.
 * Nasce verde e guarda o desenho.
 */
class EmailArquiteturaTest {

    private static final JavaClasses PRODUCAO = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS).importPackages("com.fintrack");

    @Test
    void deve_manter_o_smtp_dentro_de_notifications_quando_le_o_codigo() {
        // prova: a Fase 4 amplia um lugar só · mata: auth enviando e-mail por conta própria
        noClasses().that().resideOutsideOfPackage("com.fintrack.notifications.infrastructure..")
                .should().dependOnClassesThat().resideInAnyPackage("org.springframework.mail..", "jakarta.mail..")
                .check(PRODUCAO);
    }
}
