package com.fintrack.transactions.application.port.out;

import com.fintrack.shared.paging.PedidoDePagina;
import java.util.List;
import java.util.UUID;

/** As tags do dono que alguma transação viva dele carrega. */
public interface TagSearch {

    /** Os nomes da página pedida, na direção dela. */
    List<String> find(UUID userId, PedidoDePagina page);

    long count(UUID userId);
}
