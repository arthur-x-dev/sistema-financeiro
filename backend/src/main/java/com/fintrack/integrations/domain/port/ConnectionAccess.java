package com.fintrack.integrations.domain.port;

/** O que as consultas levam: a referência no provedor e a credencial já aberta. */
public record ConnectionAccess(String providerRef, ConnectionCredential credential) {
}
