package com.fintrack.security;

import com.fintrack.testsupport.E2ETest;
import org.springframework.test.context.ActiveProfiles;

/** O contrato de {@link CorsFechadoContrato} com a configuração de {@code dev} também (ADR-0003, tabela «Onde nasce»). */
@E2ETest
@ActiveProfiles({"test", "dev"})
class CorsFechadoEmDevE2E extends CorsFechadoContrato {
}
