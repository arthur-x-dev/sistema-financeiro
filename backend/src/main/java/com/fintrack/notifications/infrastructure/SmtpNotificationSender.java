package com.fintrack.notifications.infrastructure;

import com.fintrack.notifications.application.port.in.Email;
import com.fintrack.notifications.application.port.in.NotificationSender;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;

/** Envia por SMTP, sempre do mesmo remetente. */
record SmtpNotificationSender(JavaMailSender correio, String remetente) implements NotificationSender {

    @Override
    public void send(Email email) {
        SimpleMailMessage mensagem = new SimpleMailMessage();
        mensagem.setFrom(remetente);
        mensagem.setTo(email.to());
        mensagem.setSubject(email.subject());
        mensagem.setText(email.body());
        correio.send(mensagem);
    }
}
