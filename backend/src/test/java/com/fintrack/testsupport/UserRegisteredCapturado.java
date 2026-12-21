package com.fintrack.testsupport;

import com.fintrack.users.domain.event.UserRegistered;
import com.zaxxer.hikari.HikariDataSource;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import javax.sql.DataSource;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.event.EventListener;

/**
 * Ouvinte de teste de {@link UserRegistered}: guarda cada evento recebido e, NO MOMENTO da entrega, pergunta ao banco
 * por uma conexão própria (fora da transação de quem publicou) se o usuário já está visível. Visível = o evento só saiu
 * depois do commit; invisível = saiu de dentro de uma transação que ainda podia desfazer. O {@code @EventListener} comum
 * (não o transacional) é de propósito: ele recebe o evento onde quer que a produção o publique.
 */
@TestConfiguration(proxyBeanMethods = false)
public class UserRegisteredCapturado {

    /** O que se viu na entrega de um evento. */
    public record Entrega(UserRegistered evento, boolean usuarioVisivelNoBanco) {
    }

    private final List<Entrega> entregas = new CopyOnWriteArrayList<>();
    private final HikariDataSource pool;

    UserRegisteredCapturado(DataSource dataSource) throws SQLException {
        this.pool = dataSource.unwrap(HikariDataSource.class);
    }

    @EventListener
    void aoRegistrar(UserRegistered evento) {
        entregas.add(new Entrega(evento, visivel(evento.userId())));
    }

    private boolean visivel(UUID id) {
        // conexão FORA do pool: quem publica ainda segura a sua, e pedir outra ao mesmo pool travaria com 20 threads
        try (Connection c = DriverManager.getConnection(pool.getJdbcUrl(), pool.getUsername(), pool.getPassword());
                PreparedStatement ps = c.prepareStatement("select count(*) from users where id = ?")) {
            ps.setObject(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getInt(1) == 1;
            }
        } catch (SQLException e) {
            throw new IllegalStateException("não consegui consultar o usuário na entrega do evento", e);
        }
    }

    public List<Entrega> entregas() {
        return List.copyOf(entregas);
    }

    public List<Entrega> entregasDe(UUID usuario) {
        return entregas.stream().filter(e -> e.evento().userId().equals(usuario)).toList();
    }
}
