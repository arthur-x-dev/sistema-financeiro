package com.fintrack.transactions.infrastructure;

import com.fintrack.shared.paging.PedidoDePagina;
import com.fintrack.transactions.application.port.in.Transaction;
import com.fintrack.transactions.application.port.out.TransactionSearch;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** A busca por JDBC. O SQL é só de constantes: o que vem de fora entra por parâmetro. */
class TransactionSearchJdbc implements TransactionSearch {

    // o dono e a exclusão ficam fora de qualquer parêntese: nenhum filtro os alcança.
    // strpos, e não like: %, _ e \ do texto são caracteres comuns. A caixa é a do banco
    private static final String FILTRO = " from transactions where user_id = ? and deleted_at is null "
            + "and (cast(? as timestamptz) is null or booked_at >= cast(? as timestamptz)) "
            + "and (cast(? as timestamptz) is null or booked_at < cast(? as timestamptz)) "
            + "and (cast(? as uuid) is null or account_id = cast(? as uuid)) "
            + "and (cast(? as uuid) is null or category_id = cast(? as uuid)) "
            + "and (cast(? as numeric) is null or amount >= cast(? as numeric)) "
            + "and (cast(? as numeric) is null or amount <= cast(? as numeric)) "
            + "and (cast(? as text) is null or strpos(lower(description), lower(cast(? as text))) > 0 "
            + "or strpos(lower(coalesce(merchant_name, '')), lower(cast(? as text))) > 0 "
            + "or strpos(lower(coalesce(notes, '')), lower(cast(? as text))) > 0) "
            + "and (cast(? as text) is null or status = cast(? as text)) "
            + "and (cast(? as text) is null or direction = cast(? as text)) "
            // a tag inteira; o vínculo e a tag têm de ser do dono da transação
            + "and (cast(? as text) is null or exists (select 1 from transaction_tags tt join tags t "
            + "on t.id = tt.tag_id where tt.transaction_id = transactions.id and tt.user_id = transactions.user_id "
            + "and t.user_id = transactions.user_id and lower(t.name) = lower(cast(? as text))))";

    private static final String BUSCA = "select " + TransactionStoreJdbc.COLUNAS + FILTRO + " order by ";

    // o desempate é crescente nas duas direções
    private static final String FIM = ", id asc limit ? offset ?";

    private static final String CONTA = "select count(*)" + FILTRO;

    private final JdbcTemplate jdbc;

    TransactionSearchJdbc(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<Transaction> find(UUID userId, Filter filter, PedidoDePagina page) {
        List<Object> parametros = new ArrayList<>(parametros(userId, filter));
        parametros.add(page.size());
        parametros.add(page.offset());
        return jdbc.query(consulta(page), TransactionStoreJdbc::transacao, parametros.toArray());
    }

    @Override
    public long count(UUID userId, Filter filter) {
        return Objects.requireNonNull(jdbc.queryForObject(CONTA, Long.class, parametros(userId, filter).toArray()));
    }

    /** Na ordem das interrogações de {@code FILTRO}. */
    private static List<Object> parametros(UUID userId, Filter filtro) {
        List<Object> parametros = new ArrayList<>();
        parametros.add(userId);
        repetir(parametros, emUtc(filtro.from()), 2);
        repetir(parametros, emUtc(filtro.before()), 2);
        repetir(parametros, filtro.accountId(), 2);
        repetir(parametros, filtro.categoryId(), 2);
        repetir(parametros, filtro.minAmount(), 2);
        repetir(parametros, filtro.maxAmount(), 2);
        repetir(parametros, filtro.text(), 4);
        repetir(parametros, filtro.status() == null ? null : filtro.status().name(), 2);
        repetir(parametros, filtro.direction() == null ? null : filtro.direction().name(), 2);
        repetir(parametros, filtro.tag(), 2);
        return parametros;
    }

    private static void repetir(List<Object> parametros, Object valor, int vezes) {
        parametros.addAll(Collections.nCopies(vezes, valor));
    }

    private static String consulta(PedidoDePagina page) {
        boolean desc = page.direcao() == PedidoDePagina.Direcao.DESC;
        return switch (page.campo()) {
            case "bookedAt" -> desc ? BUSCA + "booked_at desc" + FIM : BUSCA + "booked_at asc" + FIM;
            case "amount" -> desc ? BUSCA + "amount desc" + FIM : BUSCA + "amount asc" + FIM;
            case "description" -> desc ? BUSCA + "lower(description) desc" + FIM
                    : BUSCA + "lower(description) asc" + FIM;
            default -> throw new IllegalArgumentException("ordem desconhecida");
        };
    }

    private static OffsetDateTime emUtc(Instant instante) {
        return instante == null ? null : instante.atOffset(ZoneOffset.UTC);
    }
}
