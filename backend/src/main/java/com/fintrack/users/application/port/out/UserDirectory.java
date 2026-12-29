package com.fintrack.users.application.port.out;

import com.fintrack.shared.paging.PedidoDePagina;
import com.fintrack.users.application.port.in.ListUsers;
import java.util.List;

/**
 * Leitura de todas as contas. {@code search} é texto literal, procurado no e-mail e no nome sem olhar a caixa;
 * {@code search} e {@code status} nulos não filtram.
 */
public interface UserDirectory {

    List<ListUsers.User> find(String search, ListUsers.Status status, PedidoDePagina page);

    long count(String search, ListUsers.Status status);
}
