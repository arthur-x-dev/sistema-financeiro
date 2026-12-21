package com.fintrack.shared.audit;

import com.fintrack.shared.web.CorrelationIdFilter;
import java.sql.Timestamp;
import java.time.Clock;
import org.slf4j.MDC;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** Grava na tabela {@code audit_log}, na transação do chamador. */
class TrilhaDeAuditoriaJdbc implements TrilhaDeAuditoria {

    private static final String INSERT = "insert into audit_log (actor_user_id, action, entity_type, entity_id, "
            + "occurred_at, correlation_id, ip_hash, details) values (?, ?, ?, ?, ?, ?, ?, ?::jsonb)";

    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final IpHmac ipHmac;
    private final JsonMapper json;

    TrilhaDeAuditoriaJdbc(JdbcTemplate jdbc, Clock clock, IpHmac ipHmac, JsonMapper json) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.ipHmac = ipHmac;
        this.json = json;
    }

    @Override
    @Transactional
    public void registrar(EventoDeAuditoria evento) {
        if (evento.acao() == null || evento.acao().isBlank()) {
            throw new IllegalArgumentException("a acao da trilha e obrigatoria");
        }
        if (evento.tipoDaEntidade() == null || evento.tipoDaEntidade().isBlank()) {
            throw new IllegalArgumentException("o tipo da entidade da trilha e obrigatorio");
        }
        byte[] hashDoIp = evento.ip() == null ? null : ipHmac.de(evento.ip());
        String detalhes = json.writeValueAsString(MascaraDeDetalhes.mascarar(evento.detalhes()));
        jdbc.update(INSERT, evento.ator(), evento.acao(), evento.tipoDaEntidade(), evento.idDaEntidade(),
                Timestamp.from(clock.instant()), MDC.get(CorrelationIdFilter.CHAVE), hashDoIp, detalhes);
    }
}
