package com.fintrack.auth.application.port.out;

import java.time.Duration;
import java.util.Optional;

/** Limite de pedidos por IP ou por e-mail, conforme a cota. Recusa não gasta nada. */
public interface LimiteDeTaxa {

    /** A chave é o IP ou o e-mail (sem olhar a caixa). Vazio: o pedido passou e foi contado. Presente: foi recusado, e é quanto falta esperar. */
    Optional<Duration> consumir(Cota cota, String chave);
}
