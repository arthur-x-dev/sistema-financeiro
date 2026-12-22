package com.fintrack.build;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.Repo;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

/**
 * O pipeline que o ADR-0002 seção 9 descreve para a Fase 0 (estágios E0 a E3 no PR e o esqueleto do noturno): quais
 * {@code task} rodam, em que ordem de dependência, e que o CI só fala com o Taskfile (regra 1 do CLAUDE.md).
 */
class WorkflowsCiTest {

    private static final List<Map<String, Object>> WORKFLOWS = new ArrayList<>();

    @BeforeAll
    @SuppressWarnings("unchecked")
    static void ler() throws IOException {
        Path pasta = Repo.doRepositorio(".github/workflows");
        assertThat(pasta).as(".github/workflows").isDirectory();
        try (Stream<Path> arquivos = Files.list(pasta)) {
            for (Path a : arquivos.filter(p -> p.toString().endsWith(".yml") || p.toString().endsWith(".yaml")).toList()) {
                WORKFLOWS.add((Map<String, Object>) new Yaml().load(Files.readString(a)));
            }
        }
        assertThat(WORKFLOWS).isNotEmpty();
    }

    /** O YAML 1.1 do SnakeYAML lê a chave {@code on} como o booleano true. */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> gatilhos(Map<String, Object> workflow) {
        Object on = workflow.containsKey("on") ? workflow.get("on") : workflow.get(Boolean.TRUE);
        if (on instanceof Map<?, ?> m) {
            return (Map<String, Object>) m;
        }
        Map<String, Object> mapa = new LinkedHashMap<>();
        if (on instanceof List<?> l) {
            l.forEach(g -> mapa.put(String.valueOf(g), null));
        } else if (on != null) {
            mapa.put(String.valueOf(on), null);
        }
        return mapa;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Map<String, Object>> jobs(Map<String, Object> workflow) {
        return (Map<String, Map<String, Object>>) workflow.get("jobs");
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> passos(Map<String, Object> job) {
        return (List<Map<String, Object>>) job.get("steps");
    }

    private static List<String> comandos(Map<String, Object> job) {
        List<String> comandos = new ArrayList<>();
        for (Map<String, Object> passo : passos(job)) {
            if (passo.get("run") != null) {
                for (String linha : String.valueOf(passo.get("run")).split("\n")) {
                    if (!linha.isBlank() && !linha.strip().startsWith("#")) {
                        comandos.add(linha.strip());
                    }
                }
            }
        }
        return comandos;
    }

    private static List<String> tarefas(Map<String, Object> job) {
        return comandos(job).stream().filter(c -> c.startsWith("task ")).map(c -> c.substring(5).split("\\s+")[0]).toList();
    }

    private static Map<String, Object> doPr() {
        return WORKFLOWS.stream().filter(w -> gatilhos(w).containsKey("pull_request")).findFirst()
                .orElseThrow(() -> new AssertionError("nenhum workflow com gatilho pull_request"));
    }

    @SuppressWarnings("unchecked")
    private static Set<String> precedentes(Map<String, Map<String, Object>> jobs, String job) {
        Set<String> todos = new HashSet<>();
        List<String> fila = new ArrayList<>(List.of(job));
        while (!fila.isEmpty()) {
            String atual = fila.remove(0);
            Object needs = jobs.get(atual).get("needs");
            List<String> diretos = needs == null ? List.of()
                    : needs instanceof List<?> l ? (List<String>) l : List.of(String.valueOf(needs));
            for (String n : diretos) {
                if (todos.add(n)) {
                    fila.add(n);
                }
            }
        }
        return todos;
    }

    @Test
    void deve_rodar_no_pull_request_e_no_push_para_a_main_quando_o_workflow_do_pr_e_lido() {
        Map<String, Object> gatilhos = gatilhos(doPr());
        assertThat(gatilhos).containsKeys("pull_request", "push");
    }

    @Test
    void deve_rodar_os_estagios_e0_a_e3_quando_o_workflow_do_pr_e_lido() {
        List<String> todas = new ArrayList<>();
        jobs(doPr()).values().forEach(j -> todas.addAll(tarefas(j)));
        assertThat(todas).contains(
                "lint", "secrets", "db:check",                                   // E0
                "test",                                                           // E1
                "test:it", "test:e2e", "api:check", "cover", "mutation:diff",     // E2
                "image", "image:test", "scan", "smoke");                          // E3
    }

    @Test
    void deve_provar_que_o_gitleaks_morde_no_mesmo_job_quando_o_job_secrets_e_lido() {
        // M-0026: sem isto o tests/secrets/gitleaks.sh não roda em lugar nenhum
        List<List<String>> comSecrets = jobs(doPr()).values().stream().map(WorkflowsCiTest::tarefas)
                .filter(t -> t.contains("secrets")).toList();
        assertThat(comSecrets).as("jobs do PR que rodam `task secrets`").isNotEmpty()
                .allSatisfy(t -> assertThat(t).contains("secrets:test"));
    }

    @Test
    void deve_respeitar_a_ordem_dos_estagios_quando_declara_as_dependencias_entre_jobs() {
        // E1 depende de E0; E2 e E3 dependem de E1 (ADR-0002 seção 9)
        Map<String, List<String>> exigidas = new LinkedHashMap<>();
        exigidas.put("test", List.of("lint", "secrets", "db:check"));
        for (String t : List.of("test:it", "test:e2e", "api:check", "cover", "mutation:diff", "image", "image:test", "scan", "smoke")) {
            exigidas.put(t, List.of("test"));
        }
        Map<String, Map<String, Object>> jobs = jobs(doPr());
        exigidas.forEach((tarefa, antes) -> jobs.forEach((nome, job) -> {
            if (tarefas(job).contains(tarefa)) {
                Set<String> disponiveis = new HashSet<>(tarefas(job).subList(0, tarefas(job).indexOf(tarefa)));
                precedentes(jobs, nome).forEach(p -> disponiveis.addAll(tarefas(jobs.get(p))));
                assertThat(disponiveis).as("o job %s roda `task %s` e precisa vir depois de %s", nome, tarefa, antes)
                        .containsAll(antes);
            }
        }));
    }

    @Test
    void deve_chamar_so_o_taskfile_quando_um_passo_executa_comando() {
        // regra 1 do CLAUDE.md: o Taskfile é a única porta de comando
        for (Map<String, Object> workflow : WORKFLOWS) {
            jobs(workflow).forEach((nome, job) -> assertThat(comandos(job))
                    .as("comandos do job %s", nome).allSatisfy(c -> assertThat(c).startsWith("task ")));
        }
    }

    @Test
    void deve_instalar_java_21_e_o_task_quando_o_job_prepara_o_ambiente() {
        List<String> usos = new ArrayList<>();
        List<String> versoes = new ArrayList<>();
        for (Map<String, Object> workflow : WORKFLOWS) {
            jobs(workflow).values().forEach(j -> passos(j).forEach(p -> {
                if (p.get("uses") != null) {
                    usos.add(String.valueOf(p.get("uses")));
                    if (String.valueOf(p.get("uses")).contains("setup-java")) {
                        versoes.add(String.valueOf(((Map<?, ?>) p.get("with")).get("java-version")));
                    }
                }
            }));
        }
        assertThat(usos).anyMatch(u -> u.contains("setup-task"));
        assertThat(versoes).isNotEmpty().allMatch(v -> v.equals("21"));
    }

    @Test
    void deve_agendar_o_noturno_as_03_horas_de_brasilia_quando_o_esqueleto_existe() {
        // 03:00 BRT = 06:00 UTC (resposta P2 do ADR-0002)
        Map<String, Object> noturno = WORKFLOWS.stream().filter(w -> gatilhos(w).containsKey("schedule")).findFirst()
                .orElseThrow(() -> new AssertionError("nenhum workflow com gatilho schedule"));
        assertThat(String.valueOf(gatilhos(noturno).get("schedule"))).contains("0 6 * * *");
        assertThat(gatilhos(noturno)).containsKey("workflow_dispatch");
        List<String> todas = new ArrayList<>();
        jobs(noturno).values().forEach(j -> todas.addAll(tarefas(j)));
        assertThat(todas).contains("mutation", "test:noturno", "scan");
    }
}
