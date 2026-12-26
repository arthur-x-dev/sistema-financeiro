package com.fintrack.notifications.application.port.in;

/** Porta pública de envio. Por enquanto só e-mail, sem tabela nem regra: a Fase 4 a amplia. */
public interface NotificationSender {

    /** Entrega ao servidor de e-mail, na thread de quem chama; a falha sobe como exceção não verificada. */
    void send(Email email);
}
