package com.fintrack.transactions.infrastructure.attachments;

import static com.fintrack.testsupport.BytesDeAnexo.pdf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.when;

import com.fintrack.shared.problem.ServicoIndisponivelException;
import com.fintrack.testsupport.Repo;
import com.fintrack.transactions.application.attachments.AttachmentStorage;
import com.fintrack.transactions.application.attachments.AttachmentStore;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.scheduling.annotation.Scheduled;
import org.yaml.snakeyaml.Yaml;

/** M-0075: a varredura apaga a pasta de quem foi expurgado, e de mais ninguém. */
class VarreduraDeAnexosTest {

    private final UUID expurgada = UUID.randomUUID();
    private final UUID viva = UUID.randomUUID();
    private final UUID anexo = UUID.randomUUID();
    private final AttachmentStore linhas = mock(AttachmentStore.class);

    @TempDir
    Path raiz;

    @TempDir
    Path fora;

    private DiskAttachmentStorage disco() {
        return new DiskAttachmentStorage(raiz);
    }

    private void anexar(UUID dono) {
        disco().save(dono, anexo, new ByteArrayInputStream(pdf()));
    }

    private Path pasta(UUID dono) {
        return raiz.resolve(dono.toString());
    }

    private void expurgadas(Set<UUID> quais) {
        when(linhas.purged(anyCollection())).thenAnswer(chamada -> {
            Collection<UUID> donos = chamada.getArgument(0);
            Set<UUID> resposta = new LinkedHashSet<>(donos);
            resposta.retainAll(quais);
            return resposta;
        });
    }

    // prova: a pasta da conta expurgada sai, com o temporário que a queda deixou; a das outras fica inteira · mata: corpo
    // vazio; apagar todo dono listado sem perguntar
    @Test
    void deve_apagar_so_a_pasta_de_quem_foi_expurgado() throws IOException {
        anexar(expurgada);
        anexar(viva);
        Files.writeString(pasta(expurgada).resolve(".envio-test.tmp"), "test-sobra-de-queda");
        Path emCurso = Files.writeString(pasta(viva).resolve(".envio-test.tmp"), "test-envio-em-curso");
        expurgadas(Set.of(expurgada));

        new VarreduraDeAnexos(linhas, disco()).varrer();

        assertThat(pasta(expurgada)).doesNotExist();
        assertThat(pasta(viva).resolve(anexo.toString())).exists();
        assertThat(emCurso).exists();
    }

    // prova: resposta vazia não é «ninguém existe» · mata: perguntar quem existe e apagar o resto
    @Test
    void deve_nao_apagar_nada_quando_a_resposta_vem_vazia() {
        anexar(expurgada);
        anexar(viva);
        expurgadas(Set.of());

        new VarreduraDeAnexos(linhas, disco()).varrer();

        assertThat(pasta(expurgada)).exists();
        assertThat(pasta(viva)).exists();
    }

    // prova: banco fora não apaga · mata: tratar a falha da consulta como «todos expurgados»
    @Test
    void deve_nao_apagar_nada_quando_a_consulta_falha() {
        anexar(expurgada);
        anexar(viva);
        when(linhas.purged(anyCollection())).thenThrow(new DataAccessResourceFailureException("test-banco-fora"));

        // a exceção pode subir ou virar log: o que importa é o disco
        catchThrowable(() -> new VarreduraDeAnexos(linhas, disco()).varrer());

        assertThat(pasta(expurgada).resolve(anexo.toString())).exists();
        assertThat(pasta(viva).resolve(anexo.toString())).exists();
    }

    // prova: link não é seguido, nem na raiz nem dentro da pasta expurgada · mata: apagar pelo link o que está fora;
    // Files.walk com FOLLOW_LINKS
    @Test
    void deve_nao_seguir_link_simbolico() throws IOException {
        Path alheio = Files.writeString(fora.resolve("test-alheio"), "test");
        Path dentroDeOutra = Files.createDirectories(fora.resolve("test-pasta")).resolve("test-alheio");
        Files.writeString(dentroDeOutra, "test");
        UUID ligada = UUID.randomUUID();
        Files.createSymbolicLink(pasta(ligada), fora);
        anexar(expurgada);
        Files.createSymbolicLink(pasta(expurgada).resolve(UUID.randomUUID().toString()), dentroDeOutra.getParent());
        expurgadas(Set.of(expurgada, ligada));

        new VarreduraDeAnexos(linhas, disco()).varrer();

        assertThat(alheio).exists();
        assertThat(dentroDeOutra).exists();
        assertThat(pasta(expurgada)).doesNotExist();
    }

    // prova: a pasta que falha não derruba a rodada nem gasta o teto, e o teto é de 100 pastas apagadas · mata: sem
    // try por pasta; sem teto; teto contado por tentativa (100 que falham para sempre deixariam o resto sem vez)
    @Test
    void deve_apagar_no_maximo_100_por_rodada_sem_contar_a_que_falha() {
        AttachmentStorage falso = mock(AttachmentStorage.class);
        List<UUID> donos = Stream.generate(UUID::randomUUID).limit(102).toList();
        when(falso.owners()).thenReturn(donos);
        when(linhas.purged(any())).thenReturn(new LinkedHashSet<>(donos));
        doThrow(new ServicoIndisponivelException(new IOException("test-preso"))).when(falso).deleteAll(donos.get(0));

        new VarreduraDeAnexos(linhas, falso).varrer();

        assertThat(mockingDetails(falso).getInvocations().stream()
                .filter(i -> i.getMethod().getName().equals("deleteAll"))
                .map(i -> (UUID) i.getArgument(0)))
                .containsExactlyElementsOf(donos.subList(0, 101));
    }

    // prova: job com ShedLock (R11) · mata: sem @Scheduled; cron fixo; sem lock ou com o nome de outro job
    @Test
    void deve_rodar_na_agenda_da_configuracao_com_lock_proprio() throws NoSuchMethodException {
        Method varrer = VarreduraDeAnexos.class.getDeclaredMethod("varrer");

        Scheduled agenda = varrer.getAnnotation(Scheduled.class);
        assertThat(agenda).isNotNull();
        assertThat(agenda.cron()).isEqualTo("${fintrack.varredura-de-anexos.cron}");
        assertThat(agenda.zone()).isEqualTo("UTC");
        SchedulerLock lock = varrer.getAnnotation(SchedulerLock.class);
        assertThat(lock).isNotNull();
        assertThat(lock.name()).isEqualTo("varredura-de-anexos");
    }

    // prova: de hora em hora, em minuto próprio, desligado nos testes · mata: diário; no minuto de outro job; ligado no
    // perfil test
    @Test
    void deve_estar_de_hora_em_hora_noutro_minuto_e_desligado_nos_testes() {
        assertThat(cron("application.yml", "varredura-de-anexos")).matches("0 [1-5]?[0-9] \\* \\* \\* \\*")
                .isNotIn(Stream.of("limpeza", "expurgo-de-contas", "efetivacao", "recorrencias")
                        .map(job -> cron("application.yml", job)).toArray());
        assertThat(cron("application-test.yml", "varredura-de-anexos")).isEqualTo("-");
    }

    @SuppressWarnings("unchecked")
    private static String cron(String arquivo, String job) {
        Map<String, Object> config = new Yaml().load(Repo.ler(Repo.doRepositorio("backend/src/main/resources/"
                + arquivo)));
        Map<String, Object> fintrack = (Map<String, Object>) config.get("fintrack");
        Map<String, Object> bloco = (Map<String, Object>) fintrack.getOrDefault(job, Map.of());
        return String.valueOf(bloco.get("cron"));
    }
}
