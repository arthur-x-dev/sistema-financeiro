package com.fintrack.build;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.Repo;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * O {@code backend/Dockerfile} que o pedido e a seção S2 do ADR-0002 descrevem: multi-stage, runtime distroless,
 * usuário não-root, HEALTHCHECK em forma exec (distroless não tem shell). O que a imagem construída contém é
 * verificado por {@code tests/smoke/imagem.sh}; este teste pega o erro antes do build, sem Docker.
 */
class DockerfileEstaticoTest {

    private static List<String> instrucoes;
    private static List<String> doEstagioFinal;

    @BeforeAll
    static void ler() {
        // junta continuações com "\" e descarta comentários
        instrucoes = new ArrayList<>();
        StringBuilder atual = new StringBuilder();
        for (String linha : Repo.ler(Repo.backend().resolve("Dockerfile")).split("\n")) {
            String t = linha.strip();
            if (t.isEmpty() || t.startsWith("#")) {
                continue;
            }
            if (t.endsWith("\\")) {
                atual.append(t, 0, t.length() - 1).append(' ');
            } else {
                instrucoes.add(atual.append(t).toString().strip());
                atual.setLength(0);
            }
        }
        int ultimoFrom = 0;
        for (int i = 0; i < instrucoes.size(); i++) {
            if (instrucoes.get(i).toUpperCase(Locale.ROOT).startsWith("FROM ")) {
                ultimoFrom = i;
            }
        }
        doEstagioFinal = instrucoes.subList(ultimoFrom, instrucoes.size());
    }

    private static List<String> de(List<String> lista, String instrucao) {
        return lista.stream().filter(i -> i.toUpperCase(Locale.ROOT).startsWith(instrucao + " ")).toList();
    }

    @Test
    void deve_ter_pelo_menos_dois_estagios_quando_o_build_e_separado_do_runtime() {
        assertThat(de(instrucoes, "FROM")).hasSizeGreaterThanOrEqualTo(2);
    }

    @Test
    void deve_fixar_tag_em_todas_as_bases_e_nunca_usar_latest_quando_declara_from() {
        assertThat(de(instrucoes, "FROM")).allSatisfy(from -> {
            String base = from.split("\\s+")[1];
            assertThat(base).as(from).contains(":").doesNotContain(":latest");
        });
    }

    @Test
    void deve_rodar_em_runtime_distroless_quando_declara_o_estagio_final() {
        assertThat(doEstagioFinal.get(0).toLowerCase(Locale.ROOT)).contains("distroless");
    }

    @Test
    void deve_rodar_como_nao_root_quando_declara_o_usuario_do_estagio_final() {
        List<String> usuarios = de(doEstagioFinal, "USER");
        assertThat(usuarios).isNotEmpty();
        String ultimo = usuarios.get(usuarios.size() - 1).split("\\s+")[1].toLowerCase(Locale.ROOT);
        assertThat(ultimo).isNotIn("root", "0", "0:0", "root:root");
    }

    @Test
    void deve_declarar_healthcheck_em_forma_exec_quando_o_runtime_nao_tem_shell() {
        List<String> health = de(doEstagioFinal, "HEALTHCHECK");
        assertThat(health).hasSize(1);
        assertThat(health.get(0)).containsPattern("CMD\\s*\\[").doesNotContain("CMD-SHELL");
    }

    @Test
    void deve_copiar_so_o_artefato_para_o_estagio_final_quando_monta_a_imagem() {
        assertThat(de(doEstagioFinal, "COPY")).isNotEmpty().allSatisfy(copy -> {
            assertThat(copy).contains("--from=");
            assertThat(copy).doesNotContain("src/test").doesNotContain(".env");
        });
        assertThat(de(doEstagioFinal, "ADD")).isEmpty();
    }

    @Test
    void deve_nao_embutir_segredo_na_imagem_quando_declara_env_e_arg() {
        List<String> declaracoes = new ArrayList<>(de(instrucoes, "ENV"));
        declaracoes.addAll(de(instrucoes, "ARG"));
        assertThat(declaracoes).noneSatisfy(d -> assertThat(d.toUpperCase(Locale.ROOT))
                .containsPattern("(PASSWORD|SECRET|PRIVATE_KEY|TOKEN)\\w*\\s*="));
    }

    @Test
    void deve_baixar_o_maven_com_nova_tentativa_e_cache_travado_quando_o_run_chama_o_wrapper() {
        // prova (M-0038): o RUN do mvnw monta /root/.m2 como cache com sharing=locked e aquece o wrapper antes
        // mata: sem o cache mount; cache compartilhado sem trava; `./mvnw` sem aquecer; aquecer depois do package
        List<String> comMaven = de(instrucoes, "RUN").stream().filter(r -> r.contains("mvnw")).toList();

        assertThat(comMaven).isNotEmpty().allSatisfy(run -> {
            assertThat(run).containsPattern("--mount=(?=\\S*type=cache)(?=\\S*target=/root/\\.m2[,\\s])(?=\\S*sharing=locked)\\S+");
            assertThat(run).containsSubsequence("sh .mvn/aquecer.sh", "&&", "./mvnw");
        });
        assertThat(de(doEstagioFinal, "COPY")).noneSatisfy(c -> assertThat(c).containsPattern("\\.m2|/root"));
    }
}
