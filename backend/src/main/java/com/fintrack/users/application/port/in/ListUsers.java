package com.fintrack.users.application.port.in;

import com.fintrack.shared.paging.Pagina;
import com.fintrack.shared.paging.PedidoDePagina;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** A página de todas as contas, para a administração; cada consulta atendida fica na trilha. */
public interface ListUsers {

    Pagina<User> list(Query consulta);

    /** A situação da conta. */
    enum Status { ACTIVE, LOCKED, PENDING_DELETION }

    /**
     * {@code search} e {@code status} nulos não filtram; {@code page} vem com o campo e a direção já preenchidos. O texto
     * buscado costuma ser nome ou e-mail de alguém e fica fora do {@code toString()}.
     */
    record Query(UUID actor, PedidoDePagina page, String search, Status status, String ip) {

        @Override
        public String toString() {
            return "Query[actor=" + actor + "]";
        }
    }

    /** Uma conta; e-mail e nome ficam fora do {@code toString()}. */
    record User(UUID id, String email, String displayName, List<String> roles, Status status, Instant createdAt) {

        public User {
            roles = List.copyOf(roles);
        }

        @Override
        public String toString() {
            return "User[id=" + id + "]";
        }
    }
}
