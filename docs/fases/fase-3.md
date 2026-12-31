# Fase 3, backend — decomposição em fichas candidatas

- **Status:** **aprovada pelo Arthur em 2026-12-30**, com as nove decisões da seção 6 pela recomendada (D1 a D9). As notas de D1 e D2
  estão no ADR-0001, a de D3 nele e no ADR-0002, e o contrato simulado, em [`docs/integrations.md`](../integrations.md). Os ids vão
  da M-0059 à M-0074; as migrations, da V17 à V22: a V15 é da M-0057, e a V16, da M-0056.
- **Alcance:** só o backend de `integrations`: conector bancário, webhook, sincronização, mensageria e importação de arquivo. As
  telas estão na seção 7.
- **Já decidido em 2026-12-29:** o agregador é simulado, pronto para ser trocado, com guia de como implementar o real. A Q1 segue
  aberta e não trava a fase. A persistência é `JdbcTemplate`.
- **Fontes:** [ADR-0001](../adr/0001-fintrack-stack-e-arquitetura.md) (seções 2, 3, 5 e 7; Q1, Q7, Q12),
  [ADR-0002](../adr/0002-estrategia-de-testes.md) (B6, B9 a B14, 4.1 a 4.5), [ADR-0004](../adr/0004-catalogo-de-codigos-de-erro-do-problemdetail.md),
  [Fase 2](fase-2.md), [pedido](../references/pedido-fintrack.md), [security.md](../security.md),
  [armadilhas](../references/armadilhas-de-rota-e-contrato.md), `TODO.md` e o código. Nada foi executado: o que segue vem de
  leitura. Conferido em 2026-12-30 contra as fichas M-0052 a M-0057. A M-0056 e a M-0057 ainda estão abertas, e o que
  depende delas pode mudar até fecharem.

## 1. Objetivo e critério de pronto

**Objetivo:** a pessoa conecta um banco (simulado) ou envia um extrato, e as transações aparecem uma vez só, categorizadas, com o
saldo certo. Trocar o simulado por um agregador real mexe num pacote, na configuração e nos testes desse pacote.

| # | Comando | Passa quando |
|---|---|---|
| C1 | `task test:e2e` | E2E 3 (conectar → webhook → transação aparece), E2E 4 (webhook repetido e assinatura inválida) e E2E 7 (OFX com duplicatas); matriz completa; B não vê conexão nem importação de A |
| C2 | `task test:it` | suíte de contrato do conector (B6), mensageria (B8), corridas (B9), falhas injetadas (B10), LGPD com as tabelas novas (B16) e `MigracaoSobreDadosIT` |
| C3 | `task test` | cifra (B13), assinatura, leitores com entrada hostil, estados da conexão, fronteira do conector no ArchUnit e guia conferido |
| C4 | `task cover` e `task mutation` | ≥ 85% de linhas e 75% de ramos no geral; ≥ 70% de mutantes mortos, com `integrations`, `shared.outbox`, `shared.messaging` e `shared.text` no alcance |
| C5 | `task smoke` | com o simulado ligado: conectar → webhook assinado → transação e saldo, contra o compose |
| C6 | `task api:check`, `task lint`, `task scan` | snapshot igual, 0 violação, nenhum HIGH ou CRITICAL corrigível nas dependências novas |
| C7 | CI | E0 a E3 verdes em cada PR |

O alerta do fim do E2E 3 depende de `notifications`, que é da Fase 4 (D3).

### Regras que todo prompt desta fase leva

Todo prompt leva **o bloco inteiro** de [`subagent-checklist.md`](../references/subagent-checklist.md), as dez regras da seção 1 da
[Fase 2](fase-2.md) e estas:

1. Nada sobre a API de um agregador real sai de memória. O que depender dele é «a confirmar na documentação do provedor».
2. Só o pacote do adaptador conhece rota, campo, cabeçalho, código de erro ou id de instituição do provedor.
3. O webhook **avisa**, e quem traz dado é a consulta ao provedor. Nenhuma transação nasce do corpo do webhook.
4. Nenhuma chamada HTTP dentro de transação de banco.
5. Mensagem, `outbox_events` e log levam ids, nunca valor, descrição, credencial ou corpo de resposta.
6. Quem consome mensagem aceita recebê-la duas vezes e fora de ordem.
7. `integrations` usa os outros módulos só por `application.port.in`. Nenhum módulo depende de `integrations`.
8. Teste nenhum chama provedor real (ADR-0001).

## 2. O que já existe e o que falta

| Assunto | Estado no código | Efeito na fase |
|---|---|---|
| Módulo `integrations` | Não existe em `src/main`; só amostras de teste do ArchUnit | Nasce na M-0059, que o tira da lista de módulos vazios da M-0046 |
| RabbitMQ | Dependência, serviço no compose, contêiner de teste e conexão configurada. Nenhuma fila, consumidor ou publicação | M-0061 |
| `outbox_events` | Tabela e índice na V1. Ninguém grava nem lê | O relay não precisa de migration |
| ShedLock | Em uso, com lock no Postgres. O agendador tem uma thread só | Um relay de segundo em segundo esperaria a fila de exportações: a M-0061 aumenta as threads |
| Resilience4j | Ausente do `pom.xml` | M-0060. A compatibilidade com o Boot 4.2.1 é conferida na ficha; preferir os módulos sem starter |
| WireMock | `wiremock-standalone` 3.13.2, só em teste, com prova de sucesso, 429, 500, queda e timeout | Serve à suíte de contrato. Não há stub nem serviço no compose |
| Retry do consumidor | O Boot 4.2 configura `max-retries`, não `max-attempts` | As 5 tentativas do ADR são **4** repetições. O jitter não tem propriedade: é código |
| Cifra | Nenhum AES. BouncyCastle está presente, e o JDK basta para AES-GCM | M-0059 |
| Saúde | O e-mail está fora do `/actuator/health`; o RabbitMQ, não | Com o broker fora, a aplicação ficaria `DOWN`, e o webhook, que deveria responder 202, poderia nem chegar: M-0061 |
| Compose | Roda com o perfil `prod` | O simulado não pode vir ligado nele: seção 3.4 |
| Consentimento | `BANK_SHARING` pronto. `ConsentRevoked` sai depois do commit, em memória, e pode se perder | O evento é atalho; a garantia é conferir o consentimento a cada uso e varrer (M-0069) |
| Exclusão da conta de usuário | Só há evento no expurgo, 30 dias depois do pedido | A sincronização confere `FindActiveUser`; a varredura revoga já no pedido |
| Exportação LGPD | Enumera tabelas com `user_id`; não leva `bytea` nem coluna com nome de segredo | `webhook_events`, sem `user_id` no DER, ficaria **fora em silêncio**: D2 |
| Limite de taxa | A porta mora em `auth`, com `LimiteDoCadastro` publicado em `port.in` | O webhook segue esse exemplo (M-0068) |
| Multipart | A M-0057 o religa **só** para `POST /transactions/{id}/attachments`, num `MultipartResolver` do subpacote `attachments` de `transactions`, com `max-file-size` de 10 MB | A M-0071 precisa que o resolvedor aceite também `/imports`, e confere os 5 MiB em código |
| Categorização | `Categorizer.categorize(Text, Category.Kind)` devolve categoria, regra e origem, e **segura a categoria** com trava compartilhada até o commit (M-0052) | A ingestão categoriza antes de travar transação: seção 5.1, regra 5 |
| Eventos de `transactions` | Nenhum. O que existe no projeto são `AccountDeleted`, `CategoryDeleted`, `AccountPurging`, `ConsentRevoked` e `UserRegistered`, em memória | `TransactionCreated` nasce na M-0066, já no outbox |
| Pendentes | `PostDueTransactions.postDue()` efetiva de hora em hora, por `TransactionStore.findPending` e `post` (M-0055) | As duas passam a excluir transação de provedor: M-0066 |

## 3. A fronteira de troca do conector

### 3.1 As portas

Ficam em `com.fintrack.integrations.domain.port`, em Java puro. A forma parte da seção 5 do ADR-0001. O que muda está marcado e entra
na nota da D2.

```java
public interface BankConnector {
    ProviderId provider();
    ConnectionStart startConnection(ConnectionRequest request);                 // muda: sem o id do usuário
    ConnectionState fetchStatus(ConnectionAccess connection);                   // muda: estado + prazo do consentimento
    List<ExternalAccount> fetchAccounts(ConnectionAccess connection);
    TransactionPage fetchTransactions(ConnectionAccess connection, Instant since, Cursor cursor);
    void revoke(ConnectionAccess connection);                                   // já revogada no provedor: sucesso
}

public interface WebhookVerifier {                                              // nova
    ProviderId provider();
    VerifiedWebhook verify(WebhookHeaders headers, byte[] rawBody, Instant now); // inválido: InvalidSignatureException
}
```

- `ConnectionRequest` leva o **nosso** id da conexão, a instituição (opcional) e o endereço de volta. Não leva id, nome nem e-mail
  da pessoa.
- `ConnectionStart` traz a referência do provedor (pode faltar), a credencial (pode faltar) e o `handoff`: `type` (`REDIRECT` ou
  `WIDGET`), `url` ou `token`, e `expiresAt`. O front o repassa sem interpretar.
- `ConnectionAccess` leva a referência e a credencial já aberta. Seu `toString` não mostra a credencial.
- `ExternalAccount` e `ExternalTransaction` são o modelo único: `Money` positivo com direção, estado, data, descrição, id externo.
- `VerifiedWebhook` traz só id do evento, tipo, referência da conexão e instante.
- Erros: `ConsentExpiredException`, `ConsentRevokedException`, `ProviderUnavailableException` (com a espera pedida, se houver) e
  `InvalidPayloadException`. Nenhuma outra exceção atravessa a porta.

### 3.2 O que fica de cada lado

| Fica no adaptador (`integrations.infrastructure.aggregator.<id>`) | Fica fora e não muda na troca |
|---|---|
| Endereços, cabeçalhos, autenticação de cliente e renovação do token | Estados da conexão, agenda e serialização da sincronização |
| Tradução de status HTTP e de códigos do provedor para os quatro erros | Retry, DLQ e replay |
| Sinal do valor, saldo de cartão, casas decimais, datas sem hora | Deduplicação, categoria, saldo |
| De-para de instituição e de tipo de conta | Consentimento, LGPD, auditoria |
| Formato da paginação, dentro de um `Cursor` opaco | Cifra da credencial |
| Assinatura do webhook e nomes dos eventos | Limite do corpo, idempotência, gravação e resposta HTTP |

**Peça comum, já pronta para o real:** `integrations.infrastructure.aggregator.http` traz o cliente com prazo de conexão e de
resposta, teto de bytes, sem seguir redirecionamento, circuit breaker e limite de chamadas por provedor.

**Não vaza:** nome de provedor em classe, tabela, rota da API ou mensagem fora do pacote dele, salvo como valor de `ProviderId`. Uma
regra do ArchUnit proíbe qualquer classe de fora de depender de `aggregator.<id>`; a do próprio pacote só vê as portas, os tipos do
domínio, `aggregator.http` e `shared`. Cada adaptador se registra pela própria `@Configuration`.

### 3.3 Escolha por configuração

| Variável | Papel |
|---|---|
| `FINTRACK_AGGREGATOR_PROVIDER` | `simulado` ou o id do conector real. Vazia: agregador desligado, em todos os perfis |
| `FINTRACK_AGGREGATOR_ALLOW_SIMULATED` | `true` aceita o simulado no perfil `prod`. Padrão `false` |
| `FINTRACK_AGGREGATOR_BASE_URL` | Endereço do provedor. Em `prod`, `https` obrigatório, salvo para o simulado |
| `FINTRACK_AGGREGATOR_CLIENT_ID`, `FINTRACK_AGGREGATOR_CLIENT_SECRET` | Credencial de cliente (ADR-0001) |
| `FINTRACK_WEBHOOK_SECRET_<PROVEDOR>` | Segredo do webhook, com 32 caracteres ou mais |
| `FINTRACK_WEBHOOK_SECRET_<PROVEDOR>_PREVIOUS` | Segredo anterior, aceito só durante a rotação |
| `FINTRACK_CRYPTO_KEYS`, `FINTRACK_CRYPTO_ACTIVE_KEY_ID` | Chaves AES-256 por `kid` e a ativa |

- Desligado, a importação de arquivo funciona, `GET /integrations/providers` vem vazio, `POST /bank-connections` responde 503
  `provider-unavailable` e o webhook, 404.
- Id desconhecido, ou variável obrigatória do provedor escolhido em falta, **derruba a partida**. A mensagem diz o nome da variável,
  nunca o valor.
- Cada conexão grava o seu `provider`. Trocado o provedor, a conexão antiga não é enviada ao novo: vai a `ERROR` com motivo
  `PROVIDER_DISABLED`, e a pessoa conecta de novo.

### 3.4 Como o simulado não sobe em produção sem querer

1. Não há padrão: sem `FINTRACK_AGGREGATOR_PROVIDER`, não há agregador.
2. No perfil `prod`, `simulado` sem `FINTRACK_AGGREGATOR_ALLOW_SIMULATED=true` impede a partida.
3. O compose não preenche nenhuma das duas, e o serviço do simulador fica num `profile` do compose. Quem liga os três é um alvo
   novo, `task up:simulado`. O `task up` continua sem agregador.
4. Ligado, a partida registra um aviso, e `GET /integrations/providers` e cada conexão trazem `simulated: true`, para a tela mostrar.
5. Um teste varre `application*.yml`, `docker-compose.yml` e `.env.example`: nenhum traz o simulado como valor ou padrão.

### 3.5 A suíte de contrato

`BankConnectorContrato` e `WebhookVerifierContrato` são classes abstratas de teste, como o `LimiteDeTaxaContrato` da Fase 1. Cada
adaptador as estende e só diz como montar cada cenário no WireMock. Cenário não montado é falha, não teste pulado.

| Grupo | Casos |
|---|---|
| Conexão | começa e devolve `handoff`; repetir o pedido com o mesmo id nosso não cria outra; estados pendente, ativo, expirado, revogado; revogar duas vezes |
| Contas | tipos, moeda, saldo de cartão com dívida negativa, últimos 4 dígitos, conta sem saldo |
| Transações | duas páginas; página vazia; cursor repetido termina em `InvalidPayloadException`; débito e crédito positivos com direção; pendente que vira efetivada; valor com casa a mais |
| Falhas | timeout, queda da conexão, 500, 429 com e sem espera, 401 de cliente, consentimento expirado, consentimento revogado, JSON quebrado, resposta acima do teto |
| Segredo | nenhum log, exceção ou `toString` traz credencial, segredo de cliente ou corpo |
| Webhook | válido; corpo com um byte trocado; assinatura ausente, malformada ou de outro segredo; fora da janela para trás e para a frente; rotação com dois segredos |

O conector real passa na mesma suíte com stubs próprios, montados a partir da documentação dele e sem dado de pessoa. Um grupo que o
provedor não ofereça (por exemplo, outra forma de provar a origem do webhook) é decisão registrada em ADR, não caso apagado.

### 3.6 O contrato simulado

O contrato é nosso e está em [`docs/integrations.md`](../integrations.md), que vale no detalhe; abaixo, o resumo. O prefixo `/sim/v1`
deixa claro que não é o de ninguém.

| Chamada | Resposta |
|---|---|
| `POST /sim/v1/token` com id e segredo de cliente | token e validade |
| `POST /sim/v1/connections` com `clientReference`, endereço de volta e instituição | 201: `connectionId`, `connectionSecret`, `handoff`. A mesma `clientReference` devolve a mesma conexão |
| `GET /sim/v1/connections/{id}` | `status` e `consentExpiresAt` |
| `GET /sim/v1/connections/{id}/accounts` | lista de contas, com saldo |
| `GET /sim/v1/connections/{id}/transactions?since=&cursor=` | `items` e `nextCursor`, que falta na última página |
| `DELETE /sim/v1/connections/{id}` | 204; conexão desconhecida, 404, que o adaptador trata como já revogada |

- Consentimento vencido ou revogado é 403 com `code`. Limite é 429 com `Retry-After`.
- Webhook: `X-Signature: t=<epoch>,v1=<hex>` sobre `t + "." + corpo cru` (ADR-0001). Corpo: `eventId`, `type`, `connectionId`,
  `occurredAt`. Tipos: `transactions.available` e `connection.changed`.
- Os stubs ficam em `backend/src/test/resources/wiremock/aggregator/`, e o serviço do compose monta a **mesma** pasta. Teste e
  demonstração não divergem.

### 3.7 O que o provedor real ainda pode mudar

Tudo aqui é **a confirmar na documentação do provedor**. O guia repete a lista como primeiro passo.

| Pergunta | Se for diferente do simulado |
|---|---|
| Quando nasce o id da conexão: antes ou depois da tela do provedor? | Se for depois e o provedor não aceitar referência nossa, falta uma rota de confirmação: ficha com mudança de API |
| O webhook é assinado? Com que cabeçalho, conteúdo, relógio e id de evento? | Só muda o `WebhookVerifier`. Sem assinatura ou sem id de evento, ADR novo |
| O id da transação é estável entre pendente e efetivada, e entre conexões? | Instável: a regra de comparação da seção 5.2 passa a ser a principal |
| O saldo vem junto das transações? O de cartão é dívida ou limite livre? | Só o adaptador |
| Qual o alcance do histórico, a duração do consentimento e os limites de chamada? | Configuração |
| Há credencial por conexão ou só a de cliente? | O campo é opcional |
| O contrato permite guardar os dados, e por quanto tempo? | Pode mudar a retenção: decisão do Arthur |

### 3.8 O guia: `docs/guides/conector-bancario.md`

O repositório ainda não tem pasta de guias; esta é a primeira. Quem entrega é a M-0073. Esboço:

1. **Antes de escrever código:** as perguntas da 3.7, com espaço para a resposta e o link da página do provedor.
2. **Criar o pacote:** `aggregator/<id>`, as duas classes e a `@Configuration`; tabela método a método do que devolver.
3. **Traduzir erros:** tabela em branco, status e código do provedor → um dos quatro erros.
4. **Traduzir dinheiro, data e tipo de conta,** com um exemplo de cartão.
5. **Configurar:** variáveis da 3.3, geração dos segredos e rotação.
6. **Testar:** estender as duas suítes, montar os stubs sem dado de pessoa, rodar `task test:it` e `task mutation`.
7. **Conferir no ambiente de teste do provedor,** à mão e fora da suíte: conectar, receber um webhook, revogar.
8. **Ligar:** ordem das variáveis, cadastro do endereço do webhook, o que acontece com conexões simuladas, o que olhar na primeira
   hora e como voltar atrás.
9. **O que não mexer:** se foi preciso mudar algo fora do pacote, a fronteira falhou. Pare e abra ADR.

`GuiaDoConectorTest` lê o guia e confere: todo método das portas (por reflexão), os quatro erros, os casos da suíte, as variáveis
lidas pela configuração, os caminhos e os alvos do `Taskfile.yml`. Item que falta, ou que sobra, reprova.

## 4. Fichas candidatas

**Tamanho, dono, «em todas» e «pronto»** seguem a seção 3 da [Fase 2](fase-2.md): P até 12 arquivos de `backend/src/main`, M até 30;
`qa-tester` escreve ficha e testes, `implementador` o código, outro `qa-tester` confronta. Antes da M-0059, o `tech-lead` escreve as
notas de D1 a D3 e o contrato simulado (3.6), feitos em 2026-12-30. Abaixo, `java/`, `db/` e `yml` são `backend/src/main/java/com/fintrack/`,
`backend/src/main/resources/db/migration/` e `backend/src/main/resources/application*.yml`; `int/` é `java/integrations/`.

**Migrations reservadas** (as últimas da Fase 2 são a V15, da M-0057, e a V16, da M-0056). A ordem de merge é a do `V`; se inverter, a ficha não
mergeada troca de número.

| `V` | Ficha | Conteúdo |
|---|---|---|
| V17 | M-0064 | `bank_connections` |
| V18 | M-0065 | conexão, id externo e saldo informado em `accounts` |
| V19 | M-0066 | conexão, id externo, suspeita dispensada e retirada pelo provedor em `transactions`; `duplicate_of_id` e o índice dela já existem desde a V12 |
| V20 | M-0068 | `webhook_events` |
| V21 | M-0070 | `dead_letters` |
| V22 | M-0071 | `imports` |

---

### M-0059 — Portas do conector, estados e cofre de credenciais

- **Objetivo:** fixar a fronteira em código, sem rede, banco nem rota.
- **`arquivos:`** `int/domain/**`, `int/infrastructure/crypto/**`, `backend/pom.xml` e `Taskfile.yml` (só o alcance do PIT).
- **Comportamento:**
  - Os tipos e portas da 3.1. `ProviderId` é `^[a-z][a-z0-9-]{1,30}$`.
  - Máquina de estados do ADR-0001: `PENDING`, `ACTIVE`, `EXPIRED`, `REVOKED`, `ERROR`. `REVOKED` é final. Transição fora do
    diagrama lança exceção; repetir o estado atual não é transição.
  - AES-256-GCM com nonce aleatório de 96 bits por gravação. O `kid` e o id da conexão entram como dado autenticado: cifrado copiado
    para outra linha não abre.
  - Lê com qualquer `kid` conhecido e grava com o ativo. Chave de tamanho errado, `kid` repetido ou ativo ausente falha na criação.
- **Testes:** `ConnectionStatusTest`, `CredentialCipherTest`, `CredentialCipherPropriedadeTest` (B13), `TiposSemSegredoNoTextoTest`,
  `PitAlcanceTest`, regra da 3.2 no ArchUnit com amostra que a viola.
- **Pronto quando:** `task mutation` mede `integrations` com ≥ 70%.
- **Depende de:** M-0046 (`Money`), D2, D3. **Paralelo:** qualquer ficha da Fase 2 depois da M-0046.
- **Riscos:** a porta é o que fica caro de mudar; o locale turco da suíte quebra `ProviderId` sem `Locale.ROOT`.
- **Tamanho:** M.

### M-0060 — Conector simulado, suíte de contrato e escolha por configuração

- **Objetivo:** um conector HTTP de verdade contra o contrato da 3.6, provado pela suíte que o real usará.
- **`arquivos:`** `int/infrastructure/aggregator/**`, `int/infrastructure/IntegrationsConfig.java`, `backend/pom.xml`, `yml`.
  O contrato da 3.6 em `docs/integrations.md` é do `tech-lead`, escrito junto das notas, antes da expectativa.
- **Comportamento:**
  - Pacotes `aggregator.http` e `aggregator.simulado`, com `BankConnector` e `WebhookVerifier`.
  - Prazos: 2 s para conectar, 10 s para responder. Teto de 5 MiB por resposta e de 200 páginas por sincronização. Cursor repetido
    é erro.
  - Circuit breaker por provedor: janela de 20, abre com 50%, meia-abertura em 60 s (ADR-0001). Aberto vira
    `ProviderUnavailableException`. Erro de consentimento e payload inválido **não** contam como falha do provedor.
  - A escolha e as travas de 3.3 e 3.4. O token de cliente fica em memória e se renova uma vez num 401.
- **Testes:** as duas suítes de contrato e as subclasses do simulado, `ConectorResilienciaIT`, `EscolhaDoConectorIT` (cada partida
  recusada), `SimuladoForaDoPadraoTest`.
- **Pronto quando:** todos os grupos da 3.5 passam, e a partida em `prod` com o simulado sem a permissão falha.
- **Depende de:** M-0059, D1. **Paralelo:** ver 5.6.
- **Riscos:** Resilience4j com o Boot 4.2.1 não foi medido; prazo de leitura não limita resposta gotejada, e o prazo é do total.
- **Tamanho:** M.

### M-0061 — Relay do outbox e topologia do RabbitMQ

- **Objetivo:** o que foi gravado em `outbox_events` chega à fila, mesmo que o broker ou a aplicação caiam no meio.
- **`arquivos:`** `java/shared/outbox/**`, `java/shared/messaging/**`, `yml`, `backend/pom.xml` e `Taskfile.yml` (só o alcance
  do PIT). Sem migration e sem rota.
- **Comportamento:**
  - Porta `Outbox.append`, que exige transação aberta. O relay roda a cada segundo, com ShedLock e lote de 100 em
    `FOR UPDATE SKIP LOCKED`.
  - `published_at` só depois da confirmação do broker. Confirmação perdida publica de novo: é at-least-once.
  - Exchange `fintrack.integrations`, DLX e filas `.dlq` (ADR-0001). Mensagem de comando que nenhuma fila recebe não conta como
    publicada. Evento de domínio, em `fintrack.events`, pode não ter assinante (D3).
  - `messageId` é o id do outbox; `correlationId` é gravado dentro do `payload`, porque a V1 não tem coluna
    para ele, vai no cabeçalho e volta ao MDC do consumidor.
  - Consumidor: 5 tentativas ao todo (4 repetições), 1 s ×2 até 30 s, com jitter. Erro definitivo, marcado por um
    tipo de `shared.messaging`, vai direto à DLQ: `shared` não pode conhecer a `InvalidPayloadException` de `integrations`.
  - Uma linha que falha não segura as outras, seja exceção ou `Error` (o confronto da M-0055 achou o `Error`
    parando o job). Publicado há mais de 7 dias é apagado.
  - RabbitMQ sai do `/actuator/health`; métricas de pendentes e da idade do mais antigo. O agendador passa a ter 4 threads.
- **Testes:** `OutboxRelayIT`, `TopologiaIT`, `RetryEDlqIT` (conta 5), `RabbitForaIT` (Toxiproxy), dois relays juntos, `CorrelationId`
  até o log do consumidor, `MensagemSemDadoPessoalTest`, `PitAlcanceTest`.
- **Pronto quando:** com o broker fora, gravar funciona; de volta, a mensagem chega sem ação de ninguém. `task mutation` mede
  `shared.outbox` e `shared.messaging` com ≥ 70%.
- **Depende de:** nada da Fase 2. **Paralelo:** ver 5.6.
- **Riscos:** 4 threads mudam o convívio dos jobs atuais, inclusive o da efetivação e o das recorrências, todos com ShedLock; os beans não
  podem subir no perfil `openapi`.
- **Tamanho:** M.

### M-0062 — Leitores de OFX e CSV

- **Objetivo:** transformar os bytes de um extrato em transações normalizadas e erros por linha.
- **`arquivos:`** `int/domain/statement/**`, `int/infrastructure/statement/**`. Sem rota, banco nem fila.
- **Comportamento:**
  - Porta `StatementParser`: entrada em bytes, saída com itens, erros por linha e moeda. Erro de linha não derruba o arquivo.
  - OFX nas formas SGML e XML, conta-corrente e cartão, na codificação declarada. Sem analisador XML com DTD ou entidade externa.
  - Id externo do OFX: hash de banco, conta e `FITID` (ADR-0001). CSV conforme a D7, com id externo derivado da seção 5.2.
  - Tetos: 5 MiB, 20 000 linhas, 4 KiB por linha.
- **Testes:** `OfxParserTest`, `CsvParserTest`, `ParsersPropriedadeTest` (mutação de arquivo válido termina em resultado ou
  `InvalidPayloadException`, em menos de 1 s), entidade externa, expansão de entidade, CP1252.
- **Pronto quando:** o mesmo arquivo lido duas vezes dá os mesmos ids externos, e nenhuma entrada gerada escapa dos dois desfechos.
- **Depende de:** M-0059, D7. **Paralelo:** qualquer uma.
- **Riscos:** só há exemplo construído por nós. Um extrato real por banco, sem dado pessoal, evitaria surpresa: pedir ao Arthur.
- **Tamanho:** M.

### M-0063 — Simulador no compose e segredos da fase

- **Objetivo:** ligar o agregador simulado no ambiente local com um comando.
- **`arquivos:`** `docker-compose.yml`, `.env.example`, `Taskfile.yml`, `README.md`.
- **Comportamento:** serviço WireMock, na mesma versão do teste (a existência da imagem se confere na ficha), num `profile`,
  sem porta aberta para fora. `task up:simulado` e o `task smoke` o ligam (3.4). O `task up` gera as chaves e os segredos que faltarem, sem imprimir.
- **Testes:** `ComposeEstaticoTest`, `ScriptsDeComposeTest`, `PortasDoComposeTest`, `ImagensSincronizadasTest`, `smoke.sh` (a lista
  fixa de serviços ganha o simulador).
- **Pronto quando:** `task smoke` passa com o simulador, e `task up` sobe sem agregador.
- **Depende de:** M-0060 e M-0057 (mesmo compose). **Paralelo:** M-0055 ou M-0056.
- **Riscos:** o `smoke` passa a subir um serviço a mais no CI; a pasta de stubs montada precisa ser legível pelo usuário do contêiner.
- **Tamanho:** P.

### M-0064 — Conexões bancárias

- **Objetivo:** iniciar, listar e ver conexões, com consentimento conferido e credencial cifrada.
- **`arquivos:`** `int/**`, `db/V17__*.sql`.
- **Rotas (`USER`):** `GET /integrations/providers`; `GET` e `POST /bank-connections`; `GET /bank-connections/{id}`.
- **Comportamento:**
  - Sem `BANK_SHARING` vigente, 409 `conflict`. Instituição inexistente é 400 no campo.
  - O `POST` grava `PENDING` e faz commit; chama o provedor com o nosso id; grava referência e credencial. Falha vira `ERROR`, e a
    resposta é 503. Uma queda no meio deixa `PENDING`, que expira em 24 h (M-0069).
  - Uma `PENDING` por pessoa, provedor e instituição, por índice único: o clique duplo é 409. O índice trata instituição nula como
    igual.
  - A resposta 201 traz o `handoff` uma vez. Ele não é gravado nem reaparece no `GET`.
  - Lista no formato `Pagina`: filtro `status`; padrão `createdAt,desc`; desempate por `id`. Traz `simulated`, motivo e prazo do
    consentimento; nunca referência do provedor nem credencial.
  - A V17 já traz as colunas da sincronização (5.1). Cada mudança de estado grava trilha e `BankConnectionStatusChanged` no outbox.
- **Testes:** `ConexoesE2E`, `ConexoesWebTest`, `ConexaoServiceTest`, `ConexaoConcorrenteIT`, `CredencialNoBancoIT` (o texto não
  aparece em coluna nenhuma), LGPD, índices.
- **Pronto quando:** com o simulado, `POST` devolve 201 com `handoff`, e o banco não guarda a credencial em claro.
- **Depende de:** M-0047, M-0060, M-0061, D2; entra na `main` depois da V15 e da V16. **Paralelo:** ver 5.6.
- **Riscos:** `credentials_key_id` sai na exportação da LGPD; é só o nome da chave.
- **Tamanho:** M.

### M-0065 — Contas vindas da conexão

- **Objetivo:** criar ou adotar a conta local de cada conta externa, com o saldo do banco.
- **`arquivos:`** `java/accounts/**`, `db/V18__*.sql`.
- **Comportamento:**
  - Porta de entrada que recebe as contas de uma conexão e devolve os ids locais. Repetir não duplica.
  - Adota uma conta existente, conforme a D5, só se houver **uma** candidata: mesma pessoa, instituição, tipo, moeda e últimos 4
    dígitos, sem outra conexão viva. Senão, cria.
  - Saldo conforme a D4, com a invariante da Fase 2 mantida (seção 5.1, regra 7). Conta sem saldo informado segue a soma.
  - No expurgo da LGPD, a ordem passa a ser anexos, `transactions` (com tags e recorrências), `accounts`, `integrations`, por causa das
    chaves estrangeiras. Anexos e `transactions` já saem primeiro (M-0056 e M-0057); hoje os demais ouvintes não têm ordem entre si.
  - Em conta conectada, `PATCH` de `openingBalance` é 409. Conta que a pessoa excluiu não renasce, e as transações dela são ignoradas.
- **Testes:** `ContasExternasIT`, `SaldoInformadoConcorrenteIT` (lançamento manual durante o ajuste), `MigracaoSobreDadosIT`,
  `ContasE2E` ampliado.
- **Pronto quando:** depois do ajuste, `balance` é o informado e igual à abertura mais as efetivadas.
- **Depende de:** M-0064, M-0049, D4, D5. **Paralelo:** M-0068.
- **Riscos:** adoção errada mistura duas contas; por isso só com candidata única. Cartão e conta-corrente do mesmo banco não se confundem
  pelo tipo.
- **Tamanho:** M.

### M-0066 — Ingestão de transações

- **Objetivo:** gravar um lote de transações externas uma vez só, com categoria e saldo.
- **`arquivos:`** `java/transactions/**`, `java/shared/text/**`, `java/categories/**` (só mover o `TextNormalizer` para `shared`),
  `db/V19__*.sql`, `backend/pom.xml` e `Taskfile.yml` (só pôr `shared.text` no alcance do PIT).
- **Comportamento:**
  - Porta `IngestTransactions`, usada pela sincronização e pela importação. Devolve novas, atualizadas, iguais, suspeitas e recusadas.
  - Chave única `(bank_connection_id, external_id)`, inclusive excluídas; para arquivo, `(account_id, external_id)` sem conexão.
  - Pendente vira efetivada na mesma linha. Efetivada não volta a pendente. O provedor atualiza valor, data e descrição; categoria
    da pessoa, nota, tag e anexo ficam.
  - O que a pessoa apagou não volta. A pendente que sumiu do provedor é retirada, com marca própria, e volta se ele a reenviar.
  - **O job de efetivação da M-0055 passa a ignorar transação de provedor:** pela data, ele a efetivaria antes do banco. A exclusão entra
    na lista (`findPending`) e no `update` condicional (`post`).
  - Categoria pela porta `Categorizer`, com `DEBIT` pedindo `EXPENSE` e `CREDIT`, `INCOME`, como na criação (M-0052). Importar não
    ensina regra.
  - Suspeita pela regra da 5.2. `TransactionCreated` no outbox, só com ids, para toda transação nova: importada, manual, cada parcela,
    as duas pernas da transferência e a ocorrência de recorrência.
  - `PATCH` de transação importada muda só `notes` e `tags`, como na perna de transferência (M-0054): qualquer outro campo presente,
    mesmo igual ao atual, é 409 `conflict`. A categoria segue pelo `PUT`.
- **Testes:** `IngestaoIT`, `IngestaoConcorrenteIT` (mesmo lote em 20 threads), `IngestaoPropriedadeTest` (qualquer ordem e repetição
  de lotes dá o mesmo resultado), `SaldoPropriedadeTest` ampliado, `EfetivacaoIT`, `MigracaoSobreDadosIT`, LGPD, `PitAlcanceTest`.
- **Pronto quando:** o mesmo lote em 20 threads deixa cada transação uma vez, e o saldo bate com a invariante.
- **Depende de:** M-0065, M-0052, M-0054, M-0055, M-0056, D2, D6. **Paralelo:** M-0068.
- **Riscos:** é a ficha mais delicada da fase. Se passar de 30 arquivos, o corte é `TransactionCreated` das manuais.
- **Tamanho:** M, no limite.

### M-0067 — Sincronização e polling

- **Objetivo:** buscar contas e transações de uma conexão, por pedido ou por agenda, sem duas buscas ao mesmo tempo.
- **`arquivos:`** `int/**`, `yml`.
- **Rota:** `POST /bank-connections/{id}/sync` (202).
- **Comportamento:**
  - Fila `integrations.sync-requested`. O consumidor segue o protocolo da 5.1.
  - Confere, antes de chamar o provedor: usuário ativo, consentimento vigente, provedor ativo e estado que sincroniza.
  - Primeira busca: 90 dias. Depois, desde a última completa menos 7 dias.
  - `/sync` aceita um pedido por conexão a cada 5 min, por `UPDATE` condicional; senão, 429 com `Retry-After`. Em `PENDING`, consulta o
    estado: é o que o front chama quando a pessoa volta da tela do provedor.
  - Poller a cada 15 min, com lote. Falha seguida adia a próxima busca, dobrando até 6 h, para não encher a DLQ.
  - Item inválido é pulado e contado na conexão. Resposta inteira inválida vai à DLQ sem repetir.
- **Testes:** `SincronizacaoIT`, `SincronizacaoConcorrenteIT`, `PollingIT` (duas threads, uma execução), `ProvedorForaIT`,
  `SincronizarE2E`, `LimiteDeSincronizacaoE2E`, `smoke.sh`.
- **Pronto quando:** `task smoke` conecta, sincroniza e vê transação e saldo.
- **Depende de:** M-0063, M-0065, M-0066. **Paralelo:** M-0068, com `int/` a reconciliar: `sync` e `webhook` são subpacotes próprios.
- **Riscos:** busca mais longa que os 10 min da vez deixa outra começar; a conferência do `sync_token` descarta a que ficou para trás.
- **Tamanho:** M.

### M-0068 — Webhook

- **Objetivo:** receber avisos do provedor sem aceitar forjado, repetido ou velho.
- **`arquivos:`** `int/**`, `java/security/SecurityConfig.java`, `java/auth/application/**` e `java/auth/infrastructure/ratelimit/**` (só a
  cota nova), `db/V20__*.sql`, `yml`.
- **Rota:** `POST /webhooks/{provider}`, `PUBLICO`.
- **Comportamento:** a ordem e as respostas estão na seção 5.3. O consumidor resolve a conexão e
  pede sincronização; `connection.changed` consulta o estado. Evento de conexão desconhecida tenta 5 vezes, porque pode ter chegado
  antes do commit do `POST`, e termina `IGNORED`, sem DLQ. Evento com mais de 90 dias é apagado (D8).
- **Testes:** `WebhookE2E` (E2E 4), `WebhookConcorrenteIT` (20 iguais: 1 evento e 1 no outbox), `WebhookComBancoForaIT` (503),
  `WebhookComRabbitForaIT` (202, e o aviso chega à fila depois), corpo sem `Content-Length`, log sem corpo nem assinatura.
- **Pronto quando:** `task test:e2e` passa com o E2E 4, e nenhum pedido recusado deixa linha no banco.
- **Depende de:** M-0060, M-0061, M-0064, D2, D8. O E2E 3 e o caso «broker fora até a transação aparecer» fecham na
  última das duas, M-0067 ou M-0068. **Paralelo:** M-0065, M-0066.
- **Riscos:** atrás de proxy, a cota por IP é uma só para todos até o IP real ser tratado (M-0021).
- **Tamanho:** M.

### M-0069 — Reconectar, desconectar e varrer

- **Objetivo:** fechar o ciclo da conexão, inclusive quando a pessoa retira o consentimento ou exclui a conta de usuário.
- **`arquivos:`** `int/**`, `java/accounts/application/**`, `java/accounts/infrastructure/**`, `java/transactions/application/**`,
  `java/transactions/infrastructure/**`, `yml`.
- **Rotas:** `POST /bank-connections/{id}/reconnect`; `DELETE /bank-connections/{id}`.
- **Comportamento:**
  - Reconectar vale em `EXPIRED` e `ERROR`, mantém a mesma conexão e devolve novo `handoff`. Em outro estado, 409.
  - Desconectar põe `REVOKED` na hora: nada mais sincroniza. A revogação no provedor vai pelo outbox. A credencial é apagada quando ele
    confirma ou, sem resposta, em 24 h. Dados conforme a D5.
  - Varredura de hora em hora: consentimento retirado ou usuário não ativo → desconecta; prazo vencido → `EXPIRED`; `PENDING` com
    mais de 24 h → `ERROR`; credencial em `kid` antigo → regrava com o ativo.
  - `ConsentRevoked` adianta a varredura. Perdido o evento, a M-0067 já recusa a busca.
- **Testes:** `CicloDaConexaoE2E`, `RevogacaoIT` (provedor fora), `RevogacaoConcorrenteIT` (página em curso não grava depois),
  `VarreduraIT`, `RotacaoDeChaveIT`, `LgpdExpurgoIT`.
- **Pronto quando:** retirar `BANK_SHARING` com o ouvinte desligado ainda desconecta, na varredura seguinte.
- **Depende de:** M-0067, D5. **Paralelo:** M-0070 ou M-0071.
- **Riscos:** sem resposta do provedor em 24 h, a credencial é apagada e o consentimento pode seguir aberto lá: a tela deve avisar.
- **Tamanho:** M.

### M-0070 — Mensagens mortas e replay

- **Objetivo:** o administrador vê o que falhou e manda processar de novo.
- **`arquivos:`** `int/**`, `db/V21__*.sql`, `yml`.
- **Rotas (`ADMIN`):** `GET /admin/dead-letters`; `POST /admin/dead-letters/{id}/replay` (202).
- **Comportamento:** um consumidor passa da DLQ para `dead_letters` e só então confirma: com o banco fora, a mensagem fica na fila. Guarda
  fila, ids, `user_id` quando conhecido, classe do erro e tentativas, sem texto de exceção. O replay grava outbox, estado e trilha na mesma transação; dois cliques
  dão um só, e o segundo é 409. Resolvidas há mais de 90 dias são apagadas; as abertas, nunca.
- **Testes:** `DeadLetterIT` (entrada = processada + DLQ), `ReplayE2E`, `ReplayConcorrenteIT`, `DlqComBancoForaIT`.
- **Pronto quando:** com o provedor de volta, o replay de uma mensagem morta faz a transação aparecer.
- **Depende de:** M-0067, D2. **Paralelo:** M-0069.
- **Riscos:** quem começou no modo `OPEN` não tem `ADMIN` (pendência do `TODO.md`): ninguém alcança a rota.
- **Tamanho:** P.

### M-0071 — Importação de extrato

- **Objetivo:** enviar OFX ou CSV e acompanhar o relatório.
- **`arquivos:`** `int/**`, `db/V22__*.sql`, `yml`, e o `MultipartResolver` da M-0057, que só aceita a rota dos comprovantes. A ficha
  decide se ele ganha a segunda rota onde está ou se muda para `shared`.
- **Rotas (`USER`):** `POST /imports` (multipart, 202); `GET /imports/{id}`.
- **Comportamento:**
  - Partes: arquivo, `accountId` e, no CSV, o que a D7 definir. O formato sai do conteúdo. Acima de 5 MiB, 413 pela
    `ConteudoGrandeException` da M-0057: o teto do multipart é 10 MB, para todas as rotas.
  - Os bytes ficam em `imports` até o fim do processamento e são apagados na mesma transação que o conclui. Assim a queda da aplicação
    não perde o pedido.
  - Fila `integrations.import-requested`. Relatório: novas, duplicadas e erros por linha, até 500, com número e motivo, sem o texto.
  - Moeda diferente da conta: importação `FAILED`, nada gravado. Conta conectada: 409, para não somar o que o banco já envia.
  - O saldo soma as transações, como o lançamento manual. O relatório traz saldo antes e depois; corrigir é editar a abertura.
- **Testes:** `ImportacaoE2E` (E2E 7), `ImportacaoConcorrenteIT` (mesmo arquivo duas vezes: tudo novo uma vez), `ImportacaoRetomadaIT`,
  arquivo com nome hostil, LGPD (o conteúdo não sai na exportação).
- **Pronto quando:** `task test:e2e` passa com o E2E 7: o segundo envio do mesmo arquivo relata zero novas.
- **Depende de:** M-0061, M-0062, M-0066, M-0057, D7. **Paralelo:** M-0069.
- **Riscos:** importar histórico em conta aberta com o saldo de hoje desloca o saldo; o relatório mostra, e a pessoa ajusta a abertura.
- **Tamanho:** M.

### M-0072 — Duplicatas suspeitas

- **Objetivo:** a pessoa encontra e resolve o que parece repetido entre origens.
- **`arquivos:`** `java/transactions/**`.
- **Rotas:** filtro `duplicate=true` em `GET /transactions`; `DELETE /transactions/{id}/duplicate-suspicion` (204).
- **Comportamento:** a resposta traz `duplicateOfId`. Apagar uma das duas usa o `DELETE` que já existe e limpa a suspeita. Dispensar é
  definitivo. Quem marca é a M-0066.
- **Testes:** `DuplicatasE2E`, corrida entre dispensar e apagar, B18 com o filtro.
- **Pronto quando:** uma manual e uma importada iguais aparecem no filtro e somem dele depois de dispensar.
- **Depende de:** M-0066, D6. **Paralelo:** M-0069 não; as demais, sim.
- **Riscos:** descrição escrita à mão raramente é igual à do banco: a marca pega menos do que a pessoa espera.
- **Tamanho:** P.

### M-0073 — Guia do conector real

- **Objetivo:** alguém que não escreveu a fase consegue trocar o simulado.
- **Executor:** `docs-writer`. **`arquivos:`** `docs/guides/conector-bancario.md`, `docs/integrations.md`.
- **Pronto quando:** `GuiaDoConectorTest` (3.8) passa no `task test`, e o `qa-tester` segue o guia num clone, criando um conector de
  rascunho que passa na suíte sem tocar em nada fora do pacote. O rascunho não é commitado.
- **Depende de:** M-0067, M-0068 e M-0069. **Paralelo:** M-0070 a M-0072.
- **Riscos:** o guia ensina a fronteira, não o provedor; as respostas da 3.7 só existem quando a Q1 for respondida.
- **Tamanho:** P.

### M-0074 — Documentação e fecho da fase

- **Objetivo:** `docs/security.md`, `docs/integrations.md` e `README.md` descrevem conexão, webhook, cifra, retenção e importação.
- **Executor:** `docs-writer`. **`arquivos:`** `docs/security.md`, `docs/integrations.md`, `README.md`. Os scripts de `tests/` são do
  `qa-tester`.
- **Pronto quando:** `bash tests/docs/security-secoes.sh` passa dentro do `task test`, e `task smoke` faz conexão e importação.
- **Depende de:** todas. **Tamanho:** P.

Ao fechar, o loop principal roda a suíte inteira, mostra a cobertura, lista o pendente e propõe a Fase 4. Isso não é ficha.

## 5. Segurança, concorrência e ordem

### 5.1 Sincronização: uma por vez, e nada depois da revogação

1. **Tomar a vez:** um `UPDATE` condicional grava `sync_token` e um prazo de 10 min na conexão, se não houver outro vigente.
2. **Vez ocupada:** o pedido marca `sync_again`, também por `UPDATE` condicional ao prazo vigente. Se nenhuma linha mudou, tenta tomar a
   vez de novo. O dono, ao terminar, vê a marca e busca outra vez. Assim o aviso que chega no meio não se perde.
3. **HTTP fora de transação;** cada página é gravada na sua.
4. **Cada gravação trava a conexão** e confere `sync_token` e estado. Vez perdida, ou conexão revogada: descarta a página.
5. **Ordem de trava:** conexão, **categorias** (compartilhada, pelo `Categorizer`), `transactions` por `id`, `accounts` por `id`. As três
   últimas são as da Fase 2 (M-0052 e M-0054). A página inteira é categorizada antes da primeira linha travada: a exclusão de
   categoria trava a categoria e depois as transações, e a ordem inversa dá deadlock.
6. `last_synced_at` só avança com todas as páginas gravadas. Parou no meio, recomeça do mesmo ponto, e a repetição não muda nada.
7. **Saldo informado:** trava a conta num comando; **em outro**, soma as efetivadas e grava `balance = informado` e
   `opening_balance = informado − soma`. Num comando só, a soma usaria a foto de antes da trava e perderia o lançamento que esperou.

### 5.2 O que é «a mesma transação»

- **Com id externo:** o banco decide, pela chave única.
- **Sem id (CSV):** a chave é o hash de conta, dia no fuso da pessoa, valor, direção, descrição normalizada **e a posição entre as
  iguais**. Dois cafés de R$ 5,00 no mesmo dia são duas transações; o mesmo arquivo de novo não cria nenhuma.
- **Entre origens:** iguais em conta, dia, valor, direção e descrição normalizada. Se a outra veio de conexão já encerrada, na conta
  adotada, é a mesma, e a linha passa à conexão nova. Nos demais casos entra e fica **suspeita** (D6). Nunca se compara dentro da mesma
  conexão.
- **Sem coluna `fingerprint`:** a comparação é feita na hora, entre as da mesma conta e dia. As transações da Fase 2 não precisam de
  preenchimento, e editar a descrição não deixa hash velho (D2).

### 5.3 Webhook

| Passo | Regra | Resposta |
|---|---|---|
| 1 | Provedor desconhecido ou inativo | 404 |
| 2 | IP com mais de 60 recusas de assinatura por minuto. Só a recusa conta: o provedor legítimo em rajada não é barrado | 429 |
| 3 | Lê no máximo 256 KiB e um byte, com ou sem `Content-Length` | acima, 413 |
| 4 | Assinatura sobre os **bytes recebidos**, em tempo constante, com o segredo atual e o anterior | 401 |
| 5 | Instante assinado a mais de 5 min, para trás ou para a frente | 401 |
| 6 | Só agora lê o JSON. Ilegível | 400 `request-rejected`, com métrica |
| 7 | Grava evento e outbox na mesma transação. Id já visto | 200, sem publicar |
| 8 | Evento novo | 202 |
| — | Banco fora | 503 `provider-unavailable`; nada foi recebido, e o provedor reenvia |

- Os três motivos de 401 têm o mesmo corpo. O motivo vai só para a métrica.
- **Repetição** dentro da janela cai no id único; fora dela, na janela. O id do evento está no corpo assinado: trocá-lo invalida a
  assinatura.
- **Ordem trocada** não estraga nada: o aviso não traz dado, e a consulta devolve o estado de agora.
- **Aviso perdido** é coberto pelo polling.
- Do corpo ficam id, tipo, referência e instante; nunca o corpo inteiro.

### 5.4 Falhas injetadas

| Falha | Esperado | Ficha |
|---|---|---|
| RabbitMQ fora no webhook | 202; depois de voltar, a transação aparece | M-0068 |
| Postgres fora no webhook | 503, nada gravado | M-0068 |
| Provedor lento, 500 ou 429 | retry, circuito abre, DLQ na quinta tentativa, replay recupera | M-0067, M-0070 |
| Resposta inválida | DLQ na primeira | M-0067 |
| Queda entre duas páginas | a próxima busca completa, sem repetir | M-0067 |
| Queda entre publicar e marcar | mensagem repetida, resultado igual | M-0061 |
| Provedor fora na revogação | conexão parada na hora; revogação tentada de novo | M-0069 |
| Postgres fora ao ler a DLQ | a mensagem fica na fila | M-0070 |

### 5.5 Ordem

```mermaid
flowchart TD
  N["Notas em ADR (D1 a D3), feitas"] --> M59["M-0059 portas e cofre"]
  F46["M-0046 (Fase 2)"] --> M59
  M59 --> M60["M-0060 conector simulado"]
  M59 --> M62["M-0062 leitores"]
  M61["M-0061 relay e filas"]
  M60 --> M63["M-0063 compose"]
  F57["M-0057 (Fase 2)"] --> M63
  M60 --> M64["M-0064 conexões (V17)"]
  M61 --> M64
  F56["M-0056, V16 (Fase 2)"] --> M64
  F57 -->|"V15"| M64
  M64 --> M65["M-0065 contas (V18)"]
  M65 --> M66["M-0066 ingestão (V19)"]
  M63 --> M67["M-0067 sincronização"]
  M66 --> M67
  M64 --> M68["M-0068 webhook (V20)"]
  M67 --> M69["M-0069 ciclo de vida"]
  M67 --> M70["M-0070 DLQ (V21)"]
  M66 --> M71["M-0071 importação (V22)"]
  M62 --> M71
  M66 --> M72["M-0072 duplicatas"]
  M68 --> M73["M-0073 guia"]
  M69 --> M73
  M70 --> M74["M-0074 docs"]
  M71 --> M74
  M72 --> M74
  M73 --> M74
```

### 5.6 O que já pode andar com o fim da Fase 2

Da M-0046 à M-0055, tudo está na `main`; faltam a M-0056, a M-0057 e a M-0058. Nenhuma das fichas abaixo tem migration, então a ordem do `V`
não corre risco.

| Ficha | Pode começar | Disputa com a Fase 2 |
|---|---|---|
| M-0061 | já | `application*.yml`, com a M-0056 e a M-0057; com a M-0059, o alcance do PIT |
| M-0059 | já | nenhuma; com a M-0061, o alcance do PIT em `pom.xml` e `Taskfile.yml` |
| M-0062 | depois da M-0059 | nenhuma |
| M-0060 | depois da M-0059 | `application*.yml`, como a M-0061 |
| M-0063 | depois da M-0060 e da M-0057 | `README.md` e `smoke.sh`, só com a M-0058 |

- A M-0064 pode ser **escrita** durante a M-0056 e a M-0057, mas só entra na `main` depois da V15 e da V16.
- Da M-0065 em diante, só com a Fase 2 fechada: elas mexem em `accounts` e `transactions`.
- Vale o limite da Fase 2: duas fichas por vez, somadas as duas fases, e uma suíte pesada por vez.

### 5.7 Janelas depois da Fase 2 e pontos de disputa

| Janela | Juntas | Por que não disputam |
|---|---|---|
| J1 | M-0068 ∥ M-0065 ou M-0066 | módulos diferentes. A V20 entra depois da V18 e da V19 |
| J2 | M-0070 ∥ M-0072 | `integrations` e `transactions` |
| J3 | M-0071 ∥ M-0069 | subpacotes próprios. A V22 entra depois da V21 |
| J4 | M-0073 ∥ M-0070, M-0071 ou M-0072 | só documentação |

| Arquivo | Como reconciliar |
|---|---|
| `IntegrationsConfig` | uma `@Configuration` por subpacote (`sync`, `webhook`, `imports`, `deadletters`) |
| `application*.yml` | um bloco por ficha sob `fintrack.integrations` |
| `docs/integrations.md` | o contrato vem com as notas, do `tech-lead`; o resto é da M-0073 e da M-0074 |
| `backend/pom.xml` e `Taskfile.yml` | M-0059 e M-0060, em série. No alcance do PIT, M-0059, M-0061 e M-0066 só acrescentam o seu pacote: quem entra depois na `main` junta as duas listas |
| `api.yml`, bundles, matriz, `schema.yml`, listas da LGPD e de índices | como na Fase 2, seção 4.2 |

## 6. Decisões do Arthur

**Aprovadas em 2026-12-30**, as nove pela recomendada, com o que está em «Decidido aqui».

### 6.1 Com nota em ADR (escritas em 2026-12-30)

| # | Decisão | Recomendada | Alternativa | Trava |
|---|---|---|---|---|
| D1 | Como o simulado existe fora dos testes | Conector HTTP contra um WireMock no compose, com os mesmos stubs dos testes. Prazos, circuito, autenticação e tradução de erro ficam provados antes do real. **Nota no ADR-0001**, seção 5: o adaptador se chama `simulado`, não `PluggyConnector`, porque a Q1 está aberta | Simulado dentro da aplicação, sem HTTP: um contêiner a menos onde for hospedado, mas a parte difícil do conector real fica por fazer | M-0060, M-0063 |
| D2 | Diferenças do modelo | **Nota no ADR-0001**, seções 3 a 5: `provider` guarda o id do conector; portas da 3.1; arquivo tem porta própria, e não há `ManualConnector` nem conexão `MANUAL` ou `OFX_IMPORT`; sem coluna `fingerprint`; `webhook_events` ganha `user_id` e o estado `IGNORED`; tabelas `dead_letters` e `imports`; fila de importação; rota de dispensar duplicata | Ao pé da letra: arquivo e lançamento manual fingem ser conexão, com métodos que não fazem nada, e toda transação da Fase 2 pede preenchimento | M-0059, M-0064 em diante |
| D3 | O que a Fase 3 prova | **Nota no ADR-0001**, seção 7, **e no ADR-0002**, seção 5: o E2E 3 termina na transação visível e em `TransactionCreated` publicado, e o alerta entra na Fase 4; o PIT alcança `integrations` inteiro e, por emenda, `shared.outbox`, `shared.messaging` e `shared.text`, fora `*Jdbc*` e `*Config*` | Antecipar um alerta mínimo: traz `notifications` para esta fase | M-0059, M-0068 |

### 6.2 Não pedem ADR

| # | Decisão | Recomendada | Alternativa | Trava |
|---|---|---|---|---|
| D4 | Saldo de conta conectada | Vale o do banco. A abertura é ajustada para a conta continuar fechando | Vale a soma das transações: diverge do banco quando faltar histórico | M-0065 |
| D5 | Desconectar e conectar de novo | Desconectar mantém contas e transações; se for simulada, apaga as duas. Conectar de novo adota a conta igual, se for uma só | Apagar tudo: perde histórico. Ou criar sempre conta nova: o mesmo dinheiro aparece duas vezes no total | M-0065, M-0069 |
| D6 | Parecida entre origens | Entra, conta no saldo e fica marcada até a pessoa resolver | Deixar de fora até ela confirmar: gasto real pode sumir do total sem ninguém ver | M-0066, M-0072 |
| D7 | CSV | Quem envia diz as colunas de data, valor e descrição, o separador, o formato da data e o sinal. Serve a qualquer banco | Um layout fixo nosso: mais simples, e a pessoa ajusta a planilha antes | M-0062, M-0071 |
| D8 | **(Q7)** Retenção | Webhooks por 90 dias. Mensagem morta resolvida, 90 dias; aberta, até ser resolvida | Outro prazo | M-0068, M-0070 |
| D9 | **(Q12)** PDF de fatura | Fora da v1 | Um leitor por banco, com faturas reais em mãos | nenhuma |

**Decidido aqui, aprovado junto:** o webhook só avisa; primeira busca de 90 dias, com 7 de sobreposição; transação importada só muda
nota, tags e categoria; o que a pessoa apagou não volta; não se importa arquivo em conta conectada; transferência entre contas próprias
vinda do banco não é reconhecida sozinha, e a pessoa a marca com a categoria Transferência.

## 7. O que fica fora

| Item | Destino |
|---|---|
| Telas de conexões, retorno do provedor e importação; Playwright 5 e 7 | Front da Fase 3, em decomposição própria. Conexões podem partir da M-0067; importação, da M-0071 |
| Conector real | Ficha própria quando a Q1 for respondida, pelo guia da M-0073 |
| Alerta do E2E 3; aviso de conexão expirada; consumo de `TransactionCreated` e `BankConnectionStatusChanged` | Fase 4. Webhook de saída assinado e e-mail por SMTP já estão decididos |
| Painéis de fila e webhook, k6 do webhook, ZAP | Fase 5 |
| IP real atrás do proxy | M-0021 |
| Caminho para promover `ADMIN` | Pendência do `TODO.md`: convém resolver antes da M-0070 |
| Retirar `spring-boot-starter-data-jpa` | Dívida do `TODO.md`, ficha própria |
| Reconhecer transferência entre bancos, ligar conta à mão, mais de um agregador ao mesmo tempo, QIF, PDF | Sem fase: entram por pedido |

## 8. As três primeiras, prontas para `/expectativa`

As notas e o contrato simulado estão escritos. O comportamento está nas seções 3 e 4.

**Respondidas pelo Arthur em 2026-12-30,** com nota nos ADRs:

- **Estados da conexão** (ADR-0001, seção 5): `PENDING`, `EXPIRED` e `ERROR` também vão a `REVOKED`, e `ERROR`, a `EXPIRED` quando o prazo
  do consentimento vence.
- **Alcance do PIT** (ADR-0002, seção 5): `shared.outbox`, `shared.messaging` e `shared.text` entram. A M-0061 configura os dois
  primeiros, e a M-0066, o terceiro.

| Ordem | Ficha | Precisa de | Primeiro vermelho |
|---|---|---|---|
| 1 | M-0059 | nada | `CredentialCipherTest`: o cifrado de uma conexão não abre com o id de outra; hoje a classe não existe |
| 1 (∥) | M-0061 | nada | `OutboxRelayIT`: linha gravada em `outbox_events` chega à fila e ganha `published_at`; hoje ninguém publica |
| 2 | M-0060 | M-0059 | `SimuladoConnectorContratoIT`: duas páginas de transações viram uma lista normalizada; hoje não há conector |

**Para os gates das fichas** (levantados ao escrever as notas; a recomendada de cada um não muda ADR):

- **M-0059:** duas mudanças que a fase sugere não estão no diagrama. `EXPIRED` com o provedor trocado (3.3) fica `EXPIRED`, só com o
  motivo `PROVIDER_DISABLED`; `PENDING` que o provedor diz vencida (M-0067) vai a `ERROR`.
- **M-0060** (do confronto da M-0059): `Handoff` aceita `type` nulo e `ProviderUnavailableException`, espera negativa; quem recusa é o
  adaptador. A suíte de contrato cobra `getCause()` nulo nos erros da porta.
- **M-0063** (idem): chave do cofre com quebra de linha no fim derruba a partida com «fora de base64»; o guia avisa.
- **M-0064** (idem): sem as chaves não há bean `CredentialCipher`, e o serviço não pode derrubar a aplicação que hoje sobe sem ele.
- **M-0069** (idem): a porta do cofre não diz qual é o `kid` ativo, que a rotação precisa para escolher as linhas.
- **M-0069** (do gate e do confronto da M-0064):
  - não há limite de tentativas de conexão por pessoa, linhas `ERROR` se acumulam, e um provedor lento prende uma thread do servidor por
    tentativa: a ficha decide o teto;
  - a varredura inclui as `PENDING` com credencial, que sobram quando o consentimento cai no meio do começo;
  - o `DELETE` de uma `PENDING` em voo, ou a segunda transação que falha, descarta a credencial emitida: é preciso revogar no provedor.
- **M-0067** (do confronto da M-0064): conferir usuário e consentimento antes de chamar o provedor; `PENDING` pode não ter referência nem
  credencial.
- **M-0066:** descrição do banco com mais de 100 caracteres é cortada na ingestão, não recusada.
- **M-0067 e toda ficha com consumidor** (do confronto da M-0061): consumidor cortado pelo desligamento bem na 5ª tentativa só volta à
  fila se a exceção dele levar a `InterruptedException` como causa. Quem a engole pode parar na DLQ: a ficha cobra isso, ou o
  `recuperador` passa a olhar também a flag da thread.
- **M-0067 e M-0069:** o `/sync` consulta o estado no provedor também em `EXPIRED` e `ERROR`, para confirmar a reconexão.
- **M-0069:** apagar a conta de uma conexão simulada exclui antes as recorrências dela; sem isso, a M-0056 responde 409.
- **M-0066, da M-0062:** `FITID` reaproveitado em outro arquivo dá o mesmo id, então id que já existe não muda valor nem data. O texto do
  agregador precisa da mesma limpeza dos leitores (U+0000 passa pelo conector). O id do CSV não pode depender do `TextNormalizer`.
- **M-0071, da M-0062:** escolher o leitor pelo que a pessoa informa (sem layout é OFX), e não só pelo `recognizes`; validar o layout (400);
  comparar a moeda do arquivo com a da conta; cortar a lista de erros em 500. Decidir o que vem depois do primeiro `</OFX>`, hoje ignorado
  sem aviso, e a transação de investimento num arquivo que também tem conta corrente, hoje lida como dela.
- **M-0071:** no expurgo, `imports` sai antes de `accounts`, e `bank_connections`, depois.
- **M-0073** (da M-0060, decisão 10): `https` obrigatório em `prod` para provedor que não seja o simulado (3.3) **ainda não é cobrado no
  código**, porque só há o simulado. O guia tem de pôr a trava e o teste dela no primeiro passo do conector real.
