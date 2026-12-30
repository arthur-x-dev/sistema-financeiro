package com.fintrack.integrations.domain.port;

import java.net.URI;
import java.util.UUID;

/** Pedido de conexão: o nosso id, a instituição (opcional) e o endereço de volta. Nada da pessoa. */
public record ConnectionRequest(UUID connectionId, UUID institutionId, URI returnUrl) {
}
