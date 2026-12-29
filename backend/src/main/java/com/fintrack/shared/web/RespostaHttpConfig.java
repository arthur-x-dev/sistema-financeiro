package com.fintrack.shared.web;

import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConverters;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import tools.jackson.core.StreamWriteFeature;

/** Como a resposta sai: o {@code Accept} conferido antes da rota, e o JSON interrompido que não parece inteiro. */
@Configuration(proxyBeanMethods = false)
class RespostaHttpConfig implements WebMvcConfigurer {

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new RecusaDeAccept());
    }

    /** O springdoc traz o Jackson de YAML, e o Spring passa a responder YAML sozinho. A API só fala JSON. */
    @Override
    public void configureMessageConverters(HttpMessageConverters.ServerBuilder builder) {
        builder.configureMessageConvertersList(conversores ->
                conversores.removeIf(c -> c.getSupportedMediaTypes().contains(MediaType.APPLICATION_YAML)));
    }

    /** Por padrão, o Jackson fecha os colchetes ao falhar no meio, e o pedaço já enviado viraria um JSON válido. */
    @Bean
    JsonMapperBuilderCustomizer jsonInterrompidoFicaAberto() {
        return builder -> builder.disable(StreamWriteFeature.AUTO_CLOSE_CONTENT);
    }
}
