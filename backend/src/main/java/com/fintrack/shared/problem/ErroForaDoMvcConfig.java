package com.fintrack.shared.problem;

import java.util.Map;
import org.apache.catalina.core.StandardHost;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.handler.SimpleUrlHandlerMapping;
import tools.jackson.databind.json.JsonMapper;

/**
 * Os dois caminhos de erro que não passam pelo {@code ManipuladorDeProblemas}: o despacho de erro do contêiner e o que
 * o Tomcat responde sozinho.
 */
@Configuration(proxyBeanMethods = false)
class ErroForaDoMvcConfig {

    @Bean
    ControladorDeErro controladorDeErro(JsonMapper json, FabricaDeProblemas fabrica) {
        return new ControladorDeErro(json, fabrica);
    }

    // antes dos recursos estáticos, que mapeiam /**
    @Bean
    HandlerMapping rotaDeErro(ControladorDeErro controlador) {
        return new SimpleUrlHandlerMapping(Map.of("/error", controlador), 1);
    }

    // por último: a válvula mais interna do pipeline é a primeira a responder, antes da que o Spring Boot acrescenta
    @Bean
    @Order(Ordered.LOWEST_PRECEDENCE)
    WebServerFactoryCustomizer<TomcatServletWebServerFactory> valvulaDeErro(JsonMapper json,
            FabricaDeProblemas fabrica) {
        return servidor -> servidor.addContextCustomizers(contexto -> {
            StandardHost host = (StandardHost) contexto.getParent();
            // sem isto o host acrescenta a válvula padrão na partida, por dentro desta
            host.setErrorReportValveClass(ValvulaDeErro.class.getName());
            host.getPipeline().addValve(new ValvulaDeErro(json, fabrica));
        });
    }
}
