package com.fintrack.testsupport;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Locale;
import java.util.TimeZone;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.extension.ExtensionContext;

/**
 * O contrato do runner (ADR-0002 seção 7): fuso e locale hostis e ordem aleatória com semente. As três
 * subclasses ({@code *Test}, {@code *IT}, {@code *E2E}) provam que surefire e failsafe aplicam o mesmo plano.
 */
@ExtendWith(AmbienteHostilContrato.Parametros.class)
abstract class AmbienteHostilContrato {

    static final java.util.Map<String, String> PARAMETROS = new java.util.concurrent.ConcurrentHashMap<>();

    static final class Parametros implements BeforeAllCallback {
        @Override
        public void beforeAll(ExtensionContext contexto) {
            for (String chave : new String[] {
                "junit.jupiter.testmethod.order.default",
                "junit.jupiter.testclass.order.default",
                "junit.jupiter.execution.order.random.seed"}) {
                contexto.getConfigurationParameter(chave).ifPresent(v -> PARAMETROS.put(chave, v));
            }
        }
    }

    @Test
    void deve_rodar_no_fuso_de_kathmandu_quando_o_runner_aplica_o_arg_line_hostil() {
        assertThat(TimeZone.getDefault().getID()).isEqualTo("Asia/Kathmandu");
    }

    @Test
    void deve_rodar_com_locale_turco_quando_o_runner_aplica_o_arg_line_hostil() {
        assertThat(Locale.getDefault().getLanguage()).isEqualTo("tr");
        assertThat(Locale.getDefault().getCountry()).isEqualTo("TR");
    }

    @Test
    void deve_ordenar_metodos_e_classes_aleatoriamente_quando_o_runner_le_o_junit_platform_properties() {
        assertThat(PARAMETROS.get("junit.jupiter.testmethod.order.default"))
                .isEqualTo("org.junit.jupiter.api.MethodOrderer$Random");
        assertThat(PARAMETROS.get("junit.jupiter.testclass.order.default"))
                .isEqualTo("org.junit.jupiter.api.ClassOrderer$Random");
    }

    @Test
    void deve_receber_a_semente_da_ordem_do_build_quando_roda_para_poder_reproduzir_a_falha() {
        assertThat(PARAMETROS.get("junit.jupiter.execution.order.random.seed")).matches("-?\\d+");
    }
}
