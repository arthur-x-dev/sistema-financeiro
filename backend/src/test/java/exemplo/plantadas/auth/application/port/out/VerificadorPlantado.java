package exemplo.plantadas.auth.application.port.out;

/** Porta de saída de {@code auth}: a {@code security} não pode tocar (M-0029). */
public interface VerificadorPlantado {

    boolean verifica(String token);
}
