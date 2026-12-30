package com.fintrack.build;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.Repo;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.xpath.XPathConstants;
import javax.xml.xpath.XPathFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.w3c.dom.NodeList;

/**
 * M-0037: o alcance do teste de mutação. O {@code pom.xml} diz o que o {@code task mutation} (noturno) mede; o
 * {@code Taskfile.yml}, o que o {@code task mutation:diff} (gate do PR) enxerga. O segundo é conferido rodando o alvo
 * de verdade num repositório descartável, com {@code MVN=true} no lugar do Maven.
 */
class PitAlcanceTest {

    @ParameterizedTest
    // M-0046 (decisão D3 da Fase 2): os três módulos novos entram inteiros
    @ValueSource(strings = {"shared.paging", "shared.problem", "shared.audit", "users", "accounts", "categories",
            "transactions", "integrations",
            // M-0061 (ADR-0002, emenda de 2026-12-30): o que garante que nenhuma mensagem se perde
            "shared.outbox", "shared.messaging",
            // M-0066: o normalizador mudou para shared.text
            "shared.text"})
    void deve_mirar_o_pacote_quando_o_pit_roda_inteiro(String pacote) throws Exception {
        // prova: o noturno mede o pacote · mata: alvo ausente do `targetClasses`
        assertThat(doPit("targetClasses")).contains("com.fintrack." + pacote + ".*");
    }

    @ParameterizedTest
    @CsvSource({
        "users.infrastructure.UserStoreJdbc, true",
        "users.infrastructure.UsersConfig, true",
        "users.infrastructure.UserDirectoryJdbc, true",
        "shared.audit.TrilhaDeAuditoriaJdbc, true",
        "shared.audit.TrilhaDeAuditoriaConfig, true",
        "users.infrastructure.Argon2PasswordHasher, false",
        "users.application.ConsentService, false",
        "users.application.admin.ListUsersService, false",
        "users.api.admin.AdminUsersController, false",
        "shared.audit.MascaraDeDetalhes, false",
        // M-0046 (D3): nos módulos novos, só JDBC e fiação ficam de fora
        "accounts.infrastructure.AccountStoreJdbc, true",
        "accounts.infrastructure.AccountsConfig, true",
        "categories.infrastructure.CategoryStoreJdbc, true",
        "categories.infrastructure.CategoriesConfig, true",
        "transactions.infrastructure.TransactionStoreJdbc, true",
        "transactions.infrastructure.TransactionsConfig, true",
        "accounts.application.CreateAccountService, false",
        "categories.api.CategoryController, false",
        "transactions.application.CreateTransactionService, false",
        "transactions.infrastructure.LocalAttachmentStorage, false",
        "transactions.domain.Transaction, false",
        // M-0061: nos dois pacotes novos de shared, o mesmo critério
        "shared.outbox.OutboxJdbc, true",
        "shared.outbox.OutboxConfig, true",
        "shared.messaging.MessagingConfig, true",
        "shared.outbox.OutboxRelay, false",
        "shared.outbox.OutboxEvent, false",
        "shared.messaging.RetryDelays, false",
        "shared.text.TextNormalizer, false",
        // M-0059 (D3 da Fase 3): integrations inteiro, com a mesma exclusão
        "integrations.infrastructure.sync.SyncStoreJdbc, true",
        "integrations.infrastructure.crypto.CredentialCipherConfig, true",
        "integrations.infrastructure.crypto.AesGcmCredentialCipher, false",
        "integrations.infrastructure.aggregator.http.ClienteHttp, false",
        "integrations.domain.ConnectionStatus, false",
        // o que o gate já media não sai dele
        "auth.infrastructure.RefreshTokenStoreJdbc, false",
        "auth.infrastructure.AuthConfig, false"})
    void deve_excluir_so_o_adaptador_que_a_unidade_nao_alcanca(String classe, boolean excluida) throws Exception {
        // prova: nos pacotes novos, JDBC e fiação (só os IT os provam) ficam fora da conta · mata: sem exclusão (a
        // mudança só num adaptador dá 0% e reprova o PR); exclusão larga demais, que afrouxa o gate do `auth`
        assertThat(excluida(doPit("excludedClasses"), "com.fintrack." + classe)).isEqualTo(excluida);
    }

    @Test
    void deve_excluir_so_jdbc_e_fiacao_quando_se_olha_o_codigo_inteiro() throws Exception {
        // prova: nenhuma outra classe de hoje cai fora da conta, não só as da amostra · mata: exclusão a mais que a
        // amostra não vê (ex.: `com.fintrack.users.*Exp*`, que levaria o expurgo e a exportação)
        List<String> globs = doPit("excludedClasses");
        Path fontes = Repo.backend().resolve("src/main/java");
        try (var arquivos = Files.walk(fontes)) {
            assertThat(arquivos.filter(f -> f.toString().endsWith(".java"))
                    .map(f -> fontes.relativize(f).toString().replace(".java", "").replace(File.separatorChar, '.'))
                    .filter(nome -> excluida(globs, nome)))
                    .isNotEmpty()
                    .allSatisfy(nome -> assertThat(nome).matches("com\\.fintrack\\.(users\\..*Jdbc"
                            + "|users\\.infrastructure\\.UsersConfig"
                            + "|(accounts|categories|transactions|integrations)\\..*(Jdbc|Config)"
                            + "|shared\\.audit\\.(.*Jdbc|TrilhaDeAuditoriaConfig)"
                            + "|shared\\.(outbox|messaging)\\..*(Jdbc|Config))"));
        }
    }

    private static boolean excluida(List<String> globs, String nome) {
        return globs.stream().anyMatch(glob -> nome.matches(glob.replace(".", "\\.").replace("*", ".*")));
    }

    private static List<String> doPit(String lista) throws Exception {
        var pom = DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(Repo.backend().resolve("pom.xml").toFile());
        NodeList itens = (NodeList) XPathFactory.newInstance().newXPath().evaluate(
                "/*/*[local-name()='build']//*[local-name()='plugin'][*[local-name()='artifactId']='pitest-maven']"
                        + "/*[local-name()='configuration']/*[local-name()='" + lista + "']/*[local-name()='param']",
                pom, XPathConstants.NODESET);
        List<String> nomes = new ArrayList<>();
        for (int i = 0; i < itens.getLength(); i++) {
            nomes.add(itens.item(i).getTextContent().trim());
        }
        return nomes;
    }

    @ParameterizedTest
    @ValueSource(strings = {"shared.paging.Pagina", "shared.problem.FabricaDeProblemas",
            "shared.audit.MascaraDeDetalhes", "users.application.ConsentService", "users.api.MeController", "users.infrastructure.Argon2PasswordHasher",
            "users.application.admin.ListUsersService", "users.api.admin.AdminUsersController",
            // M-0046 (D3): o gate do PR enxerga os módulos novos, fora de `domain` também
            "accounts.application.CreateAccountService", "accounts.domain.Account", "categories.api.CategoryController",
            "transactions.application.CreateTransactionService", "transactions.infrastructure.LocalAttachmentStorage",
            "shared.money.Money",
            // M-0061
            "shared.outbox.OutboxRelay", "shared.messaging.RetryDelays",
            // M-0066
            "shared.text.TextNormalizer",
            // M-0059: o gate enxerga integrations fora de `domain`
            "integrations.domain.ConnectionStatus", "integrations.infrastructure.crypto.AesGcmCredentialCipher",
            // os que o gate já via continuam vistos
            "auth.application.LoginService", "shared.logging.Mascaramento"})
    void deve_medir_a_classe_no_gate_do_pr_quando_ela_muda(String classe, @TempDir Path tmp) throws Exception {
        // prova: o PR que muda a classe passa pelo PIT · mata: pacote ausente do filtro do `mutation:diff`
        String saida = gateComAClasseNova(tmp, classe);

        assertThat(saida.lines().map(String::strip)).as(saida).contains("mutation:diff: com.fintrack." + classe);
    }

    private static String gateComAClasseNova(Path tmp, String classe) throws IOException, InterruptedException {
        Files.copy(Repo.raiz().resolve("Taskfile.yml"), tmp.resolve("Taskfile.yml"));
        rodar(tmp, "git", "init", "-q");
        rodar(tmp, "git", "add", "Taskfile.yml");
        rodar(tmp, "git", "-c", "user.name=test", "-c", "user.email=test@exemplo.com", "-c", "commit.gpgsign=false",
                "-c", "core.hooksPath=/dev/null", "commit", "-qm", "test");
        Path fonte = tmp.resolve("backend/src/main/java/com/fintrack/" + classe.replace('.', '/') + ".java");
        Files.createDirectories(fonte.getParent());
        Files.writeString(fonte, "// test\n");
        return rodar(tmp, "task", "mutation:diff", "MVN=true");
    }

    private static String rodar(Path pasta, String... comando) throws IOException, InterruptedException {
        ProcessBuilder pb = new ProcessBuilder(comando).directory(pasta.toFile()).redirectErrorStream(true);
        pb.environment().put("NO_COLOR", "1");
        Process p = pb.start();
        String saida = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertThat(p.waitFor(60, TimeUnit.SECONDS)).as(String.join(" ", comando)).isTrue();
        assertThat(p.exitValue()).as(saida).isZero();
        return saida;
    }
}
