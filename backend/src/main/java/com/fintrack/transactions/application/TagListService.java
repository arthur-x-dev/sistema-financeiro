package com.fintrack.transactions.application;

import com.fintrack.shared.paging.Pagina;
import com.fintrack.shared.paging.PedidoDePagina;
import com.fintrack.transactions.application.port.in.ListTags;
import com.fintrack.transactions.application.port.out.TagSearch;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** A listagem das tags em uso. */
public final class TagListService implements ListTags {

    private final TagSearch tags;

    public TagListService(TagSearch tags) {
        this.tags = Objects.requireNonNull(tags);
    }

    @Override
    public Pagina<String> list(UUID userId, PedidoDePagina page) {
        long total = tags.count(userId);
        return Pagina.de(total == 0 ? List.of() : tags.find(userId, page), page, total);
    }
}
