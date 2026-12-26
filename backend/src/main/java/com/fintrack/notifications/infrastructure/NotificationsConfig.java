package com.fintrack.notifications.infrastructure;

import com.fintrack.notifications.application.port.in.NotificationSender;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.mail.javamail.JavaMailSender;

/** Fiação do envio. Sem servidor de e-mail a partida FALHA, com o nome da variável de ambiente (em ASCII). */
@Configuration(proxyBeanMethods = false)
@Profile("!openapi")
class NotificationsConfig {

    @Bean
    NotificationSender notificationSender(ObjectProvider<JavaMailSender> correio,
            @Value("${spring.mail.host:}") String servidor, @Value("${fintrack.mail.from}") String remetente) {
        if (servidor.isBlank()) {
            throw new IllegalStateException("SPRING_MAIL_HOST nao pode ficar em branco");
        }
        return new SmtpNotificationSender(correio.getObject(), remetente);
    }
}
