package com.fintrack.build;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.Repo;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.xpath.XPath;
import javax.xml.xpath.XPathConstants;
import javax.xml.xpath.XPathExpressionException;
import javax.xml.xpath.XPathFactory;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/**
 * Os números que o ADR-0001 e o ADR-0002 prometem, lidos do {@code backend/pom.xml} (P1: regra sem teste volta a
 * ser quebrada): Boot 4 sobre Java 21, gates do JaCoCo (seção 5), alvo do PIT (seção 5 e M9), análise estática e
 * nenhuma repetição automática de teste (seção 8).
 */
class PomGatesTest {

    private static final XPath XP = XPathFactory.newInstance().newXPath();
    private static Document pom;

    @BeforeAll
    static void ler() throws Exception {
        var arquivo = Repo.backend().resolve("pom.xml");
        assertThat(arquivo).as("backend/pom.xml").isRegularFile();
        var fabrica = DocumentBuilderFactory.newInstance();
        fabrica.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        pom = fabrica.newDocumentBuilder().parse(arquivo.toFile());
    }

    private static String texto(String xpath) throws XPathExpressionException {
        return ((String) XP.evaluate(xpath, pom, XPathConstants.STRING)).trim();
    }

    private static List<String> textos(String xpath, Node raiz) throws XPathExpressionException {
        NodeList nos = (NodeList) XP.evaluate(xpath, raiz, XPathConstants.NODESET);
        List<String> r = new ArrayList<>();
        for (int i = 0; i < nos.getLength(); i++) {
            r.add(nos.item(i).getTextContent().trim());
        }
        return r;
    }

    private static NodeList nos(String xpath, Node raiz) throws XPathExpressionException {
        return (NodeList) XP.evaluate(xpath, raiz, XPathConstants.NODESET);
    }

    private static String plugin(String artifactId) {
        return "//*[local-name()='plugin'][*[local-name()='artifactId']='" + artifactId + "']";
    }

    private static String normaliza(String padrao) {
        return padrao.replaceAll("[.*/]+$", "").replace('/', '.');
    }

    // ---- stack ----------------------------------------------------------------------------------------------

    @Test
    void deve_usar_spring_boot_4_quando_declara_o_parent() throws Exception {
        // ADR-0001 Q5: Spring Boot 4 (não 3.x)
        assertThat(texto("/*/*[local-name()='parent']/*[local-name()='artifactId']")).isEqualTo("spring-boot-starter-parent");
        assertThat(texto("/*/*[local-name()='parent']/*[local-name()='version']")).matches("4\\.\\d+\\.\\d+");
    }

    @Test
    void deve_usar_o_nome_novo_do_starter_do_resource_server_quando_declara_as_dependencias() throws Exception {
        // prova: M-0029 (TODO.md) · mata: ficar no artefato antigo, ou declarar os dois
        String dependencia = "/*/*[local-name()='dependencies']/*[local-name()='dependency']/*[local-name()='artifactId']";

        assertThat(textos(dependencia, pom)).contains("spring-boot-starter-security-oauth2-resource-server")
                .doesNotContain("spring-boot-starter-oauth2-resource-server");
    }

    @Test
    void deve_compilar_para_java_21_quando_declara_a_versao() throws Exception {
        String versao = texto("//*[local-name()='properties']/*[local-name()='java.version']");
        String release = texto("//*[local-name()='properties']/*[local-name()='maven.compiler.release']");
        assertThat(versao.isEmpty() ? release : versao).isEqualTo("21");
    }

    @Test
    void deve_nao_ter_h2_quando_lista_as_dependencias() throws Exception {
        // ADR-0001: "proibido H2 em teste"
        assertThat(nos("//*[local-name()='dependency'][*[local-name()='groupId']='com.h2database']", pom).getLength()).isZero();
    }

    @Test
    void deve_declarar_checkstyle_spotbugs_e_find_sec_bugs_quando_configura_a_analise_estatica() throws Exception {
        assertThat(nos(plugin("maven-checkstyle-plugin"), pom).getLength()).as("checkstyle").isPositive();
        assertThat(nos(plugin("spotbugs-maven-plugin"), pom).getLength()).as("spotbugs").isPositive();
        assertThat(texto("//*[local-name()='artifactId']='findsecbugs-plugin'")).isEqualTo("true");
    }

    @Test
    void deve_nao_repetir_teste_que_falha_quando_configura_surefire_e_failsafe() throws Exception {
        // ADR-0002 seção 8.2: rerunFailingTestsCount=0 no backend
        assertThat(textos("//*[local-name()='rerunFailingTestsCount']", pom)).allMatch(v -> v.equals("0"));
    }

    // ---- JaCoCo (seção 5) -----------------------------------------------------------------------------------

    @Test
    void deve_exigir_85_de_linhas_e_75_de_ramos_no_geral_quando_configura_o_gate_do_jacoco() throws Exception {
        Node bundle = regra("BUNDLE");
        assertThat(minimo(bundle, "LINE")).isGreaterThanOrEqualTo(0.85);
        assertThat(minimo(bundle, "BRANCH")).isGreaterThanOrEqualTo(0.75);
    }

    @Test
    void deve_exigir_95_de_linhas_e_85_de_ramos_nos_pacotes_criticos_quando_configura_o_gate_do_jacoco() throws Exception {
        Set<String> criticos = Set.of("com.fintrack.auth", "com.fintrack.shared.money",
                "com.fintrack.transactions.domain", "com.fintrack.budgets.domain");
        Set<String> cobertos = new java.util.HashSet<>();
        List<String> includes = new java.util.ArrayList<>();
        for (int i = 0; i < nos(plugin("jacoco-maven-plugin") + "//*[local-name()='rule']", pom).getLength(); i++) {
            Node regra = nos(plugin("jacoco-maven-plugin") + "//*[local-name()='rule']", pom).item(i);
            double linhas = minimo(regra, "LINE");
            double ramos = minimo(regra, "BRANCH");
            if (linhas >= 0.95 && ramos >= 0.85) {
                textos(".//*[local-name()='include']", regra).forEach(p -> {
                    includes.add(p);
                    cobertos.add(normaliza(p));
                });
            }
        }
        assertThat(cobertos).containsAll(criticos);
        // O JaCoCo casa <include> de regra PACKAGE contra o nome do pacote com PONTOS (com.fintrack.auth),
        // não contra o caminho com barras (com/fintrack/auth): com barras o filtro não casa nada e o gate
        // passa vazio (mutante 18 do confronto da M-0001).
        assertThat(includes)
                .as("includes da regra PACKAGE de 95/85 devem usar pontos (com.fintrack.auth*), nunca barras: "
                        + "com barras o JaCoCo não casa nenhum pacote e o gate dos pacotes críticos não vale")
                .noneMatch(p -> p.contains("/"))
                .containsExactlyInAnyOrder("com.fintrack.auth*", "com.fintrack.shared.money*",
                        "com.fintrack.transactions.domain*", "com.fintrack.budgets.domain*");
    }

    @Test
    void deve_excluir_so_o_que_o_adr_permite_quando_lista_exclusoes_do_jacoco() throws Exception {
        // ADR-0002 seção 5: só FintrackApplication, implementações geradas do MapStruct e records de configuração
        List<String> exclusoes = textos(plugin("jacoco-maven-plugin") + "//*[local-name()='exclude']", pom);
        assertThat(exclusoes).allSatisfy(e -> assertThat(e.toLowerCase(java.util.Locale.ROOT))
                .doesNotContain("domain", "money", "auth", "transactions", "budgets", "shared"));
    }

    @Test
    void deve_mesclar_unidade_integracao_e_e2e_quando_gera_o_relatorio_do_gate() throws Exception {
        // jacoco:merge (ADR-0002 seção 5): sem merge o gate só enxerga os testes de unidade
        assertThat(textos(plugin("jacoco-maven-plugin") + "//*[local-name()='goal']", pom)).contains("merge", "check");
    }

    private static Node regra(String elemento) throws XPathExpressionException {
        NodeList regras = nos(plugin("jacoco-maven-plugin") + "//*[local-name()='rule'][*[local-name()='element']='" + elemento + "']", pom);
        assertThat(regras.getLength()).as("regra %s do JaCoCo", elemento).isPositive();
        return regras.item(0);
    }

    private static double minimo(Node regra, String contador) throws XPathExpressionException {
        List<String> m = textos(".//*[local-name()='limit'][*[local-name()='counter']='" + contador
                + "']/*[local-name()='minimum']", regra);
        assertThat(m).as("limite %s", contador).isNotEmpty();
        return m.stream().mapToDouble(Double::parseDouble).max().orElseThrow();
    }

    // ---- PIT (seção 5, M9) ----------------------------------------------------------------------------------

    @Test
    void deve_exigir_70_de_mutantes_mortos_e_mirar_os_pacotes_criticos_quando_configura_o_pit() throws Exception {
        assertThat(texto(plugin("pitest-maven") + "//*[local-name()='mutationThreshold']")).isNotEmpty();
        assertThat(Integer.parseInt(texto(plugin("pitest-maven") + "//*[local-name()='mutationThreshold']")))
                .isGreaterThanOrEqualTo(70);
        Set<String> alvos = textos(plugin("pitest-maven") + "//*[local-name()='targetClasses']/*[local-name()='param']", pom)
                .stream().map(PomGatesTest::normaliza).collect(Collectors.toSet());
        assertThat(alvos).contains("com.fintrack.auth", "com.fintrack.shared.money", "com.fintrack.transactions.domain",
                "com.fintrack.budgets.domain", "com.fintrack.integrations.domain");
        // Fase 0: os pacotes críticos ainda estão vazios e o PIT NÃO gera relatório sem mutação; o mascaramento
        // (shared.logging) é o único código mutável e entra no alvo até a Fase 1 trazer o `auth`.
        assertThat(alvos).contains("com.fintrack.shared.logging");
        assertThat(texto("//*[local-name()='artifactId']='pitest-junit5-plugin'")).isEqualTo("true");
    }

}
