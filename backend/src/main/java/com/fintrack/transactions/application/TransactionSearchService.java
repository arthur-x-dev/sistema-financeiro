package com.fintrack.transactions.application;

import com.fintrack.accounts.application.port.in.FindAccount;
import com.fintrack.categories.application.port.in.FindCategory;
import com.fintrack.shared.paging.Pagina;
import com.fintrack.shared.problem.CampoInvalidoException;
import com.fintrack.shared.problem.NaoAutenticadoException;
import com.fintrack.transactions.application.port.in.SearchTransactions;
import com.fintrack.transactions.application.port.in.Transaction;
import com.fintrack.transactions.application.port.out.TransactionSearch;
import com.fintrack.users.application.port.in.FindProfile;
import com.fintrack.users.application.port.in.UserProfile;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * A busca da pessoa. Os dias viram instantes no fuso do perfil, e a posse da conta e da categoria filtradas só se
 * confere quando nada sai: um resultado já prova que o id é dela, porque a busca filtra pelo dono.
 */
public final class TransactionSearchService implements SearchTransactions {

    private final TransactionSearch transacoes;
    private final FindAccount contas;
    private final FindCategory categorias;
    private final FindProfile perfis;

    public TransactionSearchService(TransactionSearch transacoes, FindAccount contas, FindCategory categorias,
            FindProfile perfis) {
        this.transacoes = Objects.requireNonNull(transacoes);
        this.contas = Objects.requireNonNull(contas);
        this.categorias = Objects.requireNonNull(categorias);
        this.perfis = Objects.requireNonNull(perfis);
    }

    @Override
    public Pagina<Transaction> search(Query consulta) {
        TransactionSearch.Filter filtro = filtro(consulta);
        long total = transacoes.count(consulta.userId(), filtro);
        if (total == 0) {
            exigirPosse(consulta);
            return Pagina.de(List.of(), consulta.page(), total);
        }
        return Pagina.de(transacoes.find(consulta.userId(), filtro, consulta.page()), consulta.page(), total);
    }

    private TransactionSearch.Filter filtro(Query consulta) {
        Instant inicio = null;
        Instant fim = null;
        if (consulta.from() != null || consulta.to() != null) {
            ZoneId fuso = fusoDe(consulta.userId());
            inicio = comecoDo(consulta.from(), fuso);
            // o fim é o começo do dia seguinte: o dia pode durar 23 ou 25 horas
            fim = consulta.to() == null ? null : comecoDo(consulta.to().plusDays(1), fuso);
        }
        return new TransactionSearch.Filter(inicio, fim, consulta.accountId(), consulta.categoryId(),
                consulta.minAmount(), consulta.maxAmount(), consulta.text(), consulta.status(), consulta.direction(),
                consulta.tag());
    }

    private ZoneId fusoDe(UUID dono) {
        return ZoneId.of(perfis.find(dono).map(UserProfile::timezone).orElseThrow(NaoAutenticadoException::new));
    }

    private static Instant comecoDo(LocalDate dia, ZoneId fuso) {
        return dia == null ? null : dia.atStartOfDay(fuso).toInstant();
    }

    private void exigirPosse(Query consulta) {
        if (consulta.accountId() != null && contas.find(consulta.userId(), consulta.accountId()).isEmpty()) {
            throw new CampoInvalidoException("accountId", "validation.conta");
        }
        if (consulta.categoryId() != null
                && categorias.find(consulta.userId(), consulta.categoryId()).isEmpty()) {
            throw new CampoInvalidoException("categoryId", "validation.categoria");
        }
    }
}
