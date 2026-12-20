package exemplo.plantadas.accounts.infrastructure;

import java.util.UUID;
import org.springframework.data.repository.Repository;

/** Pelo tipo: estende o Repository do Spring Data, sem o nome entregar. */
public interface ContaSpringData extends Repository<EntidadeConta, UUID> {
}
