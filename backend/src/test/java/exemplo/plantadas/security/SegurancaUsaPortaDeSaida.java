package exemplo.plantadas.security;

import exemplo.plantadas.auth.application.port.out.VerificadorPlantado;

/** Violação plantada da R13a: passa por cima da porta de entrada de {@code auth}. */
public class SegurancaUsaPortaDeSaida {

    public boolean confere(VerificadorPlantado verificador) {
        return verificador.verifica("test");
    }
}
