package com.fintrack.accounts.infrastructure;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;

import com.fintrack.accounts.application.port.out.AccountStore;
import com.fintrack.users.domain.event.AccountPurging;
import java.lang.reflect.Constructor;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * M-0065: {@code accounts.bank_connection_id} é chave estrangeira, então as contas saem antes das conexões. M-0068: os
 * avisos apontam a conexão, e saem antes dela.
 */
class OrdemDoExpurgoTest {

    @Test
    @SuppressWarnings("unchecked")
    void deve_apagar_as_contas_antes_das_conexoes_qualquer_que_seja_a_ordem_de_registro() throws Exception {
        // prova: a ordem é declarada, e não a do registro dos beans · mata: ouvinte de accounts sem @Order; conexões
        // apagadas antes dos avisos
        AccountStore contas = mock(AccountStore.class);
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        Class<Object> tipo = (Class<Object>) Class.forName(
                "com.fintrack.integrations.infrastructure.connections.ExpurgoDasConexoes");
        Constructor<Object> construtor = tipo.getDeclaredConstructor(JdbcTemplate.class);
        construtor.setAccessible(true);
        Object conexoes = construtor.newInstance(jdbc);
        UUID dono = UUID.randomUUID();

        try (AnnotationConfigApplicationContext contexto = new AnnotationConfigApplicationContext()) {
            // as conexões primeiro: sem ordem declarada, este é o ouvinte que rodaria antes
            contexto.registerBean(tipo, () -> conexoes);
            contexto.registerBean(ExpurgoDasContas.class, () -> new ExpurgoDasContas(contas));
            contexto.refresh();
            contexto.publishEvent(new AccountPurging(dono, null));
        }

        InOrder ordem = inOrder(contas, jdbc);
        ordem.verify(contas).purge(dono);
        ordem.verify(jdbc).update(startsWith("delete from webhook_events "), any(Object.class));
        ordem.verify(jdbc).update(startsWith("delete from bank_connections "), any(Object.class));
    }
}
