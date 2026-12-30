package com.fintrack.shared.outbox;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

/** M-0061, o relay sem banco nem broker: o que se marca, o que se pula, o lote e o expurgo. */
@ExtendWith(OutputCaptureExtension.class)
class OutboxRelayTest {

    private static final Instant AGORA = Instant.parse("2026-03-10T12:00:00Z");

    private final Loja loja = new Loja();
    private final Carteiro carteiro = new Carteiro();
    private final Transacoes transacoes = new Transacoes();
    private final OutboxRelay relay = new OutboxRelay(loja, carteiro, transacoes,
            Clock.fixed(AGORA, ZoneOffset.UTC));

    @Test
    void deve_marcar_publicado_so_depois_da_confirmacao() {
        // prova: published_at só depois de o broker confirmar · mata: marcar antes de publicar
        OutboxMessage linha = loja.nova();

        assertThat(relay.publishPending()).isEqualTo(1);

        assertThat(loja.diario).containsExactly("publicar " + linha.id(), "marcar " + linha.id());
        assertThat(loja.publicadas).containsEntry(linha.id(), AGORA);
    }

    static Stream<Throwable> falhasDeUmItemSo() {
        return Stream.of(new IllegalStateException("segredo-da-falha"), new StackOverflowError("segredo-da-falha"),
                new ConfirmTimeoutException(new IllegalStateException("segredo-da-falha")));
    }

    @ParameterizedTest
    @MethodSource("falhasDeUmItemSo")
    void deve_seguir_para_os_outros_quando_a_publicacao_de_um_item_falha(Throwable falha, CapturedOutput saida) {
        // prova: nem RuntimeException nem Error param a rodada, e o item fica para a próxima (DIVERGE da M-0055)
        // · mata: `catch (RuntimeException e)`; laço sem try; marcar mesmo tendo falhado; WARN com a mensagem; uma
        // confirmação atrasada tratada como broker fora
        OutboxMessage antes = loja.nova();
        OutboxMessage ruim = loja.nova();
        OutboxMessage depois = loja.nova();
        carteiro.falhas.put(ruim.id(), falha);

        assertThat(relay.publishPending()).isEqualTo(2);

        assertThat(loja.publicadas).containsOnlyKeys(antes.id(), depois.id());
        assertThat(saida).contains("WARN").contains(ruim.id().toString()).doesNotContain("segredo-da-falha");

        carteiro.falhas.clear();
        assertThat(relay.publishPending()).isEqualTo(1);
        assertThat(loja.publicadas).containsKey(ruim.id());
    }

    @Test
    void deve_seguir_para_os_outros_quando_a_marcacao_de_um_item_falha() {
        // prova: falha depois de publicar também é só daquele item · mata: try só em volta da publicação
        OutboxMessage ruim = loja.nova();
        OutboxMessage depois = loja.nova();
        loja.marcacaoFalha.add(ruim.id());

        assertThat(relay.publishPending()).isEqualTo(1);

        assertThat(loja.publicadas).containsOnlyKeys(depois.id());
    }

    @Test
    void deve_travar_de_100_em_100_ate_acabar_cada_lote_numa_transacao() {
        // prova: teto por transação e a rodada vai até o fim · mata: sem teto; um lote só por rodada; travar fora da
        // transação; uma transação para tudo
        for (int i = 0; i < 250; i++) {
            loja.nova();
        }

        assertThat(relay.publishPending()).isEqualTo(250);

        assertThat(loja.limites).isNotEmpty().allMatch(l -> l == 100);
        assertThat(loja.travouForaDeTransacao).isFalse();
        assertThat(transacoes.abertas).isGreaterThanOrEqualTo(3);
        assertThat(carteiro.enviadas).hasSize(250).doesNotHaveDuplicates();
    }

    @Test
    void deve_publicar_os_novos_quando_mais_de_um_lote_de_antigos_falha_sempre() {
        // prova: veneno não vira tampão · mata: sempre ler os 100 mais antigos; parar no lote que falhou inteiro
        for (int i = 0; i < 150; i++) {
            carteiro.falhas.put(loja.nova().id(), new IllegalStateException("sem rota"));
        }
        OutboxMessage boa = loja.nova();

        assertThat(relay.publishPending()).isEqualTo(1);

        assertThat(loja.publicadas).containsOnlyKeys(boa.id());
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 2, 150})
    void deve_encerrar_a_rodada_no_primeiro_item_sem_conexao(int caiNo, CapturedOutput saida) {
        // prova: broker fora não vira uma tentativa nem um WARN por linha · mata: tratar como falha do item; sair só
        // do lote e ler o seguinte; desfazer a transação e perder a marca do que já saiu; calar; WARN com a mensagem
        for (int i = 0; i < 250; i++) {
            loja.nova();
        }
        carteiro.quedaNaTentativa = caiNo + 1;

        assertThat(relay.publishPending()).isEqualTo(caiNo);

        assertThat(carteiro.tentativas).isEqualTo(caiNo + 1);
        assertThat(loja.limites).hasSize(caiNo / 100 + 1);
        assertThat(loja.publicadas).hasSize(caiNo);
        assertThat(avisos(saida)).hasSize(1);
        assertThat(saida).doesNotContain("segredo-da-falha");

        carteiro.quedaNaTentativa = 0;
        assertThat(relay.publishPending()).isEqualTo(250 - caiNo);
        assertThat(loja.publicadas).hasSize(250);
    }

    @Test
    void deve_encerrar_a_rodada_na_terceira_confirmacao_seguida_sem_resposta(CapturedOutput saida) {
        // prova: broker mudo não custa o prazo de cada linha · mata: seguir até o fim; parar na primeira; WARN por
        // linha pendente
        for (int i = 0; i < 250; i++) {
            carteiro.falhas.put(loja.nova().id(), new ConfirmTimeoutException(null));
        }

        assertThat(relay.publishPending()).isZero();

        assertThat(carteiro.tentativas).isEqualTo(3);
        assertThat(loja.limites).hasSize(1);
        assertThat(avisos(saida)).hasSizeBetween(1, 3);
    }

    @Test
    void deve_contar_so_as_confirmacoes_sem_resposta_seguidas() {
        // prova: atrasos soltos não encerram · mata: contar o total da rodada; não zerar no sucesso nem na outra falha
        for (int i = 0; i < 9; i++) {
            OutboxMessage linha = loja.nova();
            if (i == 2) {
                carteiro.falhas.put(linha.id(), new IllegalStateException("recusada"));
            } else if (i != 5) {
                carteiro.falhas.put(linha.id(), new ConfirmTimeoutException(null));
            }
        }

        // T T R T T ok T T T: só as três últimas são seguidas
        assertThat(relay.publishPending()).isEqualTo(1);

        assertThat(carteiro.tentativas).isEqualTo(9);
    }

    private static List<String> avisos(CapturedOutput saida) {
        return saida.getAll().lines().filter(l -> l.contains("WARN") && l.contains("OutboxRelay")).toList();
    }

    @Test
    void deve_apagar_o_que_foi_publicado_ha_mais_de_7_dias() {
        // prova: retenção de 7 dias pelo relógio injetado · mata: outro prazo; relógio do sistema; data futura
        relay.purgePublished();

        assertThat(loja.corte).isEqualTo(AGORA.minus(Duration.ofDays(7)));
    }

    private final class Loja implements OutboxStore {

        final List<OutboxMessage> linhas = new ArrayList<>();
        final Map<UUID, Instant> publicadas = new HashMap<>();
        final Set<UUID> marcacaoFalha = new HashSet<>();
        final List<String> diario = new ArrayList<>();
        final List<Integer> limites = new ArrayList<>();
        boolean travouForaDeTransacao;
        Instant corte;

        OutboxMessage nova() {
            int n = linhas.size();
            OutboxMessage linha = new OutboxMessage(new UUID(0, n), "Teste", UUID.randomUUID(),
                    "integrations.sync-requested", "{\"version\":1,\"data\":{}}", AGORA.minusSeconds(1000 - n));
            linhas.add(linha);
            return linha;
        }

        @Override
        public List<OutboxMessage> lockPending(OutboxMessage after, int limit) {
            travouForaDeTransacao |= !transacoes.dentro;
            limites.add(limit);
            Comparator<OutboxMessage> ordem = Comparator.comparing(OutboxMessage::occurredAt)
                    .thenComparing(OutboxMessage::id);
            return linhas.stream().filter(l -> !publicadas.containsKey(l.id()))
                    .filter(l -> after == null || ordem.compare(l, after) > 0).sorted(ordem).limit(limit).toList();
        }

        @Override
        public void markPublished(UUID id, Instant at) {
            if (marcacaoFalha.contains(id)) {
                throw new IllegalStateException("falha ao marcar");
            }
            diario.add("marcar " + id);
            publicadas.put(id, at);
        }

        @Override
        public int deletePublishedBefore(Instant cutoff) {
            corte = cutoff;
            return 0;
        }
    }

    private final class Carteiro implements MessagePublisher {

        final Map<UUID, Throwable> falhas = new HashMap<>();
        final List<UUID> enviadas = new ArrayList<>();
        int tentativas;
        /** A partir desta tentativa (1 é a primeira) não há conexão; 0, sempre há. */
        int quedaNaTentativa;

        @Override
        public void publish(OutboxMessage message) {
            tentativas++;
            if (quedaNaTentativa > 0 && tentativas >= quedaNaTentativa) {
                throw new BrokerUnavailableException(new IllegalStateException("segredo-da-falha"));
            }
            Throwable falha = falhas.get(message.id());
            if (falha instanceof Error erro) {
                throw erro;
            }
            if (falha != null) {
                throw (RuntimeException) falha;
            }
            loja.diario.add("publicar " + message.id());
            enviadas.add(message.id());
        }
    }

    private static final class Transacoes implements TransactionOperations {

        int abertas;
        boolean dentro;

        @Override
        public <T> T execute(TransactionCallback<T> acao) {
            abertas++;
            dentro = true;
            try {
                return acao.doInTransaction(new SimpleTransactionStatus());
            } finally {
                dentro = false;
            }
        }
    }
}
