package com.fintrack.integrations.infrastructure.aggregator.simulado;

import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.integrations.contrato.AgregadorDeTeste;
import com.fintrack.integrations.domain.ConnectionStatus;
import com.fintrack.integrations.domain.port.BankConnector;
import com.fintrack.integrations.domain.port.ConnectionAccess;
import com.fintrack.integrations.domain.port.ConnectionRequest;
import com.fintrack.integrations.domain.port.ConnectionStart;
import com.fintrack.integrations.domain.port.ExternalAccount;
import com.fintrack.integrations.domain.port.ExternalTransaction;
import com.fintrack.integrations.domain.port.TransactionPage;
import com.fintrack.testsupport.TestClock;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

/**
 * Os stubs que o serviço do compose vai montar (M-0063), servidos como estão: o conector percorre a demonstração
 * inteira contra eles (docs/integrations.md, seção 7).
 */
@Tag("contrato")
class StubsDaDemonstracaoTest {

    @RegisterExtension
    static WireMockExtension servidor = WireMockExtension.newInstance()
            .options(wireMockConfig().dynamicPort().usingFilesUnderClasspath("wiremock/aggregator"))
            .resetOnEachTest(false)
            .build();

    @Test
    void deve_percorrer_a_demonstracao_com_os_stubs_da_pasta() {
        // prova: teste e demonstração não divergem · mata: stub ou adaptador fora do contrato um do outro
        var variaveis = AgregadorDeTeste.variaveis("simulado", servidor.baseUrl());
        try (var contexto = AgregadorDeTeste.abrir(variaveis, new TestClock())) {
            BankConnector conector = contexto.getBean(BankConnector.class);
            UUID nossa = UUID.randomUUID();
            URI volta = URI.create("http://localhost:8088/conexoes");

            ConnectionStart inicio = conector.startConnection(new ConnectionRequest(nossa, null, volta));
            assertThat(inicio.providerRef()).isEqualTo("sim-" + nossa);
            assertThat(inicio.handoff().url()).isEqualTo(volta);
            assertThat(inicio.credential().value()).startsWith("exemplo-");
            ConnectionAccess acesso = new ConnectionAccess(inicio.providerRef(), inicio.credential());

            assertThat(conector.fetchStatus(acesso).status()).isEqualTo(ConnectionStatus.ACTIVE);
            List<ExternalAccount> contas = conector.fetchAccounts(acesso);
            assertThat(contas).extracting(ExternalAccount::type)
                    .contains(ExternalAccount.Type.CHECKING, ExternalAccount.Type.CREDIT_CARD);

            TransactionPage primeira =
                    conector.fetchTransactions(acesso, Instant.parse("2025-01-01T00:00:00Z"), null);
            assertThat(primeira.next()).isNotNull();
            TransactionPage segunda =
                    conector.fetchTransactions(acesso, Instant.parse("2025-01-01T00:00:00Z"), primeira.next());
            assertThat(segunda.next()).isNull();
            assertThat(primeira.skipped() + segunda.skipped()).isZero();
            List<ExternalTransaction> todas = new ArrayList<>(primeira.items());
            todas.addAll(segunda.items());
            assertThat(todas).extracting(ExternalTransaction::externalId).doesNotHaveDuplicates().hasSize(4);
            assertThat(todas).extracting(ExternalTransaction::externalAccountId)
                    .isSubsetOf(contas.stream().map(ExternalAccount::externalId).toList());
            assertThat(todas).allSatisfy(t -> assertThat(t.bookedAt()).isBefore(Instant.parse("2026-01-01T00:00:00Z")));

            conector.revoke(acesso);
        }
    }
}
