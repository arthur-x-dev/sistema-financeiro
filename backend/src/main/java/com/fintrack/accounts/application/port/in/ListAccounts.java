package com.fintrack.accounts.application.port.in;

import com.fintrack.accounts.domain.AccountType;
import com.fintrack.shared.paging.Pagina;
import com.fintrack.shared.paging.PedidoDePagina;
import java.util.UUID;

/** As contas não excluídas de uma pessoa; {@code type} nulo não filtra. */
public interface ListAccounts {

    Pagina<AccountView> list(UUID userId, AccountType type, PedidoDePagina page);
}
