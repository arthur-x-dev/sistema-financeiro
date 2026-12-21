package com.fintrack.shared.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fintrack.testsupport.ChavesDeTeste;
import com.fintrack.testsupport.IntegrationTest;
import com.fintrack.testsupport.TestClock;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * M-0005, a porta {@link TrilhaDeAuditoria} contra o Postgres real: o que a regra promete (ADR-0001 seções 2 e 3,
 * ADR-0002 B15 e B16), não só o que a função faz. IP só como HMAC, {@code details} sempre mascarado, correlationId do
 * MDC, instante do {@code Clock} da aplicação. O papel restrito é provado em {@code PapelDaAplicacaoIT} e
 * {@code DoisPapeisNoContextoIT}; aqui o contexto é o padrão da suíte (um papel só).
 */
@IntegrationTest
@Tag("observabilidade")
@Tag("lgpd")
@ExtendWith(OutputCaptureExtension.class)
class TrilhaDeAuditoriaIT {

    private static final String IP = "203.0.113.7";

    @Autowired
    TrilhaDeAuditoria trilha;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TestClock relogio;

    @Autowired
    PlatformTransactionManager transacoes;

    private static EventoDeAuditoria evento(UUID entidade, String ip, Map<String, Object> detalhes) {
        return new EventoDeAuditoria(UUID.randomUUID(), "TESTE_ACAO", "teste", entidade, ip, detalhes);
    }

    private Map<String, Object> linha(UUID entidade) {
        return jdbc.queryForMap("select * from audit_log where entity_id = ?", entidade);
    }

    private static byte[] hmac(String chave, String ip) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(chave.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return mac.doFinal(ip.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void deve_gravar_ator_acao_entidade_e_instante_do_clock_quando_registra_um_evento() {
        // dado
        UUID entidade = UUID.randomUUID();
        UUID ator = UUID.randomUUID();
        Instant antes = relogio.instant();

        // quando
        trilha.registrar(new EventoDeAuditoria(ator, "CONTA_CRIADA", "account", entidade, null, Map.of()));

        // então
        Instant depois = relogio.instant();
        Map<String, Object> l = linha(entidade);
        assertThat(l.get("actor_user_id")).isEqualTo(ator);
        assertThat(l.get("action")).isEqualTo("CONTA_CRIADA");
        assertThat(l.get("entity_type")).isEqualTo("account");
        OffsetDateTime quando = jdbc.queryForObject("select occurred_at from audit_log where entity_id = ?",
                OffsetDateTime.class, entidade);
        assertThat(quando.toInstant()).isAfter(antes).isBefore(depois);
    }

    @Test
    void deve_gravar_o_correlation_id_do_mdc_quando_ha_requisicao_em_curso() {
        // dado
        UUID entidade = UUID.randomUUID();
        String correlacao = UUID.randomUUID().toString();
        MDC.put("correlationId", correlacao);

        // quando
        try {
            trilha.registrar(evento(entidade, null, Map.of()));
        } finally {
            MDC.remove("correlationId");
        }

        // então
        assertThat(linha(entidade).get("correlation_id")).isEqualTo(correlacao);
    }

    @Test
    void deve_gravar_correlation_id_nulo_quando_nao_ha_correlation_id_no_mdc() {
        // dado
        UUID entidade = UUID.randomUUID();
        MDC.remove("correlationId");

        // quando
        trilha.registrar(evento(entidade, null, Map.of()));

        // então: nada de id inventado: a coluna é anulável (job fora de requisição)
        assertThat(linha(entidade).get("correlation_id")).isNull();
    }

    @Test
    void deve_gravar_o_ip_como_hmac_sha256_com_a_chave_do_ambiente_quando_o_evento_traz_ip() throws Exception {
        // dado
        UUID entidade = UUID.randomUUID();

        // quando
        trilha.registrar(evento(entidade, IP, Map.of()));

        // então
        byte[] gravado = (byte[]) linha(entidade).get("ip_hash");
        assertThat(gravado).hasSize(32).isEqualTo(hmac(ChavesDeTeste.AUDITORIA_IP_HMAC, IP));
        // um SHA-256 puro do IP (sem chave) seria refeito por quem tem a tabela: não pode ser isso
        assertThat(gravado).isNotEqualTo(MessageDigest.getInstance("SHA-256").digest(IP.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void deve_gravar_hash_igual_para_o_mesmo_ip_e_diferente_para_outro_quando_dois_eventos_chegam() {
        // dado
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        UUID c = UUID.randomUUID();

        // quando
        trilha.registrar(evento(a, IP, Map.of()));
        trilha.registrar(evento(b, IP, Map.of()));
        trilha.registrar(evento(c, "203.0.113.8", Map.of()));

        // então
        assertThat((byte[]) linha(a).get("ip_hash")).isEqualTo((byte[]) linha(b).get("ip_hash"))
                .isNotEqualTo((byte[]) linha(c).get("ip_hash"));
    }

    @Test
    void deve_gravar_ip_hash_nulo_quando_o_evento_nao_traz_ip() {
        // dado
        UUID entidade = UUID.randomUUID();

        // quando
        trilha.registrar(evento(entidade, null, Map.of()));

        // então
        assertThat(linha(entidade).get("ip_hash")).isNull();
    }

    @Test
    void deve_manter_o_ip_fora_da_linha_inteira_e_do_log_quando_registra_um_evento(CapturedOutput saida) {
        // dado
        UUID entidade = UUID.randomUUID();
        Map<String, Object> detalhes = Map.of("origem", "cadastro");

        // quando
        trilha.registrar(evento(entidade, IP, detalhes));

        // então: nenhuma coluna, em nenhuma forma de texto, carrega o IP; o log também não
        String linhaEmTexto = jdbc.queryForObject("select a::text from audit_log a where entity_id = ?", String.class, entidade);
        assertThat(linhaEmTexto).doesNotContain(IP);
        assertThat(saida.getAll()).doesNotContain(IP);
    }

    @Test
    void deve_mascarar_o_details_inteiro_e_manter_o_que_nao_e_sensivel_quando_o_evento_traz_dado_pessoal() {
        // dado
        UUID entidade = UUID.randomUUID();
        Map<String, Object> aninhado = new LinkedHashMap<>();
        aninhado.put("authorization", "Bearer test-bearer-zzz999");
        aninhado.put("contato", "test.beltrana@exemplo.test");
        Map<String, Object> detalhes = new LinkedHashMap<>();
        detalhes.put("email", "test.fulana@exemplo.test");
        detalhes.put("documento", "529.982.247-25");
        detalhes.put("cartao", "5555 5555 5555 4444");
        detalhes.put("observacao", "refresh token=test-token-abc123xyz recebido");
        detalhes.put("senha", "test-segredo-8877");
        detalhes.put("aninhado", aninhado);
        detalhes.put("lista", List.of("test.outra@exemplo.test", "preservado-na-lista"));
        detalhes.put("preservado", "valor-comum-123");
        detalhes.put("quantidade", 3);
        detalhes.put("ativo", true);

        // quando
        trilha.registrar(evento(entidade, null, detalhes));

        // então
        String gravado = jdbc.queryForObject("select details::text from audit_log where entity_id = ?", String.class, entidade);
        assertThat(gravado).doesNotContain("test.fulana@exemplo.test", "529.982.247-25", "5555 5555 5555 4444",
                "test-token-abc123xyz", "test-segredo-8877", "test-bearer-zzz999", "test.beltrana@exemplo.test",
                "test.outra@exemplo.test").contains("[MASCARADO]");
        assertThat(gravado).contains("valor-comum-123", "preservado-na-lista");
        assertThat(jdbc.queryForObject("select jsonb_typeof(details->'quantidade') from audit_log where entity_id = ?",
                String.class, entidade)).isEqualTo("number");
        assertThat(jdbc.queryForObject("select details->>'quantidade' from audit_log where entity_id = ?",
                String.class, entidade)).isEqualTo("3");
        assertThat(jdbc.queryForObject("select jsonb_typeof(details->'ativo') from audit_log where entity_id = ?",
                String.class, entidade)).isEqualTo("boolean");
    }

    @Test
    void deve_gravar_objeto_vazio_quando_o_evento_nao_traz_detalhes() {
        // dado
        UUID entidade = UUID.randomUUID();

        // quando
        trilha.registrar(evento(entidade, null, null));

        // então
        assertThat(jdbc.queryForObject("select details::text from audit_log where entity_id = ?", String.class, entidade))
                .isEqualTo("{}");
    }

    @Test
    void deve_recusar_o_evento_sem_acao_ou_sem_tipo_de_entidade_e_nao_gravar_nada_quando_o_texto_e_branco() {
        // dado
        UUID entidade = UUID.randomUUID();

        // quando e então
        assertThatThrownBy(() -> trilha.registrar(new EventoDeAuditoria(null, "  ", "teste", entidade, null, Map.of())))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> trilha.registrar(new EventoDeAuditoria(null, "TESTE_ACAO", "", entidade, null, Map.of())))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(jdbc.queryForObject("select count(*) from audit_log where entity_id = ?", Integer.class, entidade))
                .isZero();
    }

    @Test
    void deve_participar_da_transacao_de_quem_chama_quando_o_chamador_desfaz_ou_confirma() {
        // dado: a trilha nasce na transação do dado (como o outbox); desfazer a ação desfaz o registro
        UUID desfeita = UUID.randomUUID();
        UUID confirmada = UUID.randomUUID();
        TransactionTemplate tx = new TransactionTemplate(transacoes);

        // quando
        tx.executeWithoutResult(status -> {
            trilha.registrar(evento(desfeita, null, Map.of()));
            status.setRollbackOnly();
        });
        tx.executeWithoutResult(status -> trilha.registrar(evento(confirmada, null, Map.of())));

        // então
        assertThat(jdbc.queryForObject("select count(*) from audit_log where entity_id = ?", Integer.class, desfeita)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from audit_log where entity_id = ?", Integer.class, confirmada)).isEqualTo(1);
    }

    @Test
    void deve_expor_so_registrar_quando_a_porta_e_lida() {
        // a trilha é append-only também no código: sem alterar nem apagar pela porta
        Set<String> metodos = new HashSet<>();
        for (var m : TrilhaDeAuditoria.class.getMethods()) {
            metodos.add(m.getName());
        }
        assertThat(metodos).containsExactly("registrar");
    }
}
