package com.fintrack.testsupport;

import eu.rekawek.toxiproxy.Proxy;
import eu.rekawek.toxiproxy.ToxiproxyClient;
import java.io.IOException;
import org.testcontainers.containers.Network;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.toxiproxy.ToxiproxyContainer;

/**
 * Um Postgres só deste uso atrás de um Toxiproxy (ADR-0002 B10), para derrubar e devolver o banco sem mexer no
 * singleton de {@link Containers}. Singleton por JVM.
 */
public final class PostgresAtrasDoProxy {

    private static final int PORTA = 8666;
    private static final Network REDE = Network.newNetwork();
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(Imagens.postgres())
            .withNetwork(REDE).withNetworkAliases("postgres-do-proxy");
    private static final ToxiproxyContainer TOXIPROXY = new ToxiproxyContainer(Imagens.toxiproxy()).withNetwork(REDE);
    private static final Proxy PROXY;

    static {
        POSTGRES.start();
        TOXIPROXY.start();
        try {
            PROXY = new ToxiproxyClient(TOXIPROXY.getHost(), TOXIPROXY.getControlPort())
                    .createProxy("postgres", "0.0.0.0:" + PORTA, "postgres-do-proxy:5432");
        } catch (IOException e) {
            throw new IllegalStateException("nao consegui criar o proxy do Postgres", e);
        }
    }

    private PostgresAtrasDoProxy() {
    }

    public static String url() {
        return "jdbc:postgresql://" + TOXIPROXY.getHost() + ":" + TOXIPROXY.getMappedPort(PORTA) + "/"
                + POSTGRES.getDatabaseName();
    }

    public static String usuario() {
        return POSTGRES.getUsername();
    }

    public static String senha() {
        return POSTGRES.getPassword();
    }

    /** Conexões derrubadas e recusadas. */
    public static void derrubar() {
        agir(PROXY::disable);
    }

    public static void devolver() {
        agir(PROXY::enable);
    }

    private interface Acao {
        void rodar() throws IOException;
    }

    private static void agir(Acao acao) {
        try {
            acao.rodar();
        } catch (IOException e) {
            throw new IllegalStateException("nao consegui mexer no proxy do Postgres", e);
        }
    }
}
