---
id: M-0064
titulo: Iniciar, listar e ver conexões bancárias, com consentimento conferido e credencial cifrada
origem: docs/fases/fase-3.md, seção «M-0064», com as seções 3, 5.1 e 8 e a decisão D2 (aprovadas pelo Arthur em 2026-12-30)
status: fechada
expectativa_commit: f684648
ultimo_commit: 1fdc24e
arquivos:
  - backend/src/main/java/com/fintrack/integrations/api/**
  - backend/src/main/java/com/fintrack/integrations/application/**
  - backend/src/main/java/com/fintrack/integrations/infrastructure/connections/**   # fiação, JDBC e expurgo
  - backend/src/main/resources/db/migration/V17__*.sql
  - backend/src/main/resources/messages.properties
  - backend/src/main/resources/messages_pt_BR.properties
  - docs/artifacts/api.yml          # por `task api:export`
  - docs/artifacts/schema.yml
  - docs/security.md               # ampliado em 2026-12-30: só as quatro linhas da matriz de rotas, que o `security-secoes.sh` cobra
fora_do_escopo:
  - "Portas, tipos do domínio e adaptador (`integrations.domain`, `aggregator`): prontos (M-0059, M-0060)"
  - "`fetchStatus`, sincronização, contas e transações: M-0065 a M-0067. Depois do `POST`, a conexão fica `PENDING`"
  - "`reconnect`, `DELETE`, revogação no provedor, varredura e expiração da `PENDING` em 24 h: M-0069"
  - "Webhook: M-0068. Telas: front da fase"
  - "`users`, `accounts`, `shared`, `security`, `auth`: nada muda. A exportação já acha a tabela pelo `user_id`, e a instituição é conferida pela chave estrangeira"
  - "`docker-compose.yml`, `.env.example`, `Taskfile.yml`, `README.md`: da M-0063, em paralelo"
  - "O texto de `docs/security.md` (fora a matriz de rotas) e `docs/integrations.md`: M-0074"
testes:
  - backend/src/test/java/com/fintrack/integrations/application/ConexaoServiceTest.java
  - backend/src/test/java/com/fintrack/integrations/api/ConexoesWebTest.java
  - backend/src/test/java/com/fintrack/integrations/ComAgregador.java
  - backend/src/test/java/com/fintrack/integrations/Conexoes.java
  - backend/src/test/java/com/fintrack/integrations/ConexoesE2E.java
  - backend/src/test/java/com/fintrack/integrations/ConexoesSemAgregadorE2E.java
  - backend/src/test/java/com/fintrack/integrations/ConexaoConcorrenteIT.java
  - backend/src/test/java/com/fintrack/integrations/CredencialNoBancoIT.java
  - backend/src/test/java/com/fintrack/integrations/contrato/AgregadorDeTeste.java
  - backend/src/test/java/com/fintrack/migration/IndicesERestricoesIT.java
  - backend/src/test/java/com/fintrack/users/LgpdColetaIT.java
  - backend/src/test/java/com/fintrack/users/LgpdExpurgoIT.java
  - backend/src/test/java/com/fintrack/security/MatrizDeAutorizacao.java
  - backend/src/test/java/com/fintrack/security/PreparosDaMatriz.java
  - backend/src/test/java/com/fintrack/security/MatrizDeAutorizacaoE2E.java
  - backend/src/test/java/com/fintrack/contract/ExemplosDeErroReaisE2E.java
  - backend/src/test/java/com/fintrack/shared/web/AcceptNaoAtendidoWebTest.java   # ampliado em 2026-12-30: lista toda rota
  - backend/src/test/java/com/fintrack/contract/ContratoPublicadoTest.java            # idem: lista todo campo que se omite
artefatos:
  - docs/artifacts/api.yml
  - docs/artifacts/schema.yml
regras: [1, 2]
---

## O quê
Com o consentimento `BANK_SHARING`, a pessoa começa uma conexão (`POST /bank-connections`), recebe o `handoff` uma única vez e
a vê em `GET /bank-connections` e `/{id}`; a credencial só existe cifrada no banco.

## Por quê
Fase 3, M-0064. As portas, o cofre (M-0059) e o conector (M-0060) existem, e nada os chama: não há tabela, caso de uso nem rota.
M-0065 a M-0069 dependem de `bank_connections`.

## Como

### V17: `bank_connections`
| Coluna | Tipo | |
|---|---|---|
| `id`, `user_id` | `uuid NOT NULL` | PK; FK para `users` (`restrict`) |
| `institution_id` | `uuid` | FK para `institutions` (`restrict`) |
| `provider` | `text NOT NULL` | `CHECK` com a forma do `ProviderId` |
| `provider_connection_ref` | `text` | |
| `status` | `text NOT NULL` | `CHECK` nos cinco estados |
| `status_reason` | `text` | `CHECK ^[A-Z][A-Z_]{1,49}$`; obrigatório em `ERROR` |
| `credentials_enc`, `credentials_key_id` | `bytea`, `text` | os dois ou nenhum |
| `consent_expires_at`, `last_synced_at`, `next_sync_at` | `timestamptz` | |
| `sync_token`, `sync_locked_until` | `uuid`, `timestamptz` | a vez da 5.1: os dois ou nenhum |
| `sync_again` | `boolean NOT NULL DEFAULT false` | |
| `sync_requested_at` | `timestamptz` | o limite do `/sync` |
| `sync_failures`, `sync_skipped_items` | `integer NOT NULL DEFAULT 0` | `>= 0` |
| `created_at`, `updated_at`, `created_by`, `version`, `deleted_at` | como nas demais «aud»+«sd» | |

Índices: único `(provider, provider_connection_ref)`; único `(user_id, provider, institution_id) NULLS NOT DISTINCT WHERE
status = 'PENDING' AND deleted_at IS NULL`; `(user_id, created_at, id)`; `(institution_id)`; `(next_sync_at) WHERE status = 'ACTIVE'`.

### Camadas (os testes compilam contra isto)
- `application.port.in`: `ConnectionView(id, institutionId, provider String, status, statusReason, consentExpiresAt, lastSyncedAt,
  createdAt)`; `StartConnection.start(Command(userId, institutionId, ip)) → Result(connection, handoff)`;
  `ListConnections.list(userId, status ou nulo, PedidoDePagina) → Pagina`; `FindConnection.find(userId, id) → Optional`;
  `ListProviders.providers() → List<ProviderId>`.
- `application.port.out.ConnectionStore`: `insert(userId, ConnectionView)` (duplicada → `ConflitoException`; instituição
  inexistente → `CampoInvalidoException("institutionId", "validation.instituicao")`); `saveStart(id, ref, EncryptedCredential,
  quando) → boolean` (só em `PENDING`; ref e credencial podem ser nulas); `changeStatus(id, de, para, motivo, quando) → boolean`;
  `find`; `list`.
- `application.ConnectionService(ConnectionStore, Optional<BankConnector>, Optional<CredentialCipher>, ListConsents,
  FindActiveUser, TrilhaDeAuditoria, Outbox, Clock, TransactionOperations, URI returnUrl)` implementa as quatro portas de entrada.
- `api.BankConnectionController` e `api.IntegrationProviderController`.
- A fiação fica em `infrastructure.connections`: o `AgregadorDeTeste` varre `integrations.infrastructure` sem banco e exclui só
  esse subpacote. O perfil `openapi` sobe sem banco, como nos outros módulos.

### `POST`: duas transações
1. Forma do corpo (400). Sem conector **ou** sem cofre: 503, nada gravado.
2. **T1:** usuário `ACTIVE` e `BANK_SHARING` `GRANTED` (senão 409); grava `PENDING`, trilha e evento. Commit.
3. `startConnection` **fora** de transação, com o nosso id, a instituição e `returnUrl` = `fintrack.app.base-url` + `/conexoes`.
4. **T2, se o provedor aceitou:** confere de novo usuário e consentimento; grava referência e credencial cifrada com o id da conexão.
   Se um dos dois caiu no meio: grava as duas e passa a `REVOKED` (`CONSENT_WITHDRAWN`), 409, sem `handoff`. Se a linha já não
   está `PENDING`: 409, sem mexer.
5. **T2, se a porta lançou:** `ERROR` com motivo, trilha e evento; 503.

| Erro da porta | `status_reason` | Resposta |
|---|---|---|
| `ProviderUnavailableException` (queda, 5xx, 429) | `PROVIDER_UNAVAILABLE` | 503 `provider-unavailable` |
| `InvalidPayloadException` (inclui o pedido ou a instituição recusados pelo provedor) | `PROVIDER_INVALID_RESPONSE` | 503 |
| `ConsentExpiredException`, `ConsentRevokedException` | `PROVIDER_REJECTED` | 503 |

Se a T2 falha pelo nosso banco, a resposta é o 500 de sempre e a linha fica `PENDING`, sem referência, até a M-0069 a expirar.

### Trilha e outbox
`BANK_CONNECTION_CREATED` e `BANK_CONNECTION_STATUS_CHANGED`, entidade `bank_connection`, com `status`, `previousStatus`, `reason` e
`provider` como texto. `OutboxEvent("BankConnection", id, "BankConnectionStatusChanged", {connectionId, userId})`, inclusive na
criação. Sempre na transação da mudança.

### Leitura e LGPD
- Item: `id, institutionId, provider, simulated, status, statusReason, consentExpiresAt, lastSyncedAt, createdAt`. O 201 acrescenta
  `handoff {type, url ou token, expiresAt}`. Referência e credencial não têm campo. `simulated` é `provider = simulado`.
- Lista: `status`, `sort=createdAt[,asc|desc]` (padrão `desc`, desempate por `id`), `page`, `size`.
- `GET /integrations/providers`: vetor `[{id, simulated}]`; vazio sem agregador. Os `GET` não dependem de conector nem de cofre.
- Exportação: sai sozinha, sem `credentials_enc` (`bytea`) e sem `sync_token` (nome). Expurgo: ouvinte de `AccountPurging` apaga as
  conexões da pessoa, na transação de quem publica.

Códigos de erro: nenhum novo (ADR-0004). Mensagens novas: só as `openapi.*`, nos dois bundles.

## Pronto quando
- [x] Os testes de `testes:` passam (vermelhos em `expectativa_commit`)
- [x] Com o simulado, `POST` devolve 201 com `handoff`, e nenhuma coluna traz a credencial em claro
- [x] Sem agregador, a aplicação sobe: `providers` vazio, `POST` 503, `GET` normal
- [x] `task test`, `task test:it`, `task test:e2e`, `task lint` e `task api:check` verdes; `docs/artifacts/schema.yml` com a V17
- [x] `task mutation:diff` mede `integrations` (já está no alcance) com ≥ 70%

**Entra na `main`** depois da V15 e da V16. **Referência:** não houve; o disco está curto, e a ordem das transações e a corrida
são observáveis pelo vermelho.

## Varredura do raio

| Busca (em `backend/src`, `tests/`, `Taskfile.yml`) | Achado | Destino |
|---|---|---|
| `grep -rn ComponentScan backend/src/test/java` | `AgregadorDeTeste` varre `integrations.infrastructure` sem banco | exclui `infrastructure.connections` (`testes:`) |
| `grep -rln api.yml` nos testes | `ExemplosDeErroReaisE2E` cria o recurso prévio de toda rota pela matriz | ganha o agregador (`testes:`) |
| `MatrizDeAutorizacao`, `PreparosDaMatriz` | toda rota precisa de linha; a criação precisa de agregador | quatro linhas, `MatrizDeAutorizacaoE2E` com o agregador |
| `grep -rln user_id` nos testes | `LgpdColetaIT` e `LgpdExpurgoIT` reprovam tabela com `user_id` não semeada | semeadas (`testes:`) |
| `EsquemaDocumentadoTest` | migration nova exige `schema.yml` | `arquivos:` |
| `grep -rn recurrences tests Taskfile.yml`; `ls frontend` | nenhuma lista de tabela ou rota fora do Java; não há cliente gerado | nada |
| `MigracaoSobreDadosIT` | a V17 só cria tabela | nada |
| comportamento antigo | não há: rotas e tabela são novas; nenhum texto muda | nada |

## Casos: o que provam e o que matam
Cada caso traz `prova:` e `mata:` no próprio teste.

## Gate (para o Arthur)
Escrito pela recomendada (**R**) de cada um.

| # | Pergunta | **R** | Alternativa |
|---|---|---|---|
| G1 | Endereço de volta do `handoff` | Montado no servidor (`base-url` + `/conexoes`); o corpo não o aceita, e não há redirecionamento aberto | o cliente manda, com lista de endereços permitidos |
| G2 | Consentimento retirado ou exclusão pedida no meio | Nasce `REVOKED`, guarda a credencial para a M-0069 revogar no provedor, 409 | deixar `PENDING` e devolver o `handoff`; ou descartar a credencial, que deixaria o consentimento aberto no provedor |
| G3 | 429 do provedor | 503 sem `Retry-After`, como as outras falhas | 503 com `Retry-After`, que pede mudança em `shared.problem` |
| G4 | Limite de conexões ou tentativas por pessoa | **Nenhum nesta ficha.** O índice segura o clique duplo e o circuito, o provedor fora. Fica a dívida: linhas `ERROR` se acumulam, e só a M-0069 traz o `DELETE` | teto de N conexões não revogadas (409), que prenderia a pessoa até a M-0069; ou cota por hora (429), que mexe em `auth` |
| G5 | `provider_connection_ref` e `credentials_key_id` na exportação | Saem: são dado da conta da pessoa e não dão acesso sem a credencial. Nas rotas de conexão nunca saem | tirar da exportação, o que amplia a ficha para `users` |
| G6 | O evento leva `userId` além do id da conexão | Sim: são ids, e a notificação da Fase 4 precisa do dono. O estado o consumidor lê | só `connectionId` |
| G7 | Criação (`PENDING`) publica evento | Sim, «toda transição publica» | só a partir da primeira mudança |

**Consequência conhecida, sem mudar o plano:** quem perde o `handoff` (fecha a aba) recebe 409 para a mesma instituição até a
`PENDING` expirar (M-0069). Devolver um `handoff` novo para a `PENDING` existente seria mudança do plano.

**Gate de 2026-12-30:** seguiram as recomendadas, sob a autorização geral do Arthur. A dívida da G4 vai para a M-0069.

## Sem cobertura
- `GET` e `POST` com cofre configurado e sem agregador (o `ConexaoServiceTest` cobre a regra; a partida, não).
- O expurgo ou o `DELETE` no meio de um `POST`: não há como chegar lá antes da M-0069.
- Instituição recusada com código próprio: o contrato simulado não tem; cai em `invalid_request`.
- Desempate por `id` com `created_at` igual: o relógio de teste anda a cada leitura.

## Confronto
_Preenchido pelo `qa-tester` depois do diff. Nunca por quem implementou._

### Confronto, 2026-12-30 (`f684648`..`1fdc24e`): **CONFORME**

O código cumpre o «Como» e o diff não altera teste. Há um erro da expectativa, causa proposta **`E`**, corrigido aqui: dois
testes que listam tudo ficaram de fora. `AcceptNaoAtendidoWebTest` ganhou os dois controllers e as quatro rotas;
`ContratoPublicadoTest` ganhou em `OMITIVEIS` os campos omitidos quando nulos (padrão do repositório, `NON_NULL`).

**Conferido**
- 584 casos verdes com os novos: `ArchitectureRulesTest`, contrato, serviço, fatia, concorrência, ponta a ponta e credencial no
  banco. Depois, `IndicesERestricoesIT` e LGPD. `cover`, `mutation:diff`, `lint` e `api:check` ficam com o loop principal.
- Segredo: `handoff`, referência e credencial fora de log, trilha, outbox, erro, `toString()` das respostas e `api.yml`; os erros
  da porta não têm causa.
- Sem agregador nem cofre a aplicação sobe; o `GET` não depende deles.

**Casos acrescentados**
- A linha muda enquanto o provedor responde (estado ou exclusão): 409 sem gravar; com o provedor falhando, o estado do outro fica.
- O provedor dá a referência de outra conexão: 500, sem a referência no log, e a linha fica `PENDING` sem credencial.
- Excluída não é lida nem contada; desempate por `id` nas duas ordens (saiu de «Sem cobertura»).
- Sem transição, não há trilha nem evento.

**Mutantes**, um por vez, todos mortos: começo gravado sem conferir o estado; estado mudado sem conferir o de origem; violação
relançada com o texto do banco; lista e leitura sem `deleted_at`; desempate invertido; trilha sem transição; recusa da segunda
transação virando 201; expurgo sem o ouvinte. Os demais `mata:` declarados não foram aplicados.

**Lacunas, sem defeito contra o que está escrito** (salvo onde dito, vistas na leitura, sem medir)
- Consentimento retirado ou exclusão pedida **entre** a conferência e o commit da segunda transação (leitura sem trava): a linha
  fica `PENDING` com credencial, e o `handoff` é entregue. Quem conserta é a varredura da M-0069.
- O `POST` prende uma thread do servidor enquanto o provedor responde. Não há limite por pessoa (G4), e cada uma tem até 9
  pendentes em voo; pela conta, cerca de 23 contas ocupariam as 200 threads. O circuito não corta resposta lenta com sucesso.
- As violações do `insert` são reconhecidas pelo nome da restrição entre aspas. Um Postgres com mensagens em francês ou alemão
  usa outras aspas, e o 409 e o 400 virariam 500. Não reproduzido: a imagem usada só responde em inglês. O nome vem pronto em
  `ServerErrorMessage.getConstraint()`.
- `{"institutionId":""}` responde 201 sem instituição (medido), e o contrato diz UUID ou nulo.
- Com conector e sem cofre, `providers` lista o agregador e o `POST` é 503.

**Para as próximas**
- **M-0065:** com `accounts.bank_connection_id`, o expurgo das contas tem de vir antes; os ouvintes de `AccountPurging` não têm
  ordem.
- **M-0067:** conferir usuário e consentimento antes de chamar o provedor; a `PENDING` pode não ter referência nem credencial; não
  logar `ConnectionStart`, cujo `toString()` leva a referência.
- **M-0069:** a varredura inclui as `PENDING` com credencial. Se a segunda transação falha, o que o provedor emitiu se perde; o
  `DELETE` de uma `PENDING` em voo faria o mesmo (`saveStart` falso descarta a credencial) e precisa revogar lá. A `PENDING`
  presa, inclusive pela referência repetida, dá 409 na instituição até expirar.

**Suíte completa, loop principal (2026-12-30), com a M-0063 junto:** `task lint`, `task cover` (3230 testes de unidade e 1164 de
integração e E2E), `task api:check` e `task mutation:diff` (883 de 964, 92%, com a Fase 2 no diff) verdes; `gitleaks` sobre o
histórico, sem achado.
