package com.fintrack.users.application.port.in;

/** Apaga de vez as contas cuja carência acabou. */
public interface PurgeDeletedAccounts {

    void purge();
}
