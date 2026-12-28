package com.fintrack.users.application.port.in;

import java.util.UUID;

/** Lê um export do próprio usuário; o de outro, o vencido e o inexistente são o mesmo «não encontrado». */
public interface FindDataExport {

    DataExport find(UUID usuario, UUID id);
}
