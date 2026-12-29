package com.fintrack.auth.application.port.in;

import com.fintrack.users.application.port.in.DataExport;

/** Pede a exportação dos próprios dados, conferida a senha atual. */
public interface RequestOwnDataExport {

    DataExport request(RequestOwnDataExportCommand comando);
}
