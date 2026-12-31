package com.fintrack.integrations.application.port.in;

import com.fintrack.integrations.domain.ConnectionStatus;
import com.fintrack.shared.paging.Pagina;
import com.fintrack.shared.paging.PedidoDePagina;
import java.util.UUID;

/** As conexões de uma pessoa; sem estado, vêm todas. */
public interface ListConnections {

    Pagina<ConnectionView> list(UUID userId, ConnectionStatus status, PedidoDePagina page);
}
