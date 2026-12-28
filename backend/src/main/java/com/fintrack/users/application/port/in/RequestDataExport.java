package com.fintrack.users.application.port.in;

/** Pede a exportação; havendo um pedido pendente, devolve-o. */
public interface RequestDataExport {

    DataExport request(RequestDataExportCommand comando);
}
