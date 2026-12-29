package com.fintrack.shared.problem;

import java.io.IOException;
import java.io.Writer;
import java.util.concurrent.atomic.AtomicBoolean;
import org.apache.catalina.connector.Request;
import org.apache.catalina.connector.Response;
import org.apache.catalina.valves.ErrorReportValve;
import org.apache.coyote.ActionCode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;

/**
 * Erro que o Tomcat responde sem passar pela aplicação, no lugar da página HTML dele. O {@code instance} é sempre
 * {@code /}: o caminho que o conector recusou não é confiável.
 */
class ValvulaDeErro extends ErrorReportValve {

    private static final Logger LOG = LoggerFactory.getLogger(ValvulaDeErro.class);

    private final JsonMapper json;

    private final FabricaDeProblemas fabrica;

    ValvulaDeErro(JsonMapper json, FabricaDeProblemas fabrica) {
        this.json = json;
        this.fabrica = fabrica;
    }

    @Override
    protected void report(Request request, Response response, Throwable throwable) {
        int status = response.getStatus();
        // setErrorReported antes de escrever: se algo falhar daqui em diante, o corpo sai vazio, nunca o do Tomcat
        if (status < 400 || response.getContentWritten() > 0 || !response.setErrorReported()) {
            return;
        }
        AtomicBoolean podeEscrever = new AtomicBoolean();
        response.getCoyoteResponse().action(ActionCode.IS_IO_ALLOWED, podeEscrever);
        if (!podeEscrever.get()) {
            return;
        }
        try {
            String corpo = ErroForaDoMvc.preparar(json, fabrica, request, response, status, "/");
            Writer escritor = response.getReporter();
            if (escritor != null) {
                escritor.write(corpo);
                response.finishResponse();
            }
        } catch (IOException | RuntimeException e) {
            LOG.error("Falha ao escrever o erro {} do conector", status, e);
        }
    }
}
