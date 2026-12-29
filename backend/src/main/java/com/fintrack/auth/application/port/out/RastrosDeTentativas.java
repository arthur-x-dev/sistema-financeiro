package com.fintrack.auth.application.port.out;

/** As contagens de tentativas guardadas por e-mail. */
public interface RastrosDeTentativas {

    /** Apaga as do e-mail; se não conseguir, falha, para o expurgo ser repetido. */
    void esquecer(String email);
}
