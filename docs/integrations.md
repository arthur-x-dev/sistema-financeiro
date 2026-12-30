# Integração bancária: o contrato simulado

**Este contrato é inventado.** Foi escrito para o FinTrack e não descreve, cita nem imita a API de nenhum provedor real. O prefixo
`/sim/v1` existe para isso ficar claro em todo endereço. Quando o agregador real for escolhido (Q1 do
[ADR-0001](adr/0001-fintrack-stack-e-arquitetura.md)), vale a documentação dele, e o conector real a segue; nada daqui serve de
prova sobre ela.

- **Quem usa:** o conector `simulado` (`integrations.infrastructure.aggregator.simulado`), os stubs em
  `backend/src/test/resources/wiremock/aggregator/` e o serviço do compose que monta a mesma pasta.
- **Origem:** [Fase 3](fases/fase-3.md), seções 3.6 e 5.3; notas de 2026-12-30 no ADR-0001, seção 5.
- **Dono:** `tech-lead`. Mudar rota, campo, código ou assinatura muda este arquivo antes do código. Estados da conexão, filas e operação
  entram aqui com a M-0073 e a M-0074.

Valores entre `<` e `>` são marcadores, não exemplos a copiar.

## 1. Regras gerais

| Assunto | Regra |
|---|---|
| Endereço | `FINTRACK_AGGREGATOR_BASE_URL`, sem caminho; o conector acrescenta `/sim/v1/...` |
| Corpo | JSON em UTF-8, `Content-Type: application/json`; o conector manda `Accept: application/json` |
| Nomes | `camelCase`. Campo desconhecido é ignorado. Campo obrigatório ausente, nulo ou de outro tipo torna a resposta inválida |
| Campo opcional | ausente e `null` querem dizer o mesmo |
| Instante | RFC 3339 com deslocamento: `2026-12-30T15:04:05Z` |
| Dinheiro | texto decimal, com ponto e sem expoente: `"-1234.50"`; `^-?[0-9]{1,15}(\.[0-9]{1,4})?$` |
| Moeda | código ISO 4217 em maiúsculas |
| Ids do provedor | `^[A-Za-z0-9_-]{1,64}$`; o conector não interpreta |
| Redirecionamento | não há; 3xx não é seguido e é resposta inválida |
| Tamanho | respostas de até 5 MiB; acima, o conector para de ler |
| Prazo do conector | 2 s para conectar e 10 s para a resposta inteira |

## 2. Autenticação

Há duas credenciais. A de **cliente** é do FinTrack e vem do ambiente; a de **conexão** é de cada conexão, e o FinTrack a guarda cifrada.

### `POST /sim/v1/token`

Sem `Authorization`. Pedido: `{"clientId": "<id>", "clientSecret": "<segredo>"}`, com `FINTRACK_AGGREGATOR_CLIENT_ID` e
`FINTRACK_AGGREGATOR_CLIENT_SECRET`.

Resposta 200:

| Campo | Tipo | |
|---|---|---|
| `accessToken` | texto, até 2048 | obrigatório |
| `tokenType` | `"Bearer"` | obrigatório |
| `expiresIn` | inteiro, segundos, maior que zero | obrigatório; o simulado dá 3600 |

Id ou segredo errado: 401 `invalid_client`.

- Todas as outras rotas pedem `Authorization: Bearer <accessToken>`. Token ausente, vencido ou desconhecido: 401 `invalid_token`.
- O conector guarda o token só em memória e pede outro quando ele vence. Num 401 `invalid_token`, pede um token novo e repete a
  chamada **uma** vez; o segundo 401 é falha.
- As rotas de `/sim/v1/connections/{id}` pedem também `X-Connection-Secret: <connectionSecret>`. Ausente ou errado: 403
  `invalid_connection_secret`.

## 3. Rotas

### 3.1 `POST /sim/v1/connections`: começar ou refazer a conexão

| Campo do pedido | |
|---|---|
| `clientReference` | obrigatório; o UUID da **nossa** conexão. Nenhum dado da pessoa vai no pedido |
| `returnUrl` | obrigatório; para onde a pessoa volta depois da tela do provedor |
| `institutionId` | opcional; o UUID da nossa instituição, que o simulado aceita como está |

Resposta 201, sempre com os três campos:

| Campo | |
|---|---|
| `connectionId` | id da conexão no provedor |
| `connectionSecret` | texto de até 512; credencial da conexão |
| `handoff` | `type`, `expiresAt` (instante) e, conforme o tipo, `url` (`REDIRECT`) ou `token` (`WIDGET`) |

- **Idempotência:** a mesma `clientReference` devolve 201 com o mesmo `connectionId`, o mesmo `connectionSecret` e um `handoff` novo.
  Nunca cria outra. Os demais campos do pedido repetido não mudam a conexão, salvo o `returnUrl` do `handoff` novo.
- **Refazer o consentimento** é o mesmo pedido, sobre uma conexão expirada. Ela volta a `ACTIVE` quando a pessoa aprova.
- Sobre conexão revogada: 403 `consent_revoked`.
- `handoff` de outro `type`, ou sem o campo que o tipo pede, é resposta inválida.

### 3.2 `GET /sim/v1/connections/{id}`: estado

Resposta 200:

| Campo | |
|---|---|
| `status` | `PENDING` (a pessoa ainda não aprovou), `ACTIVE`, `EXPIRED` ou `REVOKED`. Outro valor é resposta inválida |
| `consentExpiresAt` | instante; obrigatório em `ACTIVE` e `EXPIRED`, opcional nos outros |

Conexão expirada ou revogada responde **200** aqui: o estado é a resposta, não um erro.

### 3.3 `GET /sim/v1/connections/{id}/accounts`: contas

Resposta 200: `{"items": [...]}`, com até 100 contas, sem paginação. Conexão `PENDING` devolve `items` vazio.

| Campo | Tipo | Vira |
|---|---|---|
| `accountId` | id, estável na conexão | id externo |
| `type` | `checking`, `savings`, `credit_card`, `investment`, `other` | `CHECKING`, `SAVINGS`, `CREDIT_CARD`, `INVESTMENT`, `OTHER`; valor desconhecido vira `OTHER` |
| `name` | texto de 1 a 100 | nome |
| `lastFour` | 4 dígitos, opcional | últimos 4 |
| `currency` | ISO 4217 | moeda |
| `balance` | dinheiro, opcional | saldo; sem ele, a conta não tem saldo informado |

- **Cartão:** `balance` é a **dívida**, positiva quando a pessoa deve. O conector troca o sinal: `"350.00"` vira saldo de −350,00. Nas
  outras contas, o sinal já é o nosso.
- Conta com campo inválido torna a resposta inteira inválida: conta que some em silêncio é pior que sincronização parada.

### 3.4 `GET /sim/v1/connections/{id}/transactions?since=&cursor=`: transações

| Parâmetro | |
|---|---|
| `since` | obrigatório; instante em UTC. Igual em todas as páginas de uma busca |
| `cursor` | ausente na primeira página; nas outras, o `nextCursor` anterior, codificado para URL |

Resposta 200: `{"items": [...], "nextCursor": "<cursor>"}`. São as transações de todas as contas da conexão, até 100 por página, em ordem
de `bookedAt` e depois `transactionId`. `items` é obrigatório, e pode vir vazio.

| Campo | Tipo | Vira |
|---|---|---|
| `transactionId` | id, estável na conexão, inclusive de pendente para efetivada | id externo |
| `accountId` | uma das contas da 3.3 | conta |
| `status` | `pending` ou `posted` | `PENDING` ou `POSTED` |
| `amount` | dinheiro com sinal, diferente de zero | negativo é saída (`DEBIT`), positivo é entrada (`CREDIT`); o valor vai sem sinal |
| `currency` | ISO 4217 | moeda |
| `bookedAt` | instante | data |
| `description` | texto de 1 a 100 | descrição |
| `merchantName` | texto de 1 a 100, opcional | estabelecimento |

**O sinal é o mesmo em cartão:** a compra é negativa, e o pagamento da fatura, positivo.

**O que uma busca completa traz**, somadas todas as páginas:

1. as transações com `bookedAt` igual ou posterior a `since`;
2. as mais antigas que mudaram desde `since` (valor, data, texto ou estado);
3. **todas** as que ainda estão pendentes, de qualquer data.

Por isso, pendente que não vem numa busca completa deixou de existir no provedor. Transação efetivada ausente não quer dizer nada.

**Paginação:**

- `nextCursor` ausente ou nulo: última página. Página vazia com `nextCursor` não é a última.
- O cursor é texto opaco de até 512 caracteres, válido só para a mesma conexão e o mesmo `since`. Desconhecido ou vencido: 400
  `invalid_cursor`; a busca recomeça do início na próxima vez.
- `nextCursor` igual ao cursor enviado é resposta inválida. O conector para também na página 200: ele guarda o número da página dentro
  do `Cursor` da porta, e a página 201 é resposta inválida.

**Item inválido:** se um item não cumpre a tabela, o conector o pula, conta e segue; a página diz quantos pulou. Valor com dígito além das
casas da moeda (`"10.505"` em BRL) é item inválido, nunca arredondado; zero à direita (`"10.5000"`) vale 10,50. Corpo que não é JSON,
`items` ausente ou que não é lista tornam a página inteira inválida.

### 3.5 `DELETE /sim/v1/connections/{id}`: revogar

204, sem corpo. Repetir dá 204 ou 404 `connection_not_found`, e os dois são sucesso. Depois dela, a 3.2 responde `REVOKED`, e a 3.3 e a
3.4, 403 `consent_revoked`.

## 4. Erros

Corpo: `{"code": "<codigo>", "message": "<texto>"}`. Só `code` conta. `message` é para gente e **não** vai para log, exceção nem tela.

| Status e `code` | Quando | Erro da porta |
|---|---|---|
| 400 `invalid_request` | pedido fora do contrato | `InvalidPayloadException` |
| 400 `invalid_cursor` | cursor desconhecido ou vencido | `InvalidPayloadException` |
| 401 `invalid_client` | credencial de cliente recusada | `ProviderUnavailableException` |
| 401 `invalid_token` | token vencido | renova e repete uma vez; de novo, `ProviderUnavailableException` |
| 403 `consent_expired` | 3.3 e 3.4, consentimento vencido | `ConsentExpiredException` |
| 403 `consent_revoked` | 3.1, 3.3 e 3.4, consentimento retirado | `ConsentRevokedException` |
| 403 `invalid_connection_secret` | credencial da conexão recusada | `InvalidPayloadException` |
| 404 `connection_not_found` | conexão desconhecida | no `DELETE`, sucesso; nas consultas, `ConsentRevokedException` |
| 429 `too_many_requests` | acima do limite | `ProviderUnavailableException`, com a espera |
| 500, 502, 503, 504 e outro 5xx | falha do provedor | `ProviderUnavailableException`; com a espera, se houver |
| prazo vencido, conexão recusada ou cortada | rede | `ProviderUnavailableException` |
| qualquer outro status ou `code`, 3xx, corpo de sucesso inválido, resposta acima de 5 MiB | fora do contrato | `InvalidPayloadException` |

- **404 sem `connection_not_found` não é revogação:** pode ser endereço errado na configuração, e revogar apaga a credencial. Cai na
  última linha, também no `DELETE`.
- **401 é tratado como indisponível** porque o conserto é na configuração, e a mensagem precisa poder ser reprocessada depois dele.
- 5xx com corpo que não é JSON continua sendo 5xx.
- Para o circuit breaker, só conta como falha o que vira `ProviderUnavailableException`.

## 5. Limites

- 10 chamadas por segundo por cliente, somadas todas as conexões e o `/token`. Acima: 429 com `Retry-After` em segundos inteiros.
- `Retry-After` ausente, em forma de data ou ilegível: sem espera pedida; vale a repetição normal.
- O conector se limita ao mesmo número. A chamada que não consegue vez dentro do prazo de 10 s sai como
  `ProviderUnavailableException`, sem ir ao provedor.

## 6. Webhook

O provedor chama `POST /api/v1/webhooks/simulado`. O aviso **não traz dado**: diz que há algo a buscar, e o FinTrack consulta as rotas
da seção 3.

### 6.1 Corpo

| Campo | |
|---|---|
| `eventId` | id do evento, único no provedor; o reenvio repete o mesmo |
| `type` | `transactions.available` (há transação nova ou mudada) ou `connection.changed` (o estado mudou; consultar a 3.2) |
| `connectionId` | a conexão no provedor |
| `occurredAt` | instante em que aconteceu |

Os quatro são obrigatórios; campo a mais é ignorado. Os avisos podem chegar repetidos e fora de ordem.

### 6.2 Assinatura

Cabeçalho único `X-Signature: t=<epoch>,v1=<hex>`, na forma exata `^t=[0-9]{1,12},v1=[0-9a-f]{64}$`.

- `t`: instante da assinatura, em segundos desde 1970, UTC.
- `v1`: HMAC-SHA256, em hexadecimal minúsculo, dos bytes de `t` (como está no cabeçalho), um ponto e o **corpo cru**, tal como recebido.
- Chave: os bytes em UTF-8 do valor de `FINTRACK_WEBHOOK_SECRET_SIMULADO`, sem decodificar.
- **Rotação:** quem recebe aceita também `FINTRACK_WEBHOOK_SECRET_SIMULADO_PREVIOUS`, se preenchida. O provedor assina com um só.
- **Janela:** diferença de até 300 s entre `t` e o relógio de quem recebe, para trás ou para a frente, vale; 301 s, não.
- Cabeçalho ausente, repetido ou fora da forma, assinatura que não confere e instante fora da janela são `InvalidSignatureException`. Só
  depois disso o corpo é lido; ilegível, sem campo ou de `type` desconhecido, é `InvalidPayloadException`.

### 6.3 Respostas e reenvio

| Resposta do FinTrack | Quando | O provedor |
|---|---|---|
| 202 | evento novo | dá por entregue |
| 200 | `eventId` já visto | dá por entregue |
| 400 `request-rejected` | assinado, mas ilegível | não reenvia |
| 401 `unauthenticated` | assinatura ou janela; os três motivos têm o mesmo corpo | não reenvia |
| 404 `not-found` | provedor desconhecido ou inativo | não reenvia |
| 413 `content-too-large` | corpo acima de 256 KiB | não reenvia |
| 429 `rate-limited` | mais de 60 recusas de assinatura do IP num minuto | reenvia |
| 503 `provider-unavailable`, outro 5xx ou nenhuma resposta em 10 s | nada foi recebido | reenvia |

O reenvio leva o mesmo corpo, com `t` e assinatura novos, depois de 1, 5 e 30 min e então de hora em hora, por até 24 h.

## 7. Os stubs

- **Arquivo e uso:** mapeamentos do WireMock na pasta citada no topo, os mesmos no teste e no compose. Falha (429, 500, atraso, corte, corpo
  quebrado) é montada por cada teste, e não fica na pasta: a demonstração não falha sozinha.
- **`connectionId`** deriva da `clientReference` recebida, no formato `sim-<clientReference>`: `(provider, provider_connection_ref)` é único
  no banco, e um id fixo impediria a segunda conexão.
- **Aprovação imediata:** não há tela do provedor. O `handoff` é `REDIRECT` com o próprio `returnUrl`, e a primeira consulta já responde
  `ACTIVE`, com prazo distante. O teste que precisa de `PENDING`, `EXPIRED` ou `REVOKED` monta o seu.
- **Dados fixos:** pelo menos uma conta-corrente e um cartão, e duas páginas de transações com datas fixas no passado. O stub ignora
  `since`; o teste confere o `since` **enviado**. Assim, sincronizar de novo não muda nada.
- **O que o stub não confere:** o valor das credenciais nem o limite de chamadas. Exige só os cabeçalhos da seção 2 presentes.
- **O simulador não envia webhook.** Quem envia é o teste ou o `smoke.sh`, assinando com o segredo do ambiente.
- **Sem segredo nem dado de pessoa:** token e credencial dos stubs começam com `exemplo-`, e nomes, contas e estabelecimentos são inventados.
  Segredo de assinatura nunca fica na pasta: o teste gera o seu na hora.
