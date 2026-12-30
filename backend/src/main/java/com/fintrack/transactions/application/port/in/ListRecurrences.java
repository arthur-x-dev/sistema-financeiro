package com.fintrack.transactions.application.port.in;

import com.fintrack.shared.paging.Pagina;
import com.fintrack.shared.paging.PedidoDePagina;
import java.util.UUID;

/** As recorrências não excluídas da pessoa, também as encerradas. */
public interface ListRecurrences {

    Pagina<Recurrence> list(UUID userId, PedidoDePagina page);
}
