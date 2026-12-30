package com.fintrack.testsupport;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import javax.sql.DataSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DelegatingDataSource;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Conta os comandos SQL de um pedido no {@code DataSource} (B18, ADR-0002, notas de 2026-12-29). Um comando é uma
 * execução de {@code Statement}. A contagem liga no {@code preHandle} e desliga no {@code afterCompletion}, só na
 * thread do pedido: o que a cadeia de segurança consulta antes do {@code DispatcherServlet} fica de fora, e entra o
 * que o controller e a listagem consultarem. {@link #extras(int)} faz o próprio pedido executar comandos a mais, para
 * provar que o contador os vê.
 */
@TestConfiguration(proxyBeanMethods = false)
public class ContadorDeSql {

    private final ThreadLocal<int[]> janela = new ThreadLocal<>();
    private final BlockingQueue<Integer> contados = new LinkedBlockingQueue<>();
    private final AtomicLong todos = new AtomicLong();
    private final AtomicInteger extras = new AtomicInteger();

    /** Comandos a mais em cada pedido seguinte. */
    public void extras(int quantos) {
        extras.set(quantos);
    }

    /** Tudo o que o {@code DataSource} executou até agora, dentro e fora das janelas, em qualquer thread. */
    public long total() {
        return todos.get();
    }

    /** Esquece as janelas de pedidos anteriores. */
    public void zerar() {
        contados.clear();
    }

    /** Os comandos do próximo pedido que terminou; a resposta pode chegar ao cliente antes do fim da janela. */
    public int doPedido() throws InterruptedException {
        Integer contado = contados.poll(10, TimeUnit.SECONDS);
        if (contado == null) {
            throw new AssertionError("nenhum pedido passou pelo interceptor");
        }
        return contado;
    }

    private void contar() {
        todos.incrementAndGet();
        int[] atual = janela.get();
        if (atual != null) {
            atual[0]++;
        }
    }

    @Bean
    static BeanPostProcessor contaNoDataSource(ObjectProvider<ContadorDeSql> contador) {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(Object bean, String nome) {
                return bean instanceof DataSource fonte ? new Contado(fonte, contador) : bean;
            }
        };
    }

    @Bean
    WebMvcConfigurer janelaDoPedido(ObjectProvider<JdbcTemplate> jdbc) {
        HandlerInterceptor interceptor = new HandlerInterceptor() {
            @Override
            public boolean preHandle(HttpServletRequest pedido, HttpServletResponse resposta, Object alvo) {
                janela.set(new int[1]);
                for (int i = 0; i < extras.get(); i++) {
                    jdbc.getObject().queryForObject("select 1", Integer.class);
                }
                return true;
            }

            @Override
            public void afterCompletion(HttpServletRequest pedido, HttpServletResponse resposta, Object alvo,
                    Exception erro) {
                int[] atual = janela.get();
                janela.remove();
                if (atual != null) {
                    contados.add(atual[0]);
                }
            }
        };
        return new WebMvcConfigurer() {
            @Override
            public void addInterceptors(InterceptorRegistry registro) {
                registro.addInterceptor(interceptor);
            }
        };
    }

    /** O pool de verdade por trás, com cada {@code execute*} contado. */
    private static final class Contado extends DelegatingDataSource implements AutoCloseable {

        private final ObjectProvider<ContadorDeSql> contador;

        private Contado(DataSource fonte, ObjectProvider<ContadorDeSql> contador) {
            super(fonte);
            this.contador = contador;
        }

        @Override
        public Connection getConnection() throws SQLException {
            return envolver(Connection.class, super.getConnection());
        }

        @Override
        public Connection getConnection(String usuario, String senha) throws SQLException {
            return envolver(Connection.class, super.getConnection(usuario, senha));
        }

        @Override
        public void close() throws Exception {
            if (getTargetDataSource() instanceof AutoCloseable fechavel) {
                fechavel.close();
            }
        }

        private <T> T envolver(Class<T> tipo, T alvo) {
            InvocationHandler chamada = (proxy, metodo, args) -> {
                if (metodo.getDeclaringClass() == Object.class && metodo.getName().equals("equals")) {
                    return proxy == args[0];
                }
                if (alvo instanceof Statement && metodo.getName().startsWith("execute")) {
                    contador.getObject().contar();
                }
                Object retorno;
                try {
                    retorno = metodo.invoke(alvo, args);
                } catch (InvocationTargetException e) {
                    throw e.getCause();
                }
                Class<?> declarado = metodo.getReturnType();
                return retorno instanceof Statement comando && declarado.isInterface()
                        ? envolverComo(declarado, comando) : retorno;
            };
            return tipo.cast(Proxy.newProxyInstance(tipo.getClassLoader(), new Class<?>[] {tipo}, chamada));
        }

        private <T> Object envolverComo(Class<T> tipo, Object alvo) {
            return envolver(tipo, tipo.cast(alvo));
        }
    }
}
