package com.fintrack.testsupport;

import java.util.Map;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.test.context.DynamicPropertyRegistry;

/**
 * Aponta um contexto Spring para um BANCO NOVO E VAZIO (dentro do Postgres singleton), com Redis e RabbitMQ dos
 * singletons. Para testes que precisam de {@code users} vazia (o primeiro cadastro vira {@code ADMIN} só com o banco
 * vazio). Não é {@code @IntegrationTest} porque o {@code @ServiceConnection} dele sobrescreveria o datasource.
 */
public final class BancoProprio {

    private BancoProprio() {
    }

    /** Cria o banco e registra {@code spring.datasource.*} (e Redis/RabbitMQ) apontando para ele; devolve o acesso do dono. */
    public static PGSimpleDataSource registrar(DynamicPropertyRegistry registro) {
        PGSimpleDataSource banco = BancoDescartavel.vazio();
        Map<String, Object> padrao = Containers.propriedadesDeConexao();
        padrao.forEach((chave, valor) -> {
            if (!chave.equals("spring.datasource.url")) {
                registro.add(chave, () -> valor);
            }
        });
        registro.add("spring.datasource.url", banco::getUrl);
        return banco;
    }
}
