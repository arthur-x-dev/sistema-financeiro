package com.fintrack.build;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.Repo;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.yaml.snakeyaml.Yaml;

/**
 * M-0036: nenhuma porta do compose é publicada fora do loopback da máquina. Lê a configuração que o próprio
 * {@code docker compose config} resolve (sintaxe curta e longa, intervalos, perfis, arquivos somados), sem subir
 * contêiner nem falar com o daemon, sem {@code .env} e sem herdar variável do ambiente. Precisa só da CLI.
 */
class PortasDoComposeTest {

    private static final String BASE = "docker-compose.yml";
    private static final Pattern LOOPBACK = Pattern.compile("127(\\.\\d{1,3}){3}|::1");

    @Test
    void deve_publicar_so_em_loopback_quando_os_arquivos_de_compose_do_repositorio_sao_resolvidos() throws Exception {
        // dado: os arquivos de compose versionados ou por versionar (o override pessoal é ignorado pelo git)
        List<String> arquivos = executar(Map.of(), Repo.raiz(), "git", "ls-files", "--cached", "--others",
                "--exclude-standard", "--", "*compose*.yml", "*compose*.yaml").lines().toList();
        assertThat(arquivos).contains(BASE);

        // quando: cada um é resolvido sozinho (o base) ou somado ao base (os demais)
        List<String> expostas = new ArrayList<>();
        for (String arquivo : arquivos) {
            List<Path> somados = new ArrayList<>(List.of(Repo.doRepositorio(BASE)));
            if (!arquivo.equals(BASE)) {
                somados.add(Repo.doRepositorio(arquivo));
            }
            foraDoLoopback(resolver(Map.of(), somados)).forEach(p -> expostas.add(arquivo + ": " + p));
        }

        // então
        assertThat(expostas).as("publicações alcançáveis de fora da máquina").isEmpty();
    }

    @Test
    void deve_publicar_as_cinco_portas_em_127_0_0_1_quando_nenhuma_variavel_de_porta_e_definida() throws Exception {
        assertThat(publicacoes(resolver(Map.of(), List.of(Repo.doRepositorio(BASE))))).containsExactlyInAnyOrder(
                "app 8080 em 127.0.0.1:8080", "app 8081 em 127.0.0.1:8081", "prometheus 9090 em 127.0.0.1:9090",
                "grafana 3000 em 127.0.0.1:3000", "mailpit 8025 em 127.0.0.1:8025");
    }

    @Test
    void deve_manter_cada_variavel_de_porta_quando_ela_e_definida() throws Exception {
        // dado: um valor diferente por variável, para uma não passar pela outra
        Map<String, String> variaveis = Map.of("APP_PORT", "18080", "MGMT_PORT", "18081", "PROMETHEUS_PORT", "19090",
                "GRAFANA_PORT", "13000", "MAILPIT_PORT", "18025");

        assertThat(publicacoes(resolver(variaveis, List.of(Repo.doRepositorio(BASE))))).containsExactlyInAnyOrder(
                "app 8080 em 127.0.0.1:18080", "app 8081 em 127.0.0.1:18081", "prometheus 9090 em 127.0.0.1:19090",
                "grafana 3000 em 127.0.0.1:13000", "mailpit 8025 em 127.0.0.1:18025");
    }

    @Test
    void deve_acusar_cada_forma_de_expor_quando_o_compose_a_usa(@TempDir Path pasta) throws Exception {
        // dado: uma amostra de cada jeito de expor, ao lado dos jeitos permitidos
        Path amostra = pasta.resolve("compose.yml");
        Files.writeString(amostra, """
                name: amostra
                services:
                  curta:
                    image: x
                    ports: ["1001:1", "2", "0.0.0.0:1003:3", "[::]:1004:4", "192.168.0.10:1005:5", "1006-1007:6-7"]
                  longa:
                    image: x
                    ports:
                      - {target: 8, published: "1008"}
                      - {target: 9, published: "1009", host_ip: 127.0.0.1}
                  permitida:
                    image: x
                    ports: ["127.0.0.1:1010:10", "[::1]:1011:11"]
                    expose: ["12"]
                  de_perfil:
                    image: x
                    profiles: [ferramentas]
                    ports: ["1013:13"]
                  rede_do_host:
                    image: x
                    network_mode: host
                  rede_externa_do_host:
                    image: x
                    networks: [fora]
                networks:
                  fora:
                    external: true
                    name: host
                """, StandardCharsets.UTF_8);

        // quando
        List<String> expostas = foraDoLoopback(resolver(Map.of(), List.of(amostra)));

        // então
        assertThat(expostas).containsExactlyInAnyOrder("curta 1 em *:1001", "curta 2 em *:sorteada",
                "curta 3 em 0.0.0.0:1003", "curta 4 em :::1004", "curta 5 em 192.168.0.10:1005", "curta 6 em *:1006",
                "curta 7 em *:1007", "longa 8 em *:1008", "de_perfil 13 em *:1013", "rede_do_host na rede do host",
                "rede_externa_do_host na rede do host");
    }

    @Test
    void deve_ignorar_o_override_pessoal_quando_alguem_abre_uma_porta_na_propria_maquina() throws Exception {
        // `git check-ignore` sai com 1 quando o caminho não é ignorado, e `executar` reprova
        assertThat(executar(Map.of(), Repo.raiz(), "git", "check-ignore", "docker-compose.override.yml").strip())
                .isEqualTo("docker-compose.override.yml");
    }

    /** Todas as publicações do arquivo resolvido, no formato {@code <serviço> <porta> em <endereço>:<publicada>}. */
    @SuppressWarnings("unchecked")
    private static List<String> publicacoes(Map<String, Object> compose) {
        List<String> saida = new ArrayList<>();
        ((Map<String, Map<String, Object>>) compose.get("services")).forEach((nome, servico) -> {
            for (Object item : (List<Object>) servico.getOrDefault("ports", List.of())) {
                Map<String, Object> porta = (Map<String, Object>) item;
                saida.add(nome + " " + porta.get("target") + " em " + porta.getOrDefault("host_ip", "*") + ":"
                        + porta.getOrDefault("published", "sorteada"));
            }
        });
        return saida;
    }

    @SuppressWarnings("unchecked")
    private static List<String> foraDoLoopback(Map<String, Object> compose) {
        List<String> saida = new ArrayList<>(publicacoes(compose).stream()
                .filter(p -> !LOOPBACK.matcher(p.substring(p.indexOf(" em ") + 4, p.lastIndexOf(':'))).matches())
                .toList());
        Map<String, Map<String, Object>> redes =
                (Map<String, Map<String, Object>>) compose.getOrDefault("networks", Map.of());
        ((Map<String, Map<String, Object>>) compose.get("services")).forEach((nome, servico) -> {
            Map<String, Object> doServico = (Map<String, Object>) servico.getOrDefault("networks", Map.of());
            boolean redeDoHost = "host".equals(servico.get("network_mode")) || doServico.keySet().stream()
                    .anyMatch(rede -> "host".equals(redes.getOrDefault(rede, Map.of()).get("name")));
            if (redeDoHost) {
                saida.add(nome + " na rede do host");
            }
        });
        return saida;
    }

    private static Map<String, Object> resolver(Map<String, String> variaveis, List<Path> arquivos) throws Exception {
        List<String> comando = new ArrayList<>(List.of("docker", "compose", "--env-file", "/dev/null",
                "--profile", "*"));
        arquivos.forEach(a -> comando.addAll(List.of("-f", a.toString())));
        comando.addAll(List.of("config", "--format", "json"));
        return new Yaml().load(executar(variaveis, Repo.raiz(), comando.toArray(String[]::new)));
    }

    /** Roda o comando só com {@code PATH}, {@code HOME}, {@code DOCKER_CONFIG} e as variáveis do caso. */
    private static String executar(Map<String, String> variaveis, Path pasta, String... comando)
            throws IOException, InterruptedException {
        Path erros = Files.createTempFile("portas-do-compose", ".log");
        try {
            ProcessBuilder construtor = new ProcessBuilder(comando).directory(pasta.toFile())
                    .redirectError(erros.toFile());
            construtor.environment().keySet().retainAll(List.of("PATH", "HOME", "DOCKER_CONFIG"));
            construtor.environment().putAll(variaveis);
            Process processo = construtor.start();
            String saida = new String(processo.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            assertThat(processo.waitFor(60, TimeUnit.SECONDS)).as("%s terminou em 60 s", comando[0]).isTrue();
            assertThat(processo.exitValue()).as("%s:%n%s", String.join(" ", comando), Files.readString(erros)).isZero();
            return saida;
        } finally {
            Files.delete(erros);
        }
    }
}
