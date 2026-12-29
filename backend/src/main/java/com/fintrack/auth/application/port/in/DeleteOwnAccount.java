package com.fintrack.auth.application.port.in;

/** Exclui a própria conta, conferida a senha atual, e tira dela todo o acesso. */
public interface DeleteOwnAccount {

    void delete(DeleteOwnAccountCommand comando);
}
