package com.fintrack.testsupport;

import com.fintrack.users.domain.event.ConsentRevoked;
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
 * Ouvinte de teste de {@link ConsentRevoked}, como o {@link UserRegisteredCapturado}: no momento da entrega, pergunta por
 * uma conexão própria se a revogação já está visível, o que só acontece depois do commit.
 */
@TestConfiguration(proxyBeanMethods = false)
public class ConsentRevokedCapturado {

    public record Entrega(ConsentRevoked evento, boolean revogacaoVisivelNoBanco) {
    }

    private final List<Entrega> entregas = new CopyOnWriteArrayList<>();
    private final HikariDataSource pool;

    ConsentRevokedCapturado(DataSource dataSource) throws SQLException {
        this.pool = dataSource.unwrap(HikariDataSource.class);
    }

    @EventListener
    void aoRevogar(ConsentRevoked evento) {
        entregas.add(new Entrega(evento, visivel(evento)));
    }

    private boolean visivel(ConsentRevoked evento) {
        try (Connection c = DriverManager.getConnection(pool.getJdbcUrl(), pool.getUsername(), pool.getPassword());
                PreparedStatement ps = c.prepareStatement("select count(*) from consents where user_id = ? "
                        + "and purpose = ? and revoked_at is not null")) {
            ps.setObject(1, evento.userId());
            ps.setString(2, evento.purpose());
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getInt(1) >= 1;
            }
        } catch (SQLException e) {
            throw new IllegalStateException("não consegui consultar a revogação na entrega do evento", e);
        }
    }

    public List<Entrega> entregasDe(UUID usuario) {
        return entregas.stream().filter(e -> e.evento().userId().equals(usuario)).toList();
    }
}
