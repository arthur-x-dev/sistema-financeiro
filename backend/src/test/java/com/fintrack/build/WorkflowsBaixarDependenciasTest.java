package com.fintrack.build;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.Repo;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

/**
 * M-0040: todo job com Java completa o repositório do Maven quando o cache não veio, antes do alvo do estágio, e a chave
 * do cache inclui o script: a chave antiga (só os POMs) aponta para um cache incompleto, que daria acerto exato para
 * sempre. Estático; o acerto do cache de verdade só se vê no CI.
 */
class WorkflowsBaixarDependenciasTest {

    private record Job(String nome, List<Map<String, Object>> passos) {

        Map<String, Object> setupJava() {
            return passos.stream().filter(p -> String.valueOf(p.get("uses")).startsWith("actions/setup-java@"))
                    .findFirst().orElseThrow();
        }

        int indiceDoRun(String comando) {
            for (int i = 0; i < passos.size(); i++) {
                if (passos.get(i).get("run") != null && String.valueOf(passos.get(i).get("run")).strip().equals(comando)) {
                    return i;
                }
            }
            return -1;
        }
    }

    private static final List<Job> JOBS = new ArrayList<>();

    @BeforeAll
    @SuppressWarnings("unchecked")
    static void ler() throws IOException {
        for (String nome : List.of("ci.yml", "noturno.yml")) {
            Map<String, Object> workflow = new Yaml()
                    .load(Files.readString(Repo.doRepositorio(".github/workflows/" + nome)));
            Map<String, Map<String, Object>> jobs = (Map<String, Map<String, Object>>) workflow.get("jobs");
            jobs.forEach((job, def) -> {
                List<Map<String, Object>> passos = (List<Map<String, Object>>) def.get("steps");
                if (passos.stream().anyMatch(p -> String.valueOf(p.get("uses")).startsWith("actions/setup-java@"))) {
                    JOBS.add(new Job(nome + ":" + job, passos));
                }
            });
        }
        assertThat(JOBS).as("jobs com setup-java").hasSizeGreaterThanOrEqualTo(9);
    }

    @Test
    void deve_baixar_as_dependencias_entre_o_wrapper_e_o_alvo_quando_o_job_tem_maven() {
        // prova: cada job com Java tem `task deps:baixar`, depois do wrapper:aquecer e antes do `run:` do estágio
        // mata: um job sem o passo (o `lint` é quem grava o cache); baixar depois do alvo do estágio
        assertThat(JOBS).allSatisfy(job -> {
            int baixar = job.indiceDoRun("task deps:baixar");
            assertThat(baixar).as("`task deps:baixar` no job %s", job.nome()).isGreaterThanOrEqualTo(0);
            assertThat(job.indiceDoRun("task wrapper:aquecer")).as("aquecer antes, no job %s", job.nome())
                    .isGreaterThanOrEqualTo(0).isLessThan(baixar);
            assertThat(job.passos().subList(baixar + 1, job.passos().size())).as("alvo do estágio depois, no job %s", job.nome())
                    .anyMatch(p -> p.get("run") != null);
        });
    }

    @Test
    void deve_pular_o_download_quando_o_cache_veio_inteiro() {
        // prova: o passo tem `if: steps.<id do setup-java>.outputs.cache-hit != 'true'`
        // mata: sem `if` (compila duas vezes em todo job); `== 'true'` (só baixa quando não precisa); id que não existe
        assertThat(JOBS).allSatisfy(job -> {
            Object id = job.setupJava().get("id");
            assertThat(id).as("id do setup-java no job %s", job.nome()).isNotNull();
            int baixar = job.indiceDoRun("task deps:baixar");
            assertThat(baixar).as("`task deps:baixar` no job %s", job.nome()).isGreaterThanOrEqualTo(0);
            String condicao = String.valueOf(job.passos().get(baixar).get("if")).replace("${{", "").replace("}}", "").strip();
            assertThat(condicao).as("if no job %s", job.nome()).isEqualTo("steps." + id + ".outputs.cache-hit != 'true'");
        });
    }

    @Test
    void deve_trocar_a_chave_do_cache_quando_o_script_de_download_entra() {
        // prova: cache-dependency-path lista backend/pom.xml e .mvn/baixar.sh, igual em todos os jobs
        // mata: manter a chave antiga (acerto exato no cache sem surefire, e o passo nunca roda); chave sem o pom.xml
        //       (dependência nova não renova o cache); um job com chave própria, que não aproveita o cache dos outros
        assertThat(JOBS).allSatisfy(job -> {
            Map<?, ?> with = (Map<?, ?>) job.setupJava().get("with");
            assertThat(with.get("cache")).isEqualTo("maven");
            assertThat(String.valueOf(with.get("cache-dependency-path")).strip().split("\\s+"))
                    .as("cache-dependency-path no job %s", job.nome())
                    .containsExactlyInAnyOrder("backend/pom.xml", ".mvn/baixar.sh");
        });
    }
}
