package com.fintrack.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.EvaluationResult;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Prova que cada regra MORDE: aplica R1 a R12 às violações plantadas em {@code exemplo.plantadas} (fora de
 * {@code com.fintrack}, para o Spring e o Hibernate nunca as enxergarem) e confere que acusa as culpadas e
 * poupa as amostras negativas. É a automação da verificação "violação plantada deixa vermelho" do ADR-0002 seção 10.
 */
class FintrackArchRulesTest {

    private static final String RAIZ = "exemplo.plantadas";

    private static final JavaClasses PLANTADAS = new ClassFileImporter().importPackages(RAIZ);

    private static List<String> acusadas(ArchRule regra) {
        EvaluationResult resultado = regra.evaluate(PLANTADAS);
        assertThat(resultado.hasViolation()).as("%s deveria acusar violação", regra.getDescription()).isTrue();
        return resultado.getFailureReport().getDetails();
    }

    private static void confere(List<String> detalhes, List<String> culpadas, List<String> inocentes) {
        String tudo = String.join("\n", detalhes);
        for (String culpada : culpadas) {
            assertThat(tudo).as("deveria acusar %s", culpada).contains(culpada);
        }
        for (String inocente : inocentes) {
            assertThat(tudo).as("não deveria acusar %s", inocente).doesNotContain(inocente);
        }
    }

    @Test
    void deve_acusar_r1_quando_o_dominio_depende_de_jpa_ou_spring() {
        confere(acusadas(FintrackArchRules.r1(RAIZ)),
                List.of("DominioComFramework", "DominioComSpring"), List.of("DominioPuro"));
    }

    @Test
    void deve_acusar_r2_quando_application_depende_de_infrastructure_ou_api() {
        confere(acusadas(FintrackArchRules.r2(RAIZ)),
                List.of("CasoDeUsoUsaInfra", "CasoDeUsoUsaApi"), List.of("CasoDeUsoLimpo"));
    }

    @Test
    void deve_acusar_r3_quando_api_toca_infrastructure_ou_expoe_entity() {
        confere(acusadas(FintrackArchRules.r3(RAIZ)),
                List.of("ApiUsaInfra", "ApiExpoeEntity.obter", "ApiExpoeEntity.salvar"), List.of("ApiLimpa"));
    }

    @Test
    void deve_acusar_r4_quando_entra_em_pacote_interno_de_outro_modulo_ou_shared_conhece_modulo() {
        confere(acusadas(FintrackArchRules.r4(RAIZ)),
                List.of("AcessaInfraDeOutroModulo", "ConheceModulo"), List.of("AcessaPortaPublica", "CicloA", "CicloB"));
    }

    @Test
    void deve_acusar_r5_quando_dois_modulos_formam_ciclo_mesmo_por_portas_publicas() {
        List<String> detalhes = acusadas(FintrackArchRules.r5(RAIZ));
        assertThat(String.join("\n", detalhes)).contains("budgets").contains("notifications");
    }

    @Test
    void deve_acusar_r6_quando_reports_usa_porta_que_nao_e_query_ou_alguem_depende_de_reports() {
        confere(acusadas(FintrackArchRules.r6(RAIZ)),
                List.of("ReportsEscreve", "DependeDeReports"), List.of("ReportsLe"));
    }

    @Test
    void deve_acusar_r7_quando_ha_double_float_ou_caixa_em_domain_de_dinheiro_e_em_shared() {
        confere(acusadas(FintrackArchRules.r7(RAIZ)),
                List.of("DominioComDouble", "ContaComBoxed", "MoneyComFloat"), List.of("DominioPuro", "AuthComDouble"));
    }

    @Test
    void deve_acusar_r8_quando_controller_injeta_repository_pelo_nome_ou_pelo_tipo() {
        confere(acusadas(FintrackArchRules.r8(RAIZ)),
                List.of("ControllerComRepo", "ControllerComSpringData"), List.of("ControllerLimpo"));
    }

    @Test
    void deve_acusar_r9_quando_le_o_relogio_do_sistema_e_poupar_o_clock_injetado_e_a_configuracao() {
        confere(acusadas(FintrackArchRules.r9(RAIZ)),
                List.of("RelogioDireto.agora", "RelogioDireto.milis", "RelogioDireto.relogio", "RelogioDireto.hoje",
                        "RelogioDireto.outro"),
                List.of("RelogioInjetado", "ConfigDoClock"));
    }

    @Test
    void deve_acusar_r10_quando_a_classe_de_teste_chama_thread_sleep() {
        confere(acusadas(FintrackArchRules.r10(RAIZ)), List.of("DormeNoTeste"), List.of("NaoDorme"));
    }

    @Test
    void deve_acusar_r11_quando_scheduled_nao_tem_scheduler_lock() {
        confere(acusadas(FintrackArchRules.r11(RAIZ)), List.of("JobSemLock"), List.of("JobComLock"));
    }

    @Test
    void deve_acusar_r13_quando_security_passa_da_porta_de_auth_ou_um_modulo_depende_de_security() {
        confere(acusadas(FintrackArchRules.r13(RAIZ)),
                List.of("SegurancaUsaPortaDeSaida", "SegurancaUsaOutroModulo", "ModuloUsaSeguranca"),
                List.of("SegurancaLimpa"));
    }

    @Test
    void deve_acusar_r14_quando_alguem_de_fora_usa_o_adaptador_ou_ele_passa_da_fronteira() {
        confere(acusadas(FintrackArchRules.r14(RAIZ)),
                List.of("UsaAdaptadorDeFora", "AdaptadorBetaUsaAlfa", "AdaptadorUsaOutroModulo", "PortaComHttp"),
                List.of("AdaptadorLimpo", "ClienteHttpComum"));
    }

    @Test
    void deve_acusar_r12_quando_producao_depende_de_testsupport_ou_mockito() {
        confere(acusadas(FintrackArchRules.r12(RAIZ)),
                List.of("UsaTestSupport", "UsaMockito"), List.of("AcessaPortaPublica"));
    }
}
