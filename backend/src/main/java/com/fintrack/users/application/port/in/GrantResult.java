package com.fintrack.users.application.port.in;

/** O consentimento vigente depois do pedido e se ele nasceu agora. */
public record GrantResult(ConsentState consent, boolean created) {
}
