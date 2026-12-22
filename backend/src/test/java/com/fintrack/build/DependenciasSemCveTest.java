package com.fintrack.build;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.Repo;
import java.util.Arrays;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.xpath.XPathFactory;
import org.apache.catalina.util.ServerInfo;
import org.bouncycastle.jce.provider.BouncyCastleProvider;
import org.junit.jupiter.api.Test;

/**
 * Piso das bibliotecas com CVE HIGH/CRITICAL já corrigida (M-0027; ADR-0002 S4). A versão lida é a que o Maven
 * resolveu (classpath), venha ela do BOM do Boot, de uma propriedade ou de um {@code dependencyManagement}. O piso
 * não substitui o {@code task scan} (que acha a CVE nova): ele impede, no {@code task test} e sem Docker, que a
 * versão volte para trás. Afirma piso, nunca igualdade: subir de versão não quebra o teste.
 */
class DependenciasSemCveTest {

    @Test
    void deve_resolver_tomcat_11_0_29_ou_mais_novo_quando_monta_o_classpath() {
        // CVE-2026-118028 (CRITICAL), corrigida na 11.0.29
        // prova: versão resolvida do tomcat-embed-core · mata: parent de volta à 4.2.0, ou <tomcat.version>11.0.27</tomcat.version>
        assertThat(peloMenos(ServerInfo.getServerNumber(), "11.0.29"))
                .as("tomcat-embed-core resolvido: %s, piso 11.0.29", ServerInfo.getServerNumber())
                .isTrue();
    }

    @Test
    void deve_resolver_bouncycastle_1_85_ou_mais_novo_quando_monta_o_classpath() {
        // CVE-2026-8763 (CRITICAL) e CVE-2026-13506 (HIGH), corrigidas na 1.85
        // prova: versão resolvida do bcprov-jdk18on · mata: <bouncycastle.version>1.84</bouncycastle.version>
        String versao = new BouncyCastleProvider().getVersionStr();

        assertThat(peloMenos(versao, "1.85")).as("bcprov-jdk18on resolvido: %s, piso 1.85", versao).isTrue();
    }

    @Test
    void deve_tirar_a_versao_do_bouncycastle_de_uma_propriedade_quando_declara_a_dependencia() throws Exception {
        // convenção <x.version> do pom (dívida da M-0006)
        // prova: a versão do bcprov vem de <bouncycastle.version> · mata: <version>1.87</version> inline, propriedade ausente
        var fabrica = DocumentBuilderFactory.newInstance();
        fabrica.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        var pom = fabrica.newDocumentBuilder().parse(Repo.backend().resolve("pom.xml").toFile());
        var xpath = XPathFactory.newInstance().newXPath();

        String declarada = xpath.evaluate(
                "//*[local-name()='dependency'][*[local-name()='artifactId']='bcprov-jdk18on']/*[local-name()='version']",
                pom).trim();
        String propriedade = xpath.evaluate(
                "/*/*[local-name()='properties']/*[local-name()='bouncycastle.version']", pom).trim();

        assertThat(declarada).isEqualTo("${bouncycastle.version}");
        assertThat(propriedade).as("<bouncycastle.version> em <properties>").isNotEmpty();
    }

    /** Compara versões segmento a segmento, como número (1.100 é maior que 1.85). */
    private static boolean peloMenos(String versao, String piso) {
        return Arrays.compare(segmentos(versao), segmentos(piso)) >= 0;
    }

    private static int[] segmentos(String versao) {
        return Arrays.stream(versao.split("\\.")).mapToInt(Integer::parseInt).toArray();
    }
}
