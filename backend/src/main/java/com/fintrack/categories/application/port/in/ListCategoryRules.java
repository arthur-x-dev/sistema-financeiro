package com.fintrack.categories.application.port.in;

import com.fintrack.shared.paging.Pagina;
import com.fintrack.shared.paging.PedidoDePagina;
import java.util.UUID;

/** As regras da pessoa, por prioridade ou por padrão. */
public interface ListCategoryRules {

    Pagina<CategoryRule> list(Query query);

    record Query(UUID userId, PedidoDePagina page) {
    }
}
