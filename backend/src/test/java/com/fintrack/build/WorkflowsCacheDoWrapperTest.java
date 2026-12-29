package com.fintrack.build;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.Repo;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

/**
 * M-0023: o Maven Wrapper baixa o Maven em todo job, e o {@code cache: maven} do {@code setup-java} guarda só
 * {@code ~/.m2/repository}. Cada job que prepara o Java (e portanto roda {@code ./mvnw}) restaura também
 * {@code ~/.m2/wrapper}, com chave pelo hash do {@code maven-wrapper.properties}: trocar a versão do Maven invalida,
 * e fora disso o download não se repete. Estático, como o {@code WorkflowsCiTest}; o cache hit de verdade só se vê no CI.
 */
class WorkflowsCacheDoWrapperTest {

    private static final String PROPRIEDADES = ".mvn/wrapper/maven-wrapper.properties";

    /** arquivo do workflow -> job -> passos, na ordem em que aparecem. */
    private static final Map<String, Map<String, List<Map<String, Object>>>> JOBS = new LinkedHashMap<>();

    @BeforeAll
    @SuppressWarnings("unchecked")
    static void ler() throws IOException {
        for (String nome : List.of("ci.yml", "noturno.yml")) {
            Path arquivo = Repo.doRepositorio(".github/workflows/" + nome);
            assertThat(arquivo).as(arquivo.toString()).isRegularFile();
            Map<String, Object> workflow = new Yaml().load(Files.readString(arquivo));
            Map<String, Map<String, Object>> jobs = (Map<String, Map<String, Object>>) workflow.get("jobs");
            Map<String, List<Map<String, Object>>> passosPorJob = new LinkedHashMap<>();
            jobs.forEach((job, def) -> passosPorJob.put(job, (List<Map<String, Object>>) def.get("steps")));
            JOBS.put(nome, passosPorJob);
        }
    }

    private static boolean usa(Map<String, Object> passo, String acao) {
        return passo.get("uses") != null && String.valueOf(passo.get("uses")).startsWith(acao);
    }

    private static boolean ehCacheDoWrapper(Map<String, Object> passo) {
        return (usa(passo, "actions/cache@") || usa(passo, "actions/cache/restore@")) && passo.get("with") instanceof Map<?, ?> w
                && String.valueOf(w.get("path")).contains("~/.m2/wrapper");
    }

    private static String com(Map<String, Object> passo, String chave) {
        return String.valueOf(((Map<?, ?>) passo.get("with")).get(chave));
    }

    private static int indice(List<Map<String, Object>> passos, java.util.function.Predicate<Map<String, Object>> filtro) {
        for (int i = 0; i < passos.size(); i++) {
            if (filtro.test(passos.get(i))) {
                return i;
            }
        }
        return -1;
    }

    /** Todo job que roda `setup-java` (os que rodam ./mvnw via task), como (arquivo, job, passos). */
    private static List<Object[]> jobsComMaven() {
        List<Object[]> r = new ArrayList<>();
        JOBS.forEach((arq, jobs) -> jobs.forEach((job, passos) -> {
            if (indice(passos, p -> usa(p, "actions/setup-java@")) >= 0) {
                r.add(new Object[] {arq, job, passos});
            }
        }));
        return r;
    }

    @Test
    void deve_haver_os_nove_jobs_com_maven_quando_os_workflows_sao_lidos() {
        // prova: a varredura dos outros casos não passa no vazio (7 jobs no ci.yml + 2 no noturno.yml)
        // mata: um filtro que não acha nenhum setup-java e deixa todos os casos verdes sem olhar nada
        assertThat(jobsComMaven()).extracting(j -> j[0] + ":" + j[1]).containsExactlyInAnyOrder(
                "ci.yml:lint", "ci.yml:test", "ci.yml:test-it", "ci.yml:test-e2e", "ci.yml:api-check", "ci.yml:cover",
                "ci.yml:mutation-diff", "noturno.yml:mutation", "noturno.yml:propriedades");
    }

    @Test
    @SuppressWarnings("unchecked")
    void deve_restaurar_o_wrapper_do_cache_quando_o_job_prepara_o_java() {
        // prova: cada job com setup-java tem um passo actions/cache (ou cache/restore) com path ~/.m2/wrapper
        // mata: deixar um job (por exemplo o noturno `propriedades`) sem o passo; cachear só ~/.m2/repository
        for (Object[] j : jobsComMaven()) {
            List<Map<String, Object>> passos = (List<Map<String, Object>>) j[2];
            assertThat(indice(passos, WorkflowsCacheDoWrapperTest::ehCacheDoWrapper))
                    .as("o job %s de %s precisa restaurar ~/.m2/wrapper com actions/cache", j[1], j[0]).isGreaterThanOrEqualTo(0);
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void deve_chavear_o_cache_pelo_hash_do_properties_quando_o_wrapper_e_cacheado() {
        // prova: a chave contém hashFiles('.mvn/wrapper/maven-wrapper.properties'), então mudar a versão do Maven invalida
        // mata: chave fixa (cache eterno com Maven velho) ou hash de outro arquivo (pom.xml)
        for (Object[] j : jobsComMaven()) {
            List<Map<String, Object>> passos = (List<Map<String, Object>>) j[2];
            int i = indice(passos, WorkflowsCacheDoWrapperTest::ehCacheDoWrapper);
            assertThat(i).as("o job %s de %s precisa do cache do wrapper", j[1], j[0]).isGreaterThanOrEqualTo(0);
            assertThat(com(passos.get(i), "key")).as("chave do cache do wrapper no job %s de %s", j[1], j[0])
                    .contains("hashFiles(").contains(PROPRIEDADES);
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void deve_cachear_so_o_wrapper_quando_o_path_e_declarado() {
        // prova: o path é ~/.m2/wrapper e não ~/.m2 inteiro, que disputaria com o cache: maven do setup-java
        // mata: path `~/.m2` ou `~/.m2/**`
        for (Object[] j : jobsComMaven()) {
            List<Map<String, Object>> passos = (List<Map<String, Object>>) j[2];
            int i = indice(passos, WorkflowsCacheDoWrapperTest::ehCacheDoWrapper);
            assertThat(i).as("o job %s de %s precisa do cache do wrapper", j[1], j[0]).isGreaterThanOrEqualTo(0);
            assertThat(com(passos.get(i), "path").strip()).as("path no job %s de %s", j[1], j[0]).isEqualTo("~/.m2/wrapper");
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void deve_restaurar_depois_do_checkout_e_antes_do_primeiro_run_quando_o_job_tem_maven() {
        // prova: hashFiles precisa do arquivo (checkout antes) e o cache tem de existir antes do `task` que chama ./mvnw
        // mata: pôr o passo depois do `run: task ...` (restaura tarde demais) ou antes do checkout (hash vazio)
        for (Object[] j : jobsComMaven()) {
            List<Map<String, Object>> passos = (List<Map<String, Object>>) j[2];
            int cache = indice(passos, WorkflowsCacheDoWrapperTest::ehCacheDoWrapper);
            assertThat(cache).as("o job %s de %s precisa do cache do wrapper", j[1], j[0]).isGreaterThanOrEqualTo(0);
            int checkout = indice(passos, p -> usa(p, "actions/checkout@"));
            int primeiroRun = indice(passos, p -> p.get("run") != null);
            assertThat(checkout).as("checkout no job %s de %s", j[1], j[0]).isGreaterThanOrEqualTo(0).isLessThan(cache);
            assertThat(cache).as("o cache do wrapper vem antes do primeiro run no job %s de %s", j[1], j[0])
                    .isLessThan(primeiroRun);
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void deve_manter_o_cache_do_repositorio_maven_quando_o_wrapper_ganha_cache() {
        // prova: o cache: maven do setup-java continua (as duas camadas coexistem; o ganho é aditivo)
        // mata: trocar o cache: maven pelo cache do wrapper em vez de somar
        for (Object[] j : jobsComMaven()) {
            List<Map<String, Object>> passos = (List<Map<String, Object>>) j[2];
            Map<String, Object> setup = passos.get(indice(passos, p -> usa(p, "actions/setup-java@")));
            assertThat(com(setup, "cache")).as("cache do setup-java no job %s de %s", j[1], j[0]).isEqualTo("maven");
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void deve_aquecer_o_wrapper_antes_do_alvo_do_estagio_quando_o_job_tem_maven() {
        // prova (M-0038): o primeiro `run:` de cada job com Java é `task wrapper:aquecer`, já com o cache restaurado
        // mata: um job sem o passo (por exemplo o noturno `propriedades`); aquecer depois do alvo do estágio
        for (Object[] j : jobsComMaven()) {
            List<Map<String, Object>> passos = (List<Map<String, Object>>) j[2];
            int primeiroRun = indice(passos, p -> p.get("run") != null);
            assertThat(String.valueOf(passos.get(primeiroRun).get("run")).strip())
                    .as("primeiro run do job %s de %s", j[1], j[0]).isEqualTo("task wrapper:aquecer");
            assertThat(indice(passos, p -> usa(p, "go-task/setup-task@"))).as("setup-task no job %s", j[1])
                    .isGreaterThanOrEqualTo(0).isLessThan(primeiroRun);
        }
    }
}
