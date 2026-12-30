package com.fintrack.integrations.application.port.in;

import com.fintrack.integrations.domain.ProviderId;
import java.util.List;

/** Os agregadores ligados; vazio sem agregador. */
public interface ListProviders {

    List<ProviderId> providers();
}
