package com.fintrack.integrations.domain.statement;

import com.fintrack.integrations.domain.port.InvalidPayloadException;

/** Lê os bytes de um extrato. Os bytes vêm de fora: são entrada hostil. */
public interface StatementParser {

    /** Se o conteúdo é do formato deste leitor. */
    boolean recognizes(byte[] content);

    /**
     * Erro de linha não derruba o arquivo.
     *
     * @throws InvalidPayloadException quando o arquivo não pode ser lido por inteiro
     */
    Statement parse(byte[] content, StatementContext context);
}
