package com.fintrack.testsupport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.rabbitmq.client.Channel;
import com.rabbitmq.client.ConnectionFactory;
import com.rabbitmq.client.GetResponse;
import eu.rekawek.toxiproxy.Proxy;
import eu.rekawek.toxiproxy.ToxiproxyClient;
import eu.rekawek.toxiproxy.model.ToxicDirection;
import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.toxiproxy.ToxiproxyContainer;

/**
 * Verificação de compatibilidade das linhas de módulos do Testcontainers (ADR-0002 seção 10): RabbitMQ (publica
 * e consome) e Toxiproxy (injeta latência entre o cliente JDBC e o Postgres e remove). É o molde da B10.
 */
@Tag("resiliencia")
class ContainersCompatIT {

    @Test
    void deve_publicar_e_consumir_uma_mensagem_quando_fala_com_o_rabbitmq_do_testcontainers() throws Exception {
        // dado
        ConnectionFactory fabrica = new ConnectionFactory();
        fabrica.setHost(Containers.rabbitmq().getHost());
        fabrica.setPort(Containers.rabbitmq().getAmqpPort());
        fabrica.setUsername(Containers.rabbitmq().getAdminUsername());
        fabrica.setPassword(Containers.rabbitmq().getAdminPassword());

        try (com.rabbitmq.client.Connection conexao = fabrica.newConnection(); Channel canal = conexao.createChannel()) {
            canal.queueDeclare("test.compat", false, false, true, null);

            // quando
            canal.basicPublish("", "test.compat", null, "test-mensagem".getBytes(StandardCharsets.UTF_8));

            // então
            AtomicReference<GetResponse> recebida = new AtomicReference<>();
            Awaits.PADRAO.until(() -> {
                recebida.set(canal.basicGet("test.compat", true));
                return recebida.get() != null;
            });
            assertThat(new String(recebida.get().getBody(), StandardCharsets.UTF_8)).isEqualTo("test-mensagem");
        }
    }

    @Test
    void deve_atrasar_e_depois_recuperar_a_consulta_quando_o_toxiproxy_injeta_e_remove_latencia() throws Exception {
        try (Network rede = Network.newNetwork();
                PostgreSQLContainer pg = new PostgreSQLContainer(Imagens.postgres())
                        .withNetwork(rede).withNetworkAliases("pg");
                ToxiproxyContainer toxi = new ToxiproxyContainer(Imagens.toxiproxy())
                        .withNetwork(rede).withExposedPorts(8474, 8666)
                        .waitingFor(Wait.forHttp("/version").forPort(8474))) {
            pg.start();
            toxi.start();
            ToxiproxyClient cliente = new ToxiproxyClient(toxi.getHost(), toxi.getControlPort());
            Proxy proxy = cliente.createProxy("pg", "0.0.0.0:8666", "pg:5432");
            String url = "jdbc:postgresql://" + toxi.getHost() + ":" + toxi.getMappedPort(8666) + "/" + pg.getDatabaseName();
            Properties props = new Properties();
            props.setProperty("user", pg.getUsername());
            props.setProperty("password", pg.getPassword());
            props.setProperty("socketTimeout", "1");

            // quando: sem toxina
            assertThat(selectUm(url, props)).isEqualTo(1);

            // quando: com 3 s de latência e socketTimeout de 1 s
            proxy.toxics().latency("lenta", ToxicDirection.DOWNSTREAM, 3_000);
            assertThatThrownBy(() -> selectUm(url, props)).isInstanceOf(SQLException.class);

            // quando: toxina removida
            proxy.toxics().get("lenta").remove();
            assertThat(selectUm(url, props)).isEqualTo(1);
        }
    }

    private static int selectUm(String url, Properties props) throws SQLException {
        try (java.sql.Connection c = DriverManager.getConnection(url, props);
                ResultSet rs = c.createStatement().executeQuery("select 1")) {
            rs.next();
            return rs.getInt(1);
        }
    }
}
