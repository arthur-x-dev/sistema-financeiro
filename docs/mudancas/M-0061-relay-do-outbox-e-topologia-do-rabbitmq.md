---
id: M-0061
titulo: Publicar o outbox no RabbitMQ e declarar as filas com DLQ
origem: docs/fases/fase-3.md, seção «M-0061», com as seções 1, 2, 5.4 a 5.7 e as decisões D2 e D3
status: fechada
# expectativa_commit: o hash do commit `test(...)`, preenchido ao commitar a expectativa.
expectativa_commit: bed777a
ultimo_commit: fd69fc6
arquivos:
  - backend/src/main/java/com/fintrack/shared/outbox/**
  - backend/src/main/java/com/fintrack/shared/messaging/**
  - backend/src/main/resources/application.yml
  - backend/src/main/resources/application-test.yml
  - backend/pom.xml                  # só o alcance do PIT
  - Taskfile.yml                     # só o alcance do PIT
fora_do_escopo:
  - "Migration: nenhuma. `outbox_events`, o índice dos pendentes e `shedlock` são da V1; a V17 segue reservada à M-0064"
  - "Quem publica e quem consome de verdade: nenhum módulo passa a gravar no outbox nesta ficha (M-0064 em diante)"
  - "Os eventos em memória (`UserRegistered`, `AccountDeleted`, `CategoryDeleted`, `AccountPurging`, `ConsentRevoked`): ficam como estão"
  - "`dead_letters` e replay (M-0070); `shared.text` no PIT (M-0066); no `pom.xml` e no `Taskfile.yml`, só acrescentar os dois pacotes (a M-0059 mexe nas mesmas listas)"
  - "`docker-compose.yml`, `.env.example`, `docs/security.md`: nenhuma variável, serviço ou rota nova"
testes:
  - backend/src/test/java/com/fintrack/shared/outbox/OutboxRelayTest.java
  - backend/src/test/java/com/fintrack/shared/outbox/MensagemSemDadoPessoalTest.java
  - backend/src/test/java/com/fintrack/shared/outbox/PublicacaoDoOutboxTest.java
  - backend/src/test/java/com/fintrack/shared/messaging/RetryDelaysTest.java
  - backend/src/test/java/com/fintrack/shared/outbox/OutboxRelayIT.java
  - backend/src/test/java/com/fintrack/shared/outbox/RabbitForaIT.java
  - backend/src/test/java/com/fintrack/shared/outbox/RabbitMudoIT.java
  - backend/src/test/java/com/fintrack/shared/messaging/TopologiaIT.java
  - backend/src/test/java/com/fintrack/shared/messaging/TopologiaDivergenteIT.java
  - backend/src/test/java/com/fintrack/shared/messaging/RetryEDlqIT.java
  - backend/src/test/java/com/fintrack/shared/messaging/SubidaSemRabbitIT.java
  # casos novos no teste que já existe
  - backend/src/test/java/com/fintrack/build/PitAlcanceTest.java
  # apoio
  - backend/src/test/java/com/fintrack/testsupport/RabbitDeTeste.java
  - backend/src/test/java/com/fintrack/testsupport/RabbitAtrasDoProxy.java
  - backend/src/test/resources/contracts/mensagens/envelope.json
artefatos: []
regras: [1, 2]
---

## O quê
O que é gravado em `outbox_events` chega ao RabbitMQ, ao menos uma vez, mesmo que o broker ou a aplicação caiam no meio; e o
consumidor que falha tenta 5 vezes e deixa a mensagem na DLQ.

## Por quê
Fase 3, M-0061, e ADR-0001, seção 5. A tabela existe desde a V1 e ninguém grava nem lê; há dependência, serviço e conexão do
RabbitMQ, e nenhuma fila. M-0064, M-0067, M-0068 e M-0071 dependem disto.

## Como
**Gravar.** `Outbox.append(OutboxEvent)` devolve o id, exige transação aberta (`MANDATORY`) e grava `occurred_at` pelo
`Clock` e `payload = {"version":1,"correlationId":…,"data":{…}}`. Correlação do MDC `correlationId`; sem ela, o id da linha.

**Publicar.** `OutboxRelay.publishPending()` (devolve quantas marcou) lê pendentes por `(occurred_at, id)` com
`for update skip locked`, 100 por transação, avançando a posição até acabar. Cada item: publica, espera a confirmação e marca.
Falha de um item, `RuntimeException` ou `Error`, na publicação **ou na marcação** (ponto de salvamento), não para os outros;
`WARN` só com o id e a classe. O gerenciador de transação da aplicação é o do JPA e **recusa `PROPAGATION_NESTED`**
(visto na referência): o ponto de salvamento vai por SQL. `purgePublished()` apaga o publicado há mais de 7 dias.

**Destino.** Tipo `integrations.*` é comando: exchange `fintrack.integrations`, chave = tipo, `mandatory`. O resto
(`TransactionCreated`, `BankConnectionStatusChanged`) é evento: `fintrack.events`, chave = tipo, sem `mandatory`. Devolvida,
recusada ou sem resposta: fica pendente.

**Sem broker** (G9). São duas exceções do próprio `shared.outbox`, lançadas pelo publicador; o `OutboxRelay` não vê classe do
Spring AMQP.
- `BrokerUnavailableException`: não há conexão (recusada, derrubada ou que estoura o prazo ao abrir). A rodada termina **nesse
  item**, sem tentar os seguintes nem ler outro lote; o que já saiu fica marcado; **um** `WARN`.
- `ConfirmTimeoutException`: a confirmação não veio no prazo (5 s). Um item só segue como qualquer falha; na **terceira
  seguida** a rodada termina (sucesso ou outra falha zera a conta): no máximo uns 15 s presos, com até 3 `WARN` por rodada.
- Qualquer outra falha é daquele item e não encerra.

**Abrir canal também tem prazo.** Visto na referência: depois de um prazo estourado, o envio seguinte abre outro canal, e o
broker mudo o segura por dezenas de segundos (o padrão do cliente é de 10 min). `spring.rabbitmq.channel-rpc-timeout: 5s`, e
falha ao abrir canal ou conexão é `BrokerUnavailableException`: a rodada acaba em uns 10 s.

Todo `WARN` do relay sai do logger do `OutboxRelay`, um por item que falha ou um pelo encerramento sem conexão. Numa queda
longa: no máximo um por segundo.

**Mensagem.** Persistente, `application/json`, `messageId` = id da linha, `type` = tipo, cabeçalho `X-Correlation-Id`; corpo
como em `contracts/mensagens/envelope.json` (`version`, `eventType`, `aggregateType`, `aggregateId`, `occurredAt`, `data`).
`data` é `Map<String, UUID>`; `aggregateType`, `eventType` e as chaves têm formato fechado.

**Topologia** (declarada antes da primeira publicação, sem apagar o que existe): `fintrack.integrations` e `fintrack.events`
(topic), `fintrack.integrations.dlx`; filas duráveis `integrations.webhook-received`, `.sync-requested` e
`.import-requested`, cada uma com a sua `.dlq`, ligadas pelo próprio nome.

**Consumidor.** Na fábrica padrão do `@RabbitListener`: 5 tentativas, `RetryDelays.delay(repeticao, sorteio 0..1000)` (1 s ×2,
teto 30 s, ±25%; inteiro, porque a R7 barra `double` em `shared`); `PermanentMessageException` vai direto à DLQ; `Error`
também não perde a mensagem; `correlationId` do cabeçalho no MDC (só UUID; senão um novo, limpo ao fim). **Log sem corpo nem
mensagem de exceção**: o recuperador e o tratador padrão do Spring AMQP imprimem os dois. Texto de log e de exceção sem
acento: o `SemMensagemSoltaTest` recusa português embutido no código.

**Jobs e saúde.** `PublicacaoDoOutbox.publicar()` (`fintrack.outbox.cron`, a cada segundo, lock `relay-do-outbox`) e
`.expurgar()` (`fintrack.outbox.expurgo-cron`, de hora em hora, lock `expurgo-do-outbox`); `"-"` no perfil `test`.
`management.health.rabbit.enabled: false`; `spring.task.scheduling.pool.size: 4`; medidas
`fintrack_outbox_pendentes` e `fintrack_outbox_idade_do_mais_antigo_seconds` (0 sem pendentes). Nada disso no perfil
`openapi`.

**Mutação** (ADR-0002, seção 5, emenda de 2026-12-30). `shared.outbox` e `shared.messaging` entram no `targetClasses` do PIT e
no filtro do `mutation:diff`, com as exclusões de sempre (`*Jdbc*`, `*Config*`). O que só os `*IT` provam (JDBC, publicador
AMQP, fábrica do listener, topologia) mora em classes com esses nomes; o resto tem de alcançar 70% só com `*Test`.

**Assinaturas que os testes usam** (em `shared.outbox`, salvo as duas últimas, de `shared.messaging`):
- `record OutboxEvent(String aggregateType, UUID aggregateId, String eventType, Map<String, UUID> data)`;
- `record OutboxMessage(UUID id, String aggregateType, UUID aggregateId, String eventType, String payload, Instant occurredAt)`;
- `OutboxStore`: `List<OutboxMessage> lockPending(OutboxMessage after, int limit)`, `markPublished(UUID, Instant)`,
  `int deletePublishedBefore(Instant)`; `MessagePublisher.publish(OutboxMessage)`, que só volta depois da confirmação;
- `BrokerUnavailableException(Throwable cause)` e `ConfirmTimeoutException(Throwable cause)`, `RuntimeException`;
- `OutboxRelay(OutboxStore, MessagePublisher, TransactionOperations, Clock)` e `PublicacaoDoOutbox(OutboxRelay)`;
- `RetryDelays.ATTEMPTS` e `delay(int, int)`; `PermanentMessageException(String)`.

**Referência de implementação:** houve, num clone e fora do commit, só de relay, confirmação, queda no meio e consumidor
(concorrência, e API do Spring AMQP ainda não usada aqui).

## Varredura (3a)
| Comando | Achado |
|---|---|
| `git grep -niE 'outbox\|fintrack\.(integrations\|events)' -- backend/src/main docs/security.md README.md tests Taskfile.yml .env.example docker-compose.yml` | só a V1 e um comentário do `smoke.sh`: ninguém grava nem lê |
| `git grep -nE 'publishEvent\|@EventListener\|@RabbitListener\|RabbitTemplate' -- backend/src/main` | só os eventos em memória; para eles nada muda |
| `git grep -niE 'management\.health\|health.*rabbit\|uma thread\|pool\.size' -- . ':!docs/adr' ':!docs/fases'` | `TODO.md:207` diz que o agendador tem uma thread: passa a ter 4 (quem atualiza o `TODO.md` é o loop principal) |
| `git grep -nE '@Scheduled\|outbox_events' -- backend/src/test/java` | R11 (os jobs novos têm lock), `PapelDaAplicacaoIT` (o papel da aplicação já faz DML em `outbox_events` e `shedlock`), índices e migrations: nada muda |

`ActuatorIT` segue verde (saúde `UP` com tudo de pé). Nenhum teste nem doc fora de `testes:` compara comportamento antigo.

**Convívio dos jobs:** com 4 threads, limpeza, exportação, expurgo e efetivação podem rodar ao mesmo tempo (antes, em fila).
Todos têm ShedLock próprio; nenhum caso novo mede os pares.

**LGPD:** `outbox_events` guarda só ids, sem `user_id`: segue fora da exportação; publicado some em 7 dias. Pendente que nunca
sai fica sem prazo (G3).

## Testes
Cada caso tem a linha `prova: … · mata: …`. Cada `*IT` usa banco e vhost próprios; o job fica desligado, salvo no
`RabbitForaIT`. Os testes que não usam RabbitMQ não passam a precisar dele.

**Medido em 2026-12-30** num clone com um esqueleto só de assinaturas (a expectativa sozinha não compila).

| Teste | Vermelho | Saída |
|---|---|---|
| `OutboxRelayTest` | 7/7 | `UnsupportedOperationException: esqueleto` |
| `MensagemSemDadoPessoalTest` | 9/10 | `Expecting code to raise a throwable` |
| `PublicacaoDoOutboxTest` | 4/4 | jobs sem `@Scheduled`, cron ausente do yml, corpo vazio (o caso do corpo entrou depois desta medida) |
| `RetryDelaysTest` | 8/8 | `expected: 5`, `expected: 8S` |
| `OutboxRelayIT` | 15/15 | `append` e relay do esqueleto; `no exchange 'fintrack.events'`; 1 thread no lugar de 4 |
| `RabbitForaIT` | 1/1 | `append` do esqueleto |
| `TopologiaIT`, `TopologiaDivergenteIT` | 10/10 | `append` do esqueleto, antes de olhar a topologia |
| `RetryEDlqIT` | 7/7 | o contexto não sobe: `no queue 'integrations.sync-requested'` |
| `SubidaSemRabbitIT` | 1/2 | `relay` do esqueleto |
| `PitAlcanceTest` | 7/57 | os pacotes novos fora do `targetClasses`, das exclusões e do filtro |

**Casos da G9**, medidos depois, contra a referência ainda sem a regra (só com as duas exceções declaradas):

| Teste | Vermelho | Saída |
|---|---|---|
| `OutboxRelayTest`, sem conexão (no 1º, no 3º e no 151º) e três sem resposta | 4/4 | todas as linhas tentadas |
| `SubidaSemRabbitIT`, 20 pendentes e porta fechada | 1/1 | um `WARN` por linha |
| `RabbitMudoIT` | 1/1 | a rodada não volta em 35 s |

**Passam já no vermelho:** «um item sem resposta não para os outros» e «só as seguidas contam», guardas contra encerrar cedo; a subida do perfil `openapi` e a forma do `OutboxEvent` (o esqueleto a traz). Só discriminam depois.

**Com a referência:** os casos novos verdes (os da G9 com `OutboxRelayIT` e `RabbitForaIT`), com `ArchitectureRulesTest` e `ActuatorIT`. Os `mata:` não foram aplicados um a
um: ficam para o confronto.

**Sem cobertura**
- Prazo ao **abrir** a conexão (TCP ou handshake que não responde): só a recusa tem caso; o mapeamento para
  `BrokerUnavailableException` fica para o confronto.
- Broker lento, que confirma perto do prazo: duração da rodada e `lockAtMostFor` sem teste de carga.
- `PublicacaoDoOutbox` e o `@Scheduled` de verdade: só o `RabbitForaIT` roda o job na agenda; o expurgo agendado, nenhum.
- ShedLock entre dois contêineres: só a anotação; a dupla publicação é barrada pelo `skip locked`, que tem caso.
- Ordem com item que falha ou com dois relays: não há garantia; o consumidor aceita fora de ordem (regra 6 da fase).
- Aplicação morta no meio do consumo (mensagem sem `ack`): é o padrão do broker, sem caso.

## Gate (recomendada → alternativa)
- **G1. Dados do evento:** só ids (`Map<String, UUID>`) → JSON livre, com a regra 5 só por revisão.
- **G2. Destino:** pelo nome do tipo (`integrations.*` é comando) → registro de tipos por módulo.
- **G3. Linha que falha sempre:** fica pendente, tentada a cada rodada, com `WARN` (uma por segundo) e visível na idade do mais
  antigo; a rodada passa por todas, e ela não tampa a fila → desistir depois de N, **que pede coluna que a D2 não prevê, e
  migration**. «Falha» aqui é a daquele item; sem broker, vale a G9.
- **G4. Rodada:** lotes de 100 até acabar → um lote por segundo (100 linhas que falham travariam as novas).
- **G5. Correlação sem requisição:** o id da mensagem → um UUID novo.
- **G6. Jitter:** ±25%, nunca acima de 30 s → outra faixa.
- **G7. Fila que já existe diferente:** sobe, não apaga, avisa no log (as outras declarações podem falhar junto) → recusar a
  partida.
- **G8. Retenção:** job próprio, de hora em hora → apagar dentro da rodada do relay.
- **G9. Broker fora ou mudo** (decidida em 2026-12-30 pelo coordenador, sob a autorização geral do Arthur): sem conexão, a
  rodada termina no primeiro item com um `WARN`; sem resposta no prazo, na terceira seguida → tratar tudo como falha do item,
  que dá um `WARN` por linha pendente a cada segundo e um prazo inteiro por linha, com a transação aberta. Custo aceito: três
  linhas mais antigas que nunca fossem confirmadas, só elas, segurariam as demais; o RabbitMQ não recusa por silêncio.

Nenhuma pede migration, biblioteca nova nem nota em ADR. **O PIT não está mais em aberto:** o Arthur aprovou os pacotes em
2026-12-30 (ver «Como»).

**Gate de 2026-12-30:** seguiram as recomendadas, sob a autorização geral do Arthur; a G9 entrou na revisão do loop principal.

## Pronto quando
- [x] `task test:filtro -- 'OutboxRelayTest,MensagemSemDadoPessoalTest,PublicacaoDoOutboxTest,RetryDelaysTest'` passa
- [x] `task test:filtro -- 'OutboxRelayIT,RabbitForaIT,RabbitMudoIT,Topologia*IT,RetryEDlqIT,SubidaSemRabbitIT'` passa
- [x] Com o broker fora, gravar funciona e a saúde fica `UP`; de volta, a mensagem chega sem ação de ninguém
- [x] `task test:filtro -- PitAlcanceTest` passa, e `task mutation:diff` mede `shared.outbox` e `shared.messaging` com ≥ 70%
- [x] `task test`, `task lint` e `task api:check` verdes

## Confronto
_Preenchido pelo `qa-tester` depois do diff. Nunca por quem implementou._

**Veredito (2026-12-30): DIVERGE**, por dois defeitos: o desligamento no meio das tentativas pode mandar a mensagem à DLQ,
e um erro de canal de um item é tratado como broker fora e segura tudo o que vem depois dele.

**Mecânico** (`bed777a..4b1305f`): nenhum arquivo fora de `arquivos:` além da própria ficha; nenhum teste mudou entre a
expectativa e a implementação.

### O que precisa mudar

1. **A mensagem interrompida pelo desligamento pode ir à DLQ.** A parada espera 5 s e interrompe a thread; a espera entre
   tentativas lança, o recuperador trata como tentativas esgotadas e recusa a mensagem. Se a recusa sai antes de o canal
   fechar, ela morre na DLQ; se não, volta à fila. É corrida: com um consumidor (o `RetryEDlqIT`) e com o relay publicando
   um acúmulo, foi à DLQ todas as vezes; com dois consumidores e o relay parado, voltou à fila todas as vezes. Quando volta,
   o log ainda diz «mensagem recusada para a dlq» e sai um `ERROR` da biblioteca. A ficha e o ADR-0001 (seção 5) só mandam à
   DLQ o que esgotou as 5 tentativas ou é definitivo.
   - **Sugestão, não provada:** interrupção não é falha da mensagem; o recuperador devolve à fila
     (`ImmediateRequeueAmqpException`) e não diz que recusou.
   - **Caso vermelho:** `RetryEDlqIT.deve_devolver_a_fila_a_mensagem_interrompida_pelo_desligamento`.
   - **Causa proposta: `I`**, com `E` (a ficha só previu a aplicação morta, sem `ack`).
2. **Erro de canal vira «broker indisponível».** Com a `fintrack.events` apagada, o primeiro evento fecha o canal (404); a
   conferência `conectado()` pergunta pela conexão no próprio canal fechado, responde que não há, e a rodada termina nele.
   Três rodadas seguidas não publicaram nem os comandos atrás dele: trava até a conexão ser refeita. A ficha diz que falha de
   um item não para os outros, e a G9, que «qualquer outra falha é daquele item e não encerra».
   - **Conserto:** distinguir o canal fechado da conexão fechada.
   - **Casos:** `OutboxRelayIT.deve_seguir_para_os_outros_quando_o_broker_fecha_o_canal_por_causa_de_um_item` (vermelho) e,
     para o conserto não perder o outro lado,
     `RabbitMudoIT.deve_tratar_como_sem_broker_a_conexao_que_cai_com_confirmacao_pendente` (verde).
   - **Causa proposta: `I`**, com `E` (nenhum caso isolava a conferência).

### Emenda dos testes

Além dos três acima, verdes: `OutboxRelayIT.deve_manter_pendente_o_lote_cujo_commit_falha_e_publicar_de_novo` e
`RetryEDlqIT.deve_nao_escrever_no_log_o_message_id_que_nao_e_uuid`.

### Conferido (sondas num clone, contra o broker)

- **Nada marcado sem confirmação:** devolvida, recusada, conexão caída com confirmação pendente, commit que falha e
  interrupção da thread deixam a linha pendente.
- **Prazo ao abrir:** servidor que aceita o TCP e não responde dá `BrokerUnavailableException` em 5 s; a rodada dura 5 s.
- **Fila divergente** (quatro variantes, fila e DLQ): as demais filas e ligações foram todas declaradas.
- **Log:** falha de conversão (tipo, codificação, serialização), cabeçalho e `messageId` de fora não vazaram corpo, cabeçalho
  nem mensagem de exceção, nem nos registros da biblioteca.
- **Desligamento com acúmulo no relay:** encerra a rodada com um `WARN`; o que saiu sem marca repete depois.
- `RetryEDlqIT` (fora o caso vermelho), `RabbitMudoIT` e `PitAlcanceTest` (57/57) verdes.

### Mutantes

Um por vez, pelo `Edit`, com o `sha256sum` de volta ao de antes. Todos morreram.

| Mutante | Quem matou |
|---|---|
| `lockPending` sem `skip locked` | `OutboxRelayIT.deve_pular_a_linha_que_outro_relay_travou` |
| `markPublished` sem `rollback to savepoint` | `OutboxRelayIT.deve_repetir_com_o_mesmo_id_…` |
| recusa do broker ignorada com a conexão aberta | `OutboxRelayIT.deve_deixar_pendente_quando_o_broker_recusa_a_mensagem` |
| sem a conferência `conectado()` | o caso novo do `RabbitMudoIT` |
| uma tentativa a mais no consumidor | `RetryEDlqIT.deve_tentar_5_vezes_…` |
| `messageId` cru no log | o caso novo do `RetryEDlqIT` |

### Lacunas e observações (não decidem o veredito)

- Os demais `mata:` não foram aplicados. «MDC sem limpar» não é observável no consumidor, que sempre grava a correlação antes
  (leitura, sem mutante).
- A política de repetição, as esperas, a correlação e o `messageId` seguro ficam em `ConsumidorConfig`, fora do PIT: só os
  `*IT` os veem. A ficha admite (fábrica do listener).
- Mensagem que não converte gasta as 5 tentativas antes da DLQ: não é `PermanentMessageException`.
- Fila divergente sem `x-dead-letter-exchange` descarta o que for recusado (custo da G7).
- Seguem sem caso: broker lento perto do prazo, ShedLock entre contêineres e alarme de memória do broker.
- Não rodados aqui: `cover`, `mutation:diff`, `lint` e `api:check` (loop principal), nem os demais filtros da ficha.

### 2026-12-30, segundo: CONFORME

Os dois defeitos estão consertados (`eb09179..fd69fc6`, só em `arquivos:`; `a65f83b` grava o hash). Com uma ressalva, abaixo,
que o Arthur pode preferir tratar como DIVERGE.

- **Desligamento:** em 16 paradas, com um e com dois consumidores (um deles com 3 threads), com e sem o relay publicando,
  nenhuma mensagem se perdeu nem foi à DLQ. Quinta tentativa cortada: volta à fila. Quinta que falha de verdade durante a
  parada: DLQ, como deve. Consumidor que se interrompe: 5 tentativas e DLQ, sem reentrega sem fim.
- **Por contêiner:** 30 mensagens em 3 threads, 6 delas com duas falhas e `interrupt()`: tentativas certas por mensagem, sem
  correlação nem flag herdada.
- **Canal:** com 2079 itens em 404 (mais que os 2047 canais de uma conexão), os 21 comandos entre eles saíram; recriada a
  exchange, saiu o resto.

**Ressalva (causa proposta `I`):** na quinta tentativa, o consumidor cortado pela parada que **não** leva a
`InterruptedException` como causa (restaura a flag e lança a sua, ou lança `InterruptedIOException`) é tratado como esgotado:
o log diz «recusada para a dlq» e, em 1 de 8 sondas, a mensagem foi à DLQ; nas outras voltou porque o canal fechou antes.
Antes da quinta, volta à fila. Ainda não há consumidor. **Conserto sugerido, não provado:** com o contêiner parando, olhar
também `Thread.currentThread().isInterrupted()` no recuperador (o `InterruptedIOException` sem a flag pede o tipo na lista).
Sem caso: o desfecho é uma corrida.

**Emenda dos testes:** `RetryEDlqIT` ganhou o consumidor que se interrompe e as duas quintas tentativas na parada; os dois
casos de devolução passaram a exigir o registro «devolvida», porque só a fila deixava passar, por corrida, o código sem a
marca da interrupção. `OutboxRelayIT` ganhou os canais. No `RabbitMudoIT`, o `Thread.sleep` (R10) virou a espera pela
mensagem chegar ao broker, e o caso apaga as pendentes que deixava para o vizinho. `RetryEDlqIT`, `OutboxRelayIT`,
`RabbitMudoIT` e `ArchitectureRulesTest`: 49/49.

**Mutantes** (um por vez; `sha256sum` de volta ao de antes):

| Mutante | Quem matou |
|---|---|
| sem a marca da interrupção na espera | o caso do desligamento (só depois de exigir o registro) |
| sem limpar a flag do consumidor | o do consumidor que se interrompe |
| parando, devolver tudo à fila | o da quinta que falha de verdade |
| sem olhar a `InterruptedException` na cadeia | o da quinta cortada |
| canal fechado contado como broker fora | o do canal, no `OutboxRelayIT` |

Não rodados aqui: `cover`, `mutation:diff`, `lint` e `api:check`, nem os demais filtros da ficha.

**Suíte completa, loop principal (2026-12-30), já com a M-0059 junto:** `task lint`, `task cover` (2709 testes de unidade e 1024 de
integração e E2E) e `task api:check` verdes; `task mutation:diff` com 89 de 93 (96%). A ressalva da quinta tentativa foi para a seção 8 de
`docs/fases/fase-3.md`, para a primeira ficha com consumidor.
