package com.fintrack.shared.paging;

import java.util.List;

/** Resposta paginada do ADR-0001 seção 2: {@code {content, page:{number,size,totalElements,totalPages}}}. */
public record Pagina<T>(List<T> content, Metadados page) {

    /** Cópia imutável do conteúdo. */
    public Pagina {
        content = List.copyOf(content);
    }

    @Override
    public List<T> content() {
        return List.copyOf(content);
    }

    /** Metadados da página. */
    public record Metadados(int number, int size, long totalElements, int totalPages) {
    }

    public static <T> Pagina<T> de(List<T> content, PedidoDePagina pedido, long totalElements) {
        if (totalElements < 0) {
            throw new IllegalArgumentException("total negativo");
        }
        int totalPages = (int) ((totalElements + pedido.size() - 1) / pedido.size());
        return new Pagina<>(content, new Metadados(pedido.page(), pedido.size(), totalElements, totalPages));
    }
}
