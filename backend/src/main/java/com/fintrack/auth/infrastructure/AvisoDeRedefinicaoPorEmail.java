package com.fintrack.auth.infrastructure;

import com.fintrack.auth.application.port.out.AvisoDeRedefinicao;
import com.fintrack.notifications.application.port.in.Email;
import com.fintrack.notifications.application.port.in.NotificationSender;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import org.springframework.context.MessageSource;

/**
 * Manda o link de redefinição por e-mail. O endereço vem da configuração, nunca do pedido: um {@code Host} forjado levaria
 * o token para outro site. O token vai no fragmento, que o navegador não envia ao servidor nem no {@code Referer}.
 */
final class AvisoDeRedefinicaoPorEmail implements AvisoDeRedefinicao {

    private static final String CAMINHO = "/redefinir-senha#token=";
    private static final Locale LOCALE = Locale.forLanguageTag("pt-BR");

    private final NotificationSender correio;
    private final MessageSource mensagens;
    private final String base;

    AvisoDeRedefinicaoPorEmail(NotificationSender correio, MessageSource mensagens, String base) {
        this.correio = correio;
        this.mensagens = mensagens;
        this.base = baseValida(base);
    }

    @Override
    public void enviar(String email, String token) {
        correio.send(new Email(email, mensagens.getMessage("email.redefinicao.assunto", null, LOCALE),
                mensagens.getMessage("email.redefinicao.corpo", new Object[] {base + CAMINHO + token}, LOCALE)));
    }

    private static String baseValida(String texto) {
        if (!serve(texto)) {
            throw new IllegalStateException("FINTRACK_APP_BASE_URL ausente ou invalida: use um endereco http ou https "
                    + "completo, sem query nem fragmento");
        }
        return texto.endsWith("/") ? texto.substring(0, texto.length() - 1) : texto;
    }

    private static boolean serve(String texto) {
        if (texto == null) {
            return false;
        }
        try {
            URI uri = new URI(texto);
            return ("http".equals(uri.getScheme()) || "https".equals(uri.getScheme())) && uri.getHost() != null
                    && uri.getRawQuery() == null && uri.getRawFragment() == null;
        } catch (URISyntaxException e) {
            return false;
        }
    }
}
