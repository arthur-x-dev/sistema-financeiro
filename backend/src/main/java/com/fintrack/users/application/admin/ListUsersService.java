package com.fintrack.users.application.admin;

import com.fintrack.shared.audit.EventoDeAuditoria;
import com.fintrack.shared.audit.TrilhaDeAuditoria;
import com.fintrack.shared.paging.Pagina;
import com.fintrack.shared.paging.PedidoDePagina;
import com.fintrack.users.application.port.in.ListUsers;
import com.fintrack.users.application.port.out.UserDirectory;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * A listagem administrativa. A trilha é gravada depois de ler e antes de devolver: se ela falhar, a lista não sai. Dela
 * não consta o texto buscado nem quem apareceu.
 */
public final class ListUsersService implements ListUsers {

    static final String ACAO = "ADMIN_USERS_LISTED";
    static final String TIPO_DA_ENTIDADE = "user";

    private final UserDirectory contas;
    private final TrilhaDeAuditoria trilha;

    public ListUsersService(UserDirectory contas, TrilhaDeAuditoria trilha) {
        this.contas = Objects.requireNonNull(contas);
        this.trilha = Objects.requireNonNull(trilha);
    }

    @Override
    public Pagina<User> list(Query consulta) {
        List<User> pagina = contas.find(consulta.search(), consulta.status(), consulta.page());
        long total = contas.count(consulta.search(), consulta.status());
        trilha.registrar(new EventoDeAuditoria(consulta.actor(), ACAO, TIPO_DA_ENTIDADE, null, consulta.ip(),
                detalhes(consulta, pagina.size())));
        return Pagina.de(pagina, consulta.page(), total);
    }

    private static Map<String, Object> detalhes(Query consulta, int resultados) {
        PedidoDePagina pedido = consulta.page();
        Map<String, Object> detalhes = new LinkedHashMap<>();
        detalhes.put("page", pedido.page());
        detalhes.put("size", pedido.size());
        detalhes.put("sort", pedido.campo() + "," + pedido.direcao().name().toLowerCase(Locale.ROOT));
        if (consulta.status() != null) {
            detalhes.put("status", consulta.status().name());
        }
        detalhes.put("search", consulta.search() != null);
        detalhes.put("results", resultados);
        return detalhes;
    }
}
