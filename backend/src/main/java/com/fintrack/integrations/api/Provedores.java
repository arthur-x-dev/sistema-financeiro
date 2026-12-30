package com.fintrack.integrations.api;

/** O que a API diz de um provedor a partir do id dele. */
final class Provedores {

    private static final String SIMULADO = "simulado";

    private Provedores() {
    }

    static boolean simulado(String id) {
        return SIMULADO.equals(id);
    }
}
