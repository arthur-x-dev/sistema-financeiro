package com.fintrack.auth.application.port.out;

import java.time.Duration;
import java.util.Optional;

/** Limite de pedidos por IP. Recusa não gasta nada. */
public interface LimiteDeTaxa {

    /** Vazio: o pedido passou e foi contado. Presente: foi recusado, e é quanto falta esperar. */
    Optional<Duration> consumir(Cota cota, String ip);
}
