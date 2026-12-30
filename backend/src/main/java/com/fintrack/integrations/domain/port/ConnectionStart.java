package com.fintrack.integrations.domain.port;

/** Resposta ao começo da conexão. A referência do provedor e a credencial podem faltar. */
public record ConnectionStart(String providerRef, ConnectionCredential credential, Handoff handoff) {
}
