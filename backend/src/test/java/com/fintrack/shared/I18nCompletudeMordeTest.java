package com.fintrack.shared;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import org.junit.jupiter.api.Test;

/** O verificador de {@link I18nCompletude} morde: cada defeito plantado num bundle sintético é acusado. */
class I18nCompletudeMordeTest {

    private static Properties completo() {
        Properties p = new Properties();
        for (String codigo : I18nCompletude.CODIGOS) {
            p.setProperty("problem." + codigo + ".title", "Título " + codigo);
            p.setProperty("problem." + codigo + ".detail", "Detalhe " + codigo);
        }
        p.setProperty("exemplo.saudacao", "Olá, {0}");
        return p;
    }

    private static Map<String, Properties> bundles(Properties raiz, Properties ptBr) {
        Map<String, Properties> m = new LinkedHashMap<>();
        m.put("messages.properties", raiz);
        m.put("messages_pt_BR.properties", ptBr);
        return m;
    }

    @Test
    void deve_aceitar_quando_os_dois_bundles_estao_completos_e_iguais() {
        assertThat(I18nCompletude.divergencias(bundles(completo(), completo()))).isEmpty();
    }

    @Test
    void deve_acusar_chave_orfa_quando_ela_so_existe_no_bundle_raiz() {
        Properties raiz = completo();
        raiz.setProperty("exemplo.so-na-raiz", "x");

        assertThat(I18nCompletude.divergencias(bundles(raiz, completo())))
                .contains("chave órfã: 'exemplo.so-na-raiz' falta em messages_pt_BR.properties");
    }

    @Test
    void deve_acusar_chave_orfa_quando_ela_so_existe_no_pt_br() {
        Properties ptBr = completo();
        ptBr.setProperty("exemplo.so-no-pt", "x");

        assertThat(I18nCompletude.divergencias(bundles(completo(), ptBr)))
                .contains("chave órfã: 'exemplo.so-no-pt' falta em messages.properties");
    }

    @Test
    void deve_acusar_chave_orfa_quando_existe_um_messages_en_incompleto() {
        Map<String, Properties> m = bundles(completo(), completo());
        Properties en = completo();
        en.remove("exemplo.saudacao");
        m.put("messages_en.properties", en);

        assertThat(I18nCompletude.divergencias(m))
                .contains("chave órfã: 'exemplo.saudacao' falta em messages_en.properties");
    }

    @Test
    void deve_acusar_falta_do_bundle_pt_br_quando_so_existe_o_raiz() {
        Map<String, Properties> m = new LinkedHashMap<>();
        m.put("messages.properties", completo());

        assertThat(I18nCompletude.divergencias(m)).contains("falta messages_pt_BR.properties");
    }

    @Test
    void deve_acusar_codigo_de_erro_sem_titulo_quando_a_chave_some_nos_dois() {
        Properties raiz = completo();
        Properties ptBr = completo();
        raiz.remove("problem.rate-limited.title");
        ptBr.remove("problem.rate-limited.title");

        assertThat(I18nCompletude.divergencias(bundles(raiz, ptBr)))
                .contains("falta a chave 'problem.rate-limited.title' em messages.properties",
                        "falta a chave 'problem.rate-limited.title' em messages_pt_BR.properties");
    }

    @Test
    void deve_acusar_valor_vazio_ou_igual_a_chave_quando_o_texto_nao_foi_escrito() {
        Properties ptBr = completo();
        Properties raiz = completo();
        ptBr.setProperty("exemplo.saudacao", "  ");
        raiz.setProperty("problem.conflict.title", "problem.conflict.title");
        ptBr.setProperty("problem.conflict.title", "problem.conflict.title");

        List<String> problemas = I18nCompletude.divergencias(bundles(raiz, ptBr));

        assertThat(problemas).contains("valor vazio: 'exemplo.saudacao' em messages_pt_BR.properties",
                "valor igual à chave: 'problem.conflict.title' em messages.properties");
    }

    @Test
    void deve_acusar_acentuacao_corrompida_quando_o_arquivo_foi_lido_com_a_codificacao_errada() {
        Properties ptBr = completo();
        ptBr.setProperty("exemplo.saudacao", "OlÃ¡, {0}");

        assertThat(I18nCompletude.divergencias(bundles(completo(), ptBr))).anyMatch(s -> s.startsWith("acentuação corrompida"));
    }

    @Test
    void deve_acusar_placeholder_diferente_quando_um_idioma_perde_o_argumento() {
        Properties ptBr = completo();
        ptBr.setProperty("exemplo.saudacao", "Olá");

        assertThat(I18nCompletude.divergencias(bundles(completo(), ptBr)))
                .anyMatch(s -> s.startsWith("placeholders diferentes para 'exemplo.saudacao'"));
    }

    @Test
    void deve_acusar_codigo_desconhecido_quando_a_chave_de_problema_tem_erro_de_digitacao() {
        Properties raiz = completo();
        Properties ptBr = completo();
        raiz.setProperty("problem.not-fund.title", "x");
        ptBr.setProperty("problem.not-fund.title", "x");

        assertThat(I18nCompletude.divergencias(bundles(raiz, ptBr)))
                .contains("chave de problema com código desconhecido: 'problem.not-fund.title'");
    }
}
