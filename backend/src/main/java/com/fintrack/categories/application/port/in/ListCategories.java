package com.fintrack.categories.application.port.in;

import com.fintrack.shared.paging.Pagina;
import com.fintrack.shared.paging.PedidoDePagina;
import java.util.UUID;

/** As categorias do sistema e as da pessoa, por nome. */
public interface ListCategories {

    Pagina<Category> list(Query query);

    /** {@code kind} nulo não filtra. */
    record Query(UUID userId, PedidoDePagina page, Category.Kind kind) {
    }
}
