package com.fintrack.transactions.application.port.in;

import com.fintrack.shared.paging.Pagina;
import com.fintrack.shared.paging.PedidoDePagina;
import java.util.UUID;

/** A página das tags em uso: as da pessoa que alguma transação viva dela carrega, ordenadas pelo nome sem caixa. */
public interface ListTags {

    /** {@code page} vem com o campo e a direção já preenchidos. */
    Pagina<String> list(UUID userId, PedidoDePagina page);
}
