---
id: M-0068
titulo: Receber o webhook do provedor uma vez só e levar o aviso até a conexão
origem: docs/fases/fase-3.md, seção «M-0068», com as seções 1, 5.3 a 5.5, 6 (D2 e D8) e 8 (aprovadas pelo Arthur em 2026-12-30)
status: fechada
expectativa_commit: 4690226
ultimo_commit: 77a5a25
arquivos:
  - backend/src/main/java/com/fintrack/integrations/api/**
  - backend/src/main/java/com/fintrack/integrations/application/**
  - backend/src/main/java/com/fintrack/integrations/domain/WebhookStatus.java
  - backend/src/main/java/com/fintrack/integrations/domain/port/InvalidSignatureException.java
  - backend/src/main/java/com/fintrack/integrations/domain/port/VerifiedWebhook.java
  - backend/src/main/java/com/fintrack/integrations/infrastructure/webhook/**        # fiação, JDBC, consumidor, expurgo
  - backend/src/main/java/com/fintrack/integrations/infrastructure/connections/**    # LinkedConnections e o expurgo LGPD
  - backend/src/main/java/com/fintrack/integrations/infrastructure/aggregator/simulado/SimuladoWebhookVerifier.java
  - backend/src/main/java/com/fintrack/security/SecurityConfig.java
  - backend/src/main/java/com/fintrack/auth/application/**                           # só a porta da cota de recusas
  - backend/src/main/java/com/fintrack/auth/infrastructure/ratelimit/**
  - backend/src/main/java/com/fintrack/shared/messaging/ConsumidorConfig.java        # G7
  - backend/src/main/resources/db/migration/V20__*.sql
  - backend/src/main/resources/application.yml
  - backend/src/main/resources/application-test.yml
  - backend/src/main/resources/messages.properties
  - backend/src/main/resources/messages_pt_BR.properties
  - docs/artifacts/api.yml          # por `task api:export`
  - docs/artifacts/schema.yml
  - docs/security.md               # só a linha da matriz de rotas, que o `security-secoes.sh` cobra
fora_do_escopo:
  - "Sincronização, consumidor de `integrations.sync-requested`, contas e transações: M-0067. O E2E 3 e «broker fora até a transação aparecer» fecham na última entre as duas"
  - "Reconciliação, replay de `FAILED` e `maintenance`: M-0070. `reconnect`, `DELETE` e revogação no provedor: M-0069"
  - "`shared.outbox`: o relay segue genérico. `integrations.domain.port.WebhookVerifier`: assinatura do método não muda"
  - "`docker-compose.yml`, `.env.example`, `Taskfile.yml`: nenhuma variável nova. A cota é constante e o segredo já existe (M-0060)"
  - "O texto de `docs/security.md` e `docs/integrations.md`: M-0074"
testes:
  - backend/src/test/java/com/fintrack/integrations/Webhooks.java
  - backend/src/test/java/com/fintrack/integrations/WebhookE2E.java
  - backend/src/test/java/com/fintrack/integrations/WebhookConcorrenteIT.java
  - backend/src/test/java/com/fintrack/integrations/WebhookFilaIT.java
  - backend/src/test/java/com/fintrack/integrations/WebhookComBancoForaIT.java
  - backend/src/test/java/com/fintrack/integrations/WebhookComRabbitForaIT.java
  - backend/src/test/java/com/fintrack/integrations/WebhookComRedisForaIT.java
  - backend/src/test/java/com/fintrack/integrations/ConexoesSemAgregadorE2E.java
  - backend/src/test/java/com/fintrack/integrations/api/WebhookWebTest.java
  - backend/src/test/java/com/fintrack/integrations/application/WebhookReceptionServiceTest.java
  - backend/src/test/java/com/fintrack/integrations/application/WebhookProcessingServiceTest.java
  - backend/src/test/java/com/fintrack/integrations/contrato/AgregadorDeTeste.java        # a fiação nova precisa de banco: fora da varredura
  - backend/src/test/java/com/fintrack/integrations/contrato/WebhookVerifierContrato.java # instante assinado e motivo da recusa
  - backend/src/test/java/com/fintrack/integrations/domain/port/PortasDoConectorTest.java # componente `signedAt`
  - backend/src/test/java/com/fintrack/auth/infrastructure/ratelimit/RecusasEmMemoriaTest.java
  - backend/src/test/java/com/fintrack/shared/messaging/RetryEDlqIT.java                  # G7
  - backend/src/test/java/com/fintrack/shared/messaging/TopologiaIT.java                  # o listener roubaria o que o teste lê
  - backend/src/test/java/com/fintrack/shared/web/AcceptNaoAtendidoWebTest.java           # lista toda rota
  - backend/src/test/java/com/fintrack/security/MatrizDeAutorizacao.java                  # rota nova, `PUBLICO`
  - backend/src/test/java/com/fintrack/security/MatrizDeAutorizacaoTest.java              # lista das públicas de produto
  - backend/src/test/java/com/fintrack/security/MatrizDeAutorizacaoE2E.java               # sem assinatura é 401, não 400
  - backend/src/test/java/com/fintrack/contract/OpenApiCompletudeIT.java                  # pública que declara 401
  - backend/src/test/java/com/fintrack/contract/ExemplosDeErroReaisE2E.java               # exemplos provocados por assinatura
  - backend/src/test/java/com/fintrack/migration/IndicesERestricoesIT.java
  - backend/src/test/java/com/fintrack/users/LgpdColetaIT.java                            # tabela com `user_id`
  - backend/src/test/java/com/fintrack/users/LgpdExpurgoIT.java
  - backend/src/test/java/com/fintrack/accounts/infrastructure/OrdemDoExpurgoTest.java   # junção com a M-0065: os avisos somam um segundo delete no expurgo
artefatos:
  - docs/artifacts/api.yml
  - docs/artifacts/schema.yml
regras: [1, 2]
---

## O quê
`POST /api/v1/webhooks/{provider}` guarda cada aviso assinado uma vez só (202; repetido 200), recusa o resto sem gravar nada,
e um consumidor liga o aviso à conexão: pede a sincronização ou consulta o estado dela.

## Por quê
Fase 3, M-0068. O verificador (M-0060), a fila `integrations.webhook-received` (M-0061) e as conexões (M-0064) existem, e nada
os liga: não há rota, tabela nem consumidor.

## Como

### Borda, na ordem da 5.3
404 (provedor que não é o ligado, ou nenhum) → 429 (IP sem cota; corpo não lido) → leitura de no máximo 256 KiB + 1 byte, com
ou sem `Content-Length` (413) → assinatura sobre os bytes (401; o mesmo corpo para cabeçalho, assinatura e janela) → JSON
(400 `request-rejected`) → evento e outbox numa transação, `ON CONFLICT DO NOTHING` (202; repetido 200; corpo vazio).
Banco fora: 503. Qualquer `Content-Type` é aceito; a rota entra em `SecurityConfig.PUBLICAS` e não passa por outra cota.

- Cota: **60 recusas de assinatura por minuto e por IP**, reposição contínua. `auth.application.port.in.LimiteDeRecusasDoWebhook`
  (`exigir(ip)` não gasta; `contar(ip)`), no Redis com a queda para a memória de sempre; a reserva é
  `RecusasEmMemoria(Clock, maxChaves)`.
- Métrica: `fintrack.webhook.recusas{provider, motivo = cabecalho|assinatura|janela|corpo}`; `provider` vem do verificador,
  nunca da URL.

### V20: `webhook_events`
`id uuid` PK; `provider text` e `external_event_id text` (`CHECK` com a forma dos ids), únicos juntos; `bank_connection_id` e
`user_id` (FK `restrict`, os dois ou nenhum); `signed_at`, `received_at timestamptz NOT NULL`; `payload jsonb NOT NULL` com
`eventId`, `type` (nome do enum), `connectionId`, `occurredAt`; `status` nos cinco valores; `attempts integer NOT NULL DEFAULT 0`
(`>= 0`); `last_error text` (só nome de classe). Sem colunas de auditoria. Índices: `(status, received_at)`, `(received_at)`,
`(bank_connection_id)`, `(user_id)`.

- Retenção (D8): job com trava apaga o que chegou há mais de 90 dias, em qualquer estado (`fintrack.integrations.webhook.purge-cron`,
  `-` no perfil de teste).
- LGPD: a exportação acha a tabela pelo `user_id`; o expurgo da conta apaga os avisos dela **antes** das conexões. Aviso nunca
  ligado não tem dono e sai pelos 90 dias.

### Consumidor (`integrations.webhook-received`)
Mensagem: `{webhookEventId}`. Cada entrega soma `attempts` no banco, em transação própria, e passa `RECEIVED` a `PUBLISHED`.
Evento ausente, `PROCESSED` ou `IGNORED`: ack. Conexão desconhecida: repete; na 5ª, `IGNORED` sem DLQ.
Conexão `REVOKED`: `PROCESSED` sem mais nada.

- `transactions.available`: `OutboxEvent("BankConnection", id, "integrations.sync-requested", {connectionId, userId})`. É a porta
  para a M-0067; não há consumidor até ela.
- `connection.changed`: `fetchStatus` **fora** de transação; aplica pela M-0059, com gravação condicional ao estado lido antes
  (perdeu: repete), trilha e `BankConnectionStatusChanged` na mesma transação, ator = dono. Foi a `ACTIVE`: pede a sincronização.

| Provedor diz | Vira |
|---|---|
| `ACTIVE` | `ACTIVE` |
| `EXPIRED` (ou `ConsentExpiredException`) | `EXPIRED`; de `PENDING`, `ERROR`; motivo `CONSENT_EXPIRED` |
| `REVOKED` (ou `ConsentRevokedException`) | `REVOKED`, motivo `PROVIDER_REVOKED`, credencial apagada |
| `PENDING`, `ERROR`, ou transição fora do diagrama | não muda; sem trilha nem evento |

Provedor fora: retry e DLQ; `FAILED` na 5ª, com o nome da classe. Resposta inválida: DLQ direto, `FAILED`.

**Emenda de 2026-12-30 (confronto):** `connection.changed` com o estado igual ao gravado e prazo de consentimento diferente grava
só o prazo novo, sem trilha nem evento; o motivo e a credencial ficam.

### Camadas (os testes compilam contra isto)
`port.in`: `ReceiveWebhook {boolean accepts(provider); Receipt receive(provider, WebhookHeaders, byte[])}`,
`ProcessWebhook {process(UUID)}`, `PurgeWebhookEvents {int purge()}`. `port.out`: `WebhookStore {insert(id, provider,
VerifiedWebhook, receivedAt); Optional<Pending> startAttempt(id); link(id, connectionId, userId); finish(id, status, error);
int deleteReceivedBefore(cutoff)}` e `LinkedConnections {findByRef; update(id, from, to, reason, consentExpiresAt, when)}`.
`WebhookReceptionService(Optional<WebhookVerifier>, WebhookStore, Outbox, Clock, TransactionOperations, MeterRegistry)`,
`WebhookProcessingService(WebhookStore, LinkedConnections, Optional<BankConnector>, Optional<CredentialCipher>,
TrilhaDeAuditoria, Outbox, Clock, TransactionOperations)`, `api.WebhookController`. `VerifiedWebhook` ganha `signedAt`;
`InvalidSignatureException(Reason HEADER|SIGNATURE|WINDOW)`.

## Pronto quando
- [x] Os testes de `testes:` passam (vermelhos em `expectativa_commit`)
- [x] E2E 4 em `task test:e2e`: repetido 200, um evento e uma publicação; pedido recusado não deixa linha
- [x] `task test`, `task test:it`, `task test:e2e`, `task lint` e `task api:check` verdes; `schema.yml` com a V20
- [x] `task mutation:diff` mede `integrations` e `auth` (já no alcance) com ≥ 70%

**Entra na `main`** depois da M-0065 (V18) e da M-0066 (V19). O Flyway não reclama do buraco em banco novo, que é o dos testes,
e nenhum teste exige versões seguidas; um banco que aplicasse a V20 antes reprovaria depois no `validate`.

**Referência:** houve, só da recepção (leitura com teto e concorrência), num clone fora da árvore: esses casos ficaram verdes.

## Varredura do raio

| Busca (em `backend/src`, `tests/`, `Taskfile.yml`, `docs/security.md`) | Achado | Destino |
|---|---|---|
| `grep -rn 'bank-connections\|bank_connections'` | as listas que a rota e a tabela da M-0064 mexeram | matriz, `Lgpd*`, `IndicesERestricoesIT`, `security.md` |
| `grep -rn PUBLICAS` e `publicas` | três testes listam rota pública | `testes:` |
| `grep -rn webhook-received` | `TopologiaIT` lê a fila que ganha consumidor | `testes:` |
| `grep -rn 'new VerifiedWebhook\|new InvalidSignatureException'` | um teste, o simulado | `testes:`, `arquivos:` |
| `grep -rn ComponentScan` | `AgregadorDeTeste` sobe `integrations.infrastructure` sem banco | exclui `webhook` |
| `ContratoPublicadoTest` | lista campo que se omite; a rota não tem corpo de resposta | nada |
| `PitAlcanceTest`, `Taskfile.yml` | `integrations` e `auth` já medidos | nada |
| comportamento antigo | rota, tabela e consumidor novos; muda só a forma de `VerifiedWebhook` e da exceção | coberto acima |

## Casos: o que provam e o que matam
Cada caso traz `prova:` e `mata:` no próprio teste.

## Perguntas do gate
A ficha e os testes seguem a recomendada (**R**).

| # | Pergunta | **R** e motivo | Alternativa |
|---|---|---|---|
| G1 | A M-0067 não existe: como pedir a sincronização? | O comando `integrations.sync-requested` no outbox: a fila já existe (M-0061) e nada se inventa | porta Java que a M-0067 implementa, com um vazio até lá |
| G2 | Quem pede sincronização | Todo aviso de transações de conexão não `REVOKED`, e a transição para `ACTIVE`: quem filtra estado é o consumidor da M-0067 | o webhook filtrar por `ACTIVE`, duplicando a regra |
| G3 | `signed_at` do DER, que o `VerifiedWebhook` não traz | Campo `signedAt` no retorno do verificador: mantém o DER. A nota da D2 lista «id, tipo, referência e instante», e o `tech-lead` pode anotar | tirar a coluna, o que é mudança de ADR |
| G4 | Quem grava `PUBLISHED` (ADR-0001, seção 5: o relay) | O consumidor, na primeira entrega: o relay é genérico e não conhece a tabela | gancho no `shared.outbox`; ou nunca gravar |
| G5 | Cota: onde e quanto | 60 recusas/min por IP, constante, Redis com reserva em memória, como as outras cotas; sem variável nova | por variável de ambiente, que mexe em compose e `.env.example` |
| G6 | O que o cliente barrado sofre | 429 antes de ler o corpo, mesmo com assinatura boa: é a ordem da 5.3. Atrás de proxy o IP é partilhado (dívida da M-0021) | conferir a assinatura do barrado |
| G7 | Consumidor cortado pelo desligamento na 5ª tentativa, com a interrupção engolida (o `ClienteHttp` faz isso) | O `recuperador` olha também a flag da thread: vale para todo consumidor, a M-0067 inclusive | cada consumidor pôr a `InterruptedException` na causa |
| G8 | `connection.changed` com provedor `PENDING`, `ERROR` ou fora do diagrama | Não muda nada: o aviso não traz motivo, e a sincronização e a reconciliação decidem `ERROR` | aplicar `ERROR` |

**Gate de 2026-12-30:** seguiram as recomendadas, sob a autorização geral do Arthur. A G3 e a G4 têm nota no ADR-0001, seção 5.

## Sem cobertura
- O E2E 3 e «broker fora até a transação aparecer»: ficam para a última entre M-0067 e M-0068.
- Comparação em tempo constante da assinatura: é da M-0060, não se observa por teste.
- Relê o usuário excluído ou sem consentimento no `connection.changed`: quem barra a sincronização é a M-0067; a transição é
  aplicada assim mesmo.
- O agendamento do expurgo (o cron em si): só o caso de uso é exercido.
- Nunca vistos verdes: consumidor, cota, quedas de banco, broker e Redis, expurgo LGPD e o ramo do webhook em
  `ExemplosDeErroReaisE2E` (só roda com os exemplos publicados no `api.yml`).

## Confronto
_Preenchido pelo `qa-tester` depois do diff. Nunca por quem implementou._

### 1º confronto, 2026-12-30: **DIVERGE** (`4690226`..`e3dc75d`)

Um defeito. O resto do «Como» está cumprido, o diff não altera teste e `task confrontar` dá CONFORME na parte mecânica.

**Defeito: banco que cai no meio da gravação responde 500, e não 503.** Causa proposta **`I`**. Se a conexão cai depois do `begin`,
o `insert` falha e o `rollback` também; a exceção do `rollback` (`JpaSystemException`, «Unable to rollback against JDBC
Connection») toma o lugar da do `insert`, e o `catch` de `WebhookReceptionService.receive` não a reconhece. Contraria a 5.3 e o
passo «Banco fora: 503». Nada é gravado, e o provedor reenviaria nos dois casos.

- Apareceu em `task test:it`, no caso da própria expectativa (`deve_responder_503_sem_guardar_nada_e_aceitar_o_reenvio`), que é
  intermitente: na rodada seguinte, da mesma classe, passou.
- Caso determinístico, vermelho: `WebhookComBancoForaIT.deve_responder_503_quando_a_conexao_cai_no_meio_da_gravacao` (um gatilho
  encerra a própria conexão no `insert`). Ficou verde num clone com `JpaSystemException` acrescentada ao `catch`. É só a prova: a
  camada de aplicação não deve importar o ORM, e a forma do conserto é de quem implementa.

**Gates**, com os casos deste confronto, menos o vermelho acima, escrito depois: `task test` (3284), `task lint`, `task test:e2e`
(526) e `task api:check` verdes; `task test:it` com 670 casos e 1 falha, a do defeito. `cover` e `mutation:diff` ficam com o loop
principal.

**Conferido**
- Ordem provedor, cota, tamanho e assinatura sobre os bytes crus; janela só depois da assinatura; 20 iguais dão um evento e uma
  publicação; rota pública só em `POST`; V20 com os índices; contrato da rota sem chave crua.
- Broker e Redis fora, consumidor (espera, `IGNORED`, DLQ, reentrega) e a flag de interrupção em `ConsumidorConfig`.

**Casos acrescentados**
- No banco: renovação do prazo sem transição (emenda acima, causa **`E`**, que sozinha não faria DIVERGE); gravação só a partir
  do estado lido, sem versão nova quando nada muda, motivo mantido; conexão excluída ou de outro provedor não é achada.
- Reentrega de aviso processado contra o banco; log da falha do provedor sem referência, id do evento, credencial nem texto dele.
- `toString()` do aviso pendente sem a referência; outro verbo na rota sem token é 401.
- Conta expurgada com um aviso dela em processamento.

**Mutantes**, um por vez num clone, restaurados com `sha256sum` conferido: 36 mortos.
- `WebhookWebTest`: ler tudo antes de medir; teto exclusivo; cota depois do corpo; recusa não contada; só o primeiro cabeçalho.
- `WebhookReceptionServiceTest`: qualquer provedor; publicar o repetido; todo erro como 503; gravação fora da transação.
- `WebhookProcessingServiceTest`: `== 5`; pendente vencida como `EXPIRED`; corrida ignorada; inválida repetida; revogada não
  barrada; texto em `last_error`; retenção de 91 dias; referência no `toString()`.
- `WebhookFilaIT`: sem gravar o prazo; `PUBLISHED` sem o `case`; sem o estado lido; credencial guardada; excluída achada; motivo
  apagado; versão nova sem mudança.
- Contrato do verificador: janela antes da assinatura; janela só para trás; primeiro cabeçalho.
- `RetryEDlqIT`: sem a flag; toda falha devolvida na parada. `RecusasEmMemoriaTest`: teto 61; `exigir` que gasta.
- `WebhookComRedisForaIT`: sem a reserva. `LgpdExpurgoIT`: avisos não expurgados. `WebhookE2E`: só `application/json`; verbo livre
  (sobrevivia à matriz de autorização; morre com o caso novo). `WebhookE2E` e `WebhookConcorrenteIT`: `insert` sem `on conflict`.
- Os demais `mata:` declarados não foram aplicados.

**Achado para decidir, sem contar como defeito: o processamento e o expurgo da conta podem entrar em deadlock.** Causa proposta
**`I`**. O expurgo trava o dono e depois apaga a conexão; o consumidor trava o aviso e a conexão e só então o dono, pelas chaves
estrangeiras (o comentário de `conclude` diz que a ordem é a do expurgo). Forçado no caso, com o aviso esperando mais de 1 s, o
banco desfez o **expurgo**: a conta ficou, com o `WARN` de sempre, e saiu na rodada seguinte, que é o que o caso exige. Com um
intervalo curto, o esperado é o banco desfazer o consumidor, que repete (lido, não medido). Travar o dono (`for share`) antes de
ligar o aviso evita o ciclo, provado num clone.

**Lacunas, sem defeito contra o que está escrito** (vistas na leitura, sem medir)
- A cota é consultada antes e contada depois: uma rajada simultânea do mesmo IP passa das 60.
- Duas entregas simultâneas do **mesmo** aviso: a que perde pode regravar `PUBLISHED` por cima de `PROCESSED`; a repetição corrige.
- `FiltroDoBearer` e `LogoutService` reconhecem a queda pela mesma lista de exceções e podem ter o mesmo defeito, anterior a esta
  ficha.
- O cron do expurgo segue sem prova.

### 2º confronto, 2026-12-31: **CONFORME** (conserto `77a5a25`)

Restrito ao conserto. A recepção trata a `UncategorizedDataAccessException`, de que a `JpaSystemException` é subclasse, como
banco fora, sem importar o ORM.

- O caso vermelho passou. `WebhookComBancoForaIT` rodou 5 vezes seguidas, mais uma na regressão, sem falha.
- `WebhookReceptionServiceTest` ganhou a não classificada entre as quedas, e prova que violação de integridade, mau uso da API, SQL
  inválido e erro de programa seguem sem virar 503.
- Mutante: sem a exceção nova, morrem o caso de unidade e o determinístico.
- Regressão numa rodada, 66 casos verdes: os da ficha que passam pela recepção, `ArchitectureRulesTest` e `SemMensagemSoltaTest`.
  `task lint` verde. `test`, `test:it`, `test:e2e` e `api:check` completos não foram repetidos aqui.

**Limite conhecido, decidido pelo loop principal: deadlock entre o processamento e o expurgo da conta.** A fila e o expurgo
repetem sozinhos, e travar o dono obrigaria `integrations` a ler a tabela de `users`, o que nenhum módulo faz hoje. O comentário
de `conclude` foi corrigido. Não conta como defeito; o caso do 1º confronto exige a saída da conta até a rodada seguinte.

**Lacuna** (lida, sem medir): uma falha não classificada que não seja queda também responde 503 nesta rota; o provedor reenvia.

**Junção com a M-0065 e a M-0066, 2026-12-31:** `ExpurgoDasConexoes` passou a fazer dois `delete`, e `OrdemDoExpurgoTest` agora
exige contas, avisos e conexões nessa ordem (morre sem o `@Order` das contas e com os `delete` trocados); 164 casos verdes, com os
`Webhook*`, `Lgpd*IT`, migração e esquema; a suíte inteira fica com o loop principal.

**Suíte completa, loop principal (2026-12-31), com a M-0065 e a M-0066 juntas:** `task cover` (3558 testes de unidade e 1257 de
integração e E2E), `task lint` e `task api:check` verdes. `task mutation:diff`, medida antes da junção: 89 de 119 (75%), 21 deles
em código que a medição não executa. `gitleaks` sobre o histórico, sem achado.
