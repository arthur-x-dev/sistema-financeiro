package com.fintrack.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import java.io.IOException;
import java.io.InputStream;
import java.util.Properties;
import org.junit.jupiter.api.Test;

/**
 * R1 a R12 sobre o código REAL (ADR-0001 seção 2, ADR-0002 seção 7). Na Fase 0 vários pacotes de módulo ainda
 * estão vazios: as regras valem como catraca e a prova de que elas mordem está em {@link FintrackArchRulesTest}.
 */
class ArchitectureRulesTest {

    private static final String RAIZ = "com.fintrack";

    private static final JavaClasses PRODUCAO = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages(RAIZ);

    private static final JavaClasses SO_TESTES = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.ONLY_INCLUDE_TESTS)
            .importPackages(RAIZ);

    @Test
    void deve_enxergar_o_codigo_de_producao_quando_varre_com_fintrack() {
        // com failOnEmptyShould=false, varrer o pacote errado deixaria TODAS as regras verdes em silêncio
        assertThat(PRODUCAO.stream().map(c -> c.getName()))
                .contains("com.fintrack.FintrackApplication")
                .noneMatch(nome -> nome.startsWith("com.fintrack.testsupport"))
                .noneMatch(nome -> nome.startsWith("com.fintrack.architecture"));
    }

    @Test
    void deve_enxergar_as_classes_de_teste_quando_varre_so_testes() {
        assertThat(SO_TESTES.stream().map(c -> c.getName()))
                .contains("com.fintrack.architecture.ArchitectureRulesTest")
                .doesNotContain("com.fintrack.FintrackApplication");
    }

    @Test
    void deve_aceitar_pacotes_vazios_quando_e_o_comeco_da_fase_0() throws IOException {
        // ADR-0002 seção 7; a ficha da Fase 2 volta para true e este teste muda junto
        Properties p = new Properties();
        try (InputStream in = getClass().getResourceAsStream("/archunit.properties")) {
            assertThat(in).as("archunit.properties no classpath de teste").isNotNull();
            p.load(in);
        }
        assertThat(p.getProperty("archRule.failOnEmptyShould")).isEqualTo("false");
    }

    @Test
    void deve_manter_o_dominio_sem_framework_nem_camadas_externas_quando_aplica_r1() {
        FintrackArchRules.r1(RAIZ).check(PRODUCAO);
    }

    @Test
    void deve_manter_application_sem_api_nem_infrastructure_quando_aplica_r2() {
        FintrackArchRules.r2(RAIZ).check(PRODUCAO);
    }

    @Test
    void deve_manter_api_sem_infrastructure_nem_entity_exposta_quando_aplica_r3() {
        FintrackArchRules.r3(RAIZ).check(PRODUCAO);
    }

    @Test
    void deve_limitar_o_acesso_entre_modulos_as_portas_e_eventos_publicos_quando_aplica_r4() {
        FintrackArchRules.r4(RAIZ).check(PRODUCAO);
    }

    @Test
    void deve_manter_os_modulos_sem_ciclo_quando_aplica_r5() {
        FintrackArchRules.r5(RAIZ).check(PRODUCAO);
    }

    @Test
    void deve_manter_reports_somente_leitura_e_sem_dependentes_quando_aplica_r6() {
        FintrackArchRules.r6(RAIZ).check(PRODUCAO);
    }

    @Test
    void deve_manter_dinheiro_sem_ponto_flutuante_quando_aplica_r7() {
        FintrackArchRules.r7(RAIZ).check(PRODUCAO);
    }

    @Test
    void deve_manter_controllers_sem_repository_quando_aplica_r8() {
        FintrackArchRules.r8(RAIZ).check(PRODUCAO);
    }

    @Test
    void deve_ler_o_relogio_so_pelo_bean_clock_quando_aplica_r9() {
        FintrackArchRules.r9(RAIZ).check(PRODUCAO);
    }

    @Test
    void deve_manter_o_codigo_de_teste_sem_thread_sleep_quando_aplica_r10() {
        FintrackArchRules.r10(RAIZ).check(SO_TESTES);
    }

    @Test
    void deve_exigir_scheduler_lock_em_todo_scheduled_quando_aplica_r11() {
        FintrackArchRules.r11(RAIZ).check(PRODUCAO);
    }

    @Test
    void deve_manter_producao_sem_testsupport_junit_nem_mockito_quando_aplica_r12() {
        FintrackArchRules.r12(RAIZ).check(PRODUCAO);
    }

    @Test
    void deve_manter_security_so_com_a_porta_de_auth_e_sem_dependentes_quando_aplica_r13() {
        // prova: M-0029 · mata: o filtro usando o verificador, o caso de uso, o FindActiveUser ou o JDBC direto
        FintrackArchRules.r13(RAIZ).check(PRODUCAO);
    }
}
