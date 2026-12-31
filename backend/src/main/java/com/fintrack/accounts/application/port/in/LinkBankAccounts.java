package com.fintrack.accounts.application.port.in;

import java.util.Map;
import java.util.UUID;

/** Cria ou adota a conta local de cada conta que vem de uma conexão bancária, e grava nela o saldo do banco. */
public interface LinkBankAccounts {

    /**
     * Devolve o id local de cada id externo. Fica fora do mapa a conta que a pessoa excluiu: ela não renasce, e o que
     * vier para ela é de ignorar. Repetir a entrega não duplica.
     */
    Map<String, UUID> link(LinkBankAccountsCommand command);
}
