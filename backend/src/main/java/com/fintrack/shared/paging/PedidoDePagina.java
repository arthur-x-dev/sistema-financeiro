package com.fintrack.shared.paging;

import java.util.Set;

/**
 * Pedido de página já validado (ADR-0001 seção 2): {@code page} a partir de 0, {@code size} de 1 a 100 e
 * ordenação só por campo da lista branca do recurso, para que a entrada nunca vire {@code ORDER BY}.
 */
public record PedidoDePagina(int page, int size, String campo, Direcao direcao) {

    /** Direção da ordenação. */
    public enum Direcao { ASC, DESC }

    private static final int PAGINA_PADRAO = 0;
    private static final int TAMANHO_PADRAO = 20;
    private static final int TAMANHO_MAXIMO = 100;

    public long offset() {
        return (long) page * size;
    }

    /**
     * Valida e monta o pedido; nulo usa o padrão. {@code sort} é {@code campo[,asc|desc]}, com o campo igual
     * (exato) a um da lista branca.
     *
     * @throws PaginacaoInvalidaException se {@code page}, {@code size} ou {@code sort} estiver fora do contrato
     */
    public static PedidoDePagina de(Integer page, Integer size, String sort, Set<String> camposPermitidos) {
        int p = page == null ? PAGINA_PADRAO : page;
        int s = size == null ? TAMANHO_PADRAO : size;
        if (p < 0) {
            throw new PaginacaoInvalidaException("page");
        }
        if (s < 1 || s > TAMANHO_MAXIMO) {
            throw new PaginacaoInvalidaException("size");
        }
        if (sort == null || sort.isBlank()) {
            return new PedidoDePagina(p, s, null, null);
        }
        String[] partes = sort.split(",", -1);
        if (partes.length > 2 || !camposPermitidos.contains(partes[0])) {
            throw new PaginacaoInvalidaException("sort");
        }
        Direcao direcao = Direcao.ASC;
        if (partes.length == 2) {
            if (partes[1].equalsIgnoreCase("asc")) {
                direcao = Direcao.ASC;
            } else if (partes[1].equalsIgnoreCase("desc")) {
                direcao = Direcao.DESC;
            } else {
                throw new PaginacaoInvalidaException("sort");
            }
        }
        return new PedidoDePagina(p, s, partes[0], direcao);
    }
}
