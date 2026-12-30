package com.fintrack.accounts.application.port.in;

import com.fintrack.shared.paging.Pagina;
import com.fintrack.shared.paging.PedidoDePagina;

/** As instituições que uma conta pode apontar. */
public interface ListInstitutions {

    Pagina<Institution> list(PedidoDePagina page);
}
