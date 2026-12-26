package exemplo.plantadas.accounts.application;

import exemplo.plantadas.security.SegurancaUsaOutroModulo;

/** Violação plantada da R13b: módulo dependendo de {@code security}. */
public class ModuloUsaSeguranca {

    public SegurancaUsaOutroModulo seguranca(SegurancaUsaOutroModulo outra) {
        return outra;
    }
}
