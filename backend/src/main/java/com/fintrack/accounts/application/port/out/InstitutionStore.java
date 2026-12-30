package com.fintrack.accounts.application.port.out;

import com.fintrack.accounts.application.port.in.Institution;
import com.fintrack.shared.paging.Pagina;
import com.fintrack.shared.paging.PedidoDePagina;
import java.util.UUID;

public interface InstitutionStore {

    boolean exists(UUID id);

    Pagina<Institution> list(PedidoDePagina page);
}
