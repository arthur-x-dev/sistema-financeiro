package exemplo.plantadas.auth.application.port.in;

/** Porta pública de {@code auth}: o que a {@code security} pode consumir (M-0029). */
public interface AuthQuery {

    boolean vale(String token);
}
