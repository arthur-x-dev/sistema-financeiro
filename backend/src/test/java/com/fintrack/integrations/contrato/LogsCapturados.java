package com.fintrack.integrations.contrato;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;
import java.util.List;
import java.util.stream.Collectors;
import org.slf4j.LoggerFactory;

/** Tudo o que sai no log, em TRACE, menos o do próprio servidor de mentira. */
public final class LogsCapturados implements AutoCloseable {

    private final Logger raiz = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
    private final Level antes = raiz.getLevel();
    private final ListAppender<ILoggingEvent> eventos = new ListAppender<>();

    public LogsCapturados(Level nivel) {
        eventos.list = new java.util.concurrent.CopyOnWriteArrayList<>();
        eventos.start();
        raiz.setLevel(nivel);
        raiz.addAppender(eventos);
    }

    public String texto() {
        return linhas(Level.TRACE).stream().collect(Collectors.joining("\n"));
    }

    public List<String> linhas(Level minimo) {
        return eventos.list.stream()
                .filter(e -> !e.getLoggerName().toLowerCase(java.util.Locale.ROOT).contains("wiremock"))
                .filter(e -> e.getLevel().isGreaterOrEqual(minimo))
                .map(e -> e.getFormattedMessage() + " " + e.getMDCPropertyMap() + " " + e.getKeyValuePairs() + " "
                        + (e.getThrowableProxy() == null ? "" : ThrowableProxyUtil.asString(e.getThrowableProxy())))
                .toList();
    }

    @Override
    public void close() {
        raiz.detachAppender(eventos);
        raiz.setLevel(antes);
    }
}
