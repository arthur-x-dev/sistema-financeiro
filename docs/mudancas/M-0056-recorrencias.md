---
id: M-0056
titulo: Cadastrar um lançamento que se repete e criá-lo por job no dia
origem: docs/fases/fase-2.md, seção «M-0056», com as seções 1, 4.2 e 4.5 e as decisões D2, D5, D8 e D9
status: fechada
# expectativa_commit: o hash do commit `test(...)`, preenchido ao commitar a expectativa.
expectativa_commit: c255eb8
ultimo_commit: 4148212
arquivos:
  - backend/src/main/java/com/fintrack/transactions/**
  - backend/src/main/resources/db/migration/V16__*.sql
  - backend/src/main/resources/application.yml
  - backend/src/main/resources/application-test.yml
  - backend/src/main/resources/messages.properties
  - backend/src/main/resources/messages_pt_BR.properties
  - docs/artifacts/api.yml
  - docs/artifacts/schema.yml
  - docs/artifacts/README.md
  - docs/security.md    # as quatro linhas da matriz
  - TODO.md             # os dois itens de índice que a V16 fecha
fora_do_escopo:
  - "`accounts/**`, `categories/**`, `users/**`, `security/**` e `shared/**`: os eventos e as portas que as recorrências usam já existem"
  - "Parcelas, transferência, tags, nota, compra internacional ou moeda própria na recorrência: a D2 não as prevê"
  - "`GET /recurrences/{id}`, filtro na listagem e mudar a próxima data à mão"
  - "`backend/pom.xml` e `Taskfile.yml`: `transactions` já está no alcance da mutação"
testes:
  # novos
  - backend/src/test/java/com/fintrack/transactions/domain/ScheduleTest.java
  - backend/src/test/java/com/fintrack/transactions/domain/RecorrenciaPropriedadeTest.java
  - backend/src/test/java/com/fintrack/transactions/application/LivroDeRecorrencias.java
  - backend/src/test/java/com/fintrack/transactions/application/RecorrenciaServiceTest.java
  - backend/src/test/java/com/fintrack/transactions/application/GeracaoDeRecorrenciasServiceTest.java
  - backend/src/test/java/com/fintrack/transactions/application/OcorrenciaServiceTest.java
  - backend/src/test/java/com/fintrack/transactions/api/RecorrenciasWebTest.java
  - backend/src/test/java/com/fintrack/transactions/infrastructure/GeracaoDeRecorrenciasTest.java
  - backend/src/test/java/com/fintrack/transactions/RecorrenciasE2E.java
  - backend/src/test/java/com/fintrack/transactions/GeracaoDeRecorrenciasIT.java
  - backend/src/test/java/com/fintrack/migration/MigracaoSobreDadosIT.java
  - backend/src/test/resources/db/dados/V14__transacoes.sql
  # casos novos ou linhas novas em listas fechadas
  - backend/src/test/java/com/fintrack/migration/IndicesERestricoesIT.java
  - backend/src/test/java/com/fintrack/users/LgpdColetaIT.java
  - backend/src/test/java/com/fintrack/users/LgpdExpurgoIT.java
  - backend/src/test/java/com/fintrack/contract/ContratoPublicadoTest.java
  - backend/src/test/java/com/fintrack/security/MatrizDeAutorizacao.java
  - backend/src/test/java/com/fintrack/security/PreparosDaMatriz.java
  - backend/src/test/java/com/fintrack/shared/web/AcceptNaoAtendidoWebTest.java
  # ampliado na execução: a lista fechada de colunas de `transactions` e os dois leitores que tomam o dia do `api.yml` por instante
  - backend/src/test/java/com/fintrack/build/EsquemaDocumentadoTest.java
  - backend/src/test/java/com/fintrack/contract/OpenApiSnapshotIT.java
  - backend/src/test/java/com/fintrack/contract/ExemplosDeErroReaisE2E.java
  # só o `null` da ocorrência nos construtores de `Transaction` e de `CreateTransaction.Command`
  - backend/src/test/java/com/fintrack/transactions/api/BuscaDeTransacoesWebTest.java
  - backend/src/test/java/com/fintrack/transactions/api/CategoriaDaTransacaoWebTest.java
  - backend/src/test/java/com/fintrack/transactions/api/ParcelasWebTest.java
  - backend/src/test/java/com/fintrack/transactions/api/TagsWebTest.java
  - backend/src/test/java/com/fintrack/transactions/api/TransacoesWebTest.java
  - backend/src/test/java/com/fintrack/transactions/api/TransferenciasWebTest.java
  - backend/src/test/java/com/fintrack/transactions/application/BuscaDeTransacoesServiceTest.java
  - backend/src/test/java/com/fintrack/transactions/application/CategorizacaoServiceTest.java
  - backend/src/test/java/com/fintrack/transactions/application/EfetivacaoServiceTest.java
  - backend/src/test/java/com/fintrack/transactions/application/LivroDeTeste.java
  - backend/src/test/java/com/fintrack/transactions/application/ParcelasPropriedadeTest.java
  - backend/src/test/java/com/fintrack/transactions/application/ParcelasServiceTest.java
  - backend/src/test/java/com/fintrack/transactions/application/SaldoPropriedadeTest.java
  - backend/src/test/java/com/fintrack/transactions/application/TagsDaTransacaoServiceTest.java
  - backend/src/test/java/com/fintrack/transactions/application/TransacaoServiceTest.java
  - backend/src/test/java/com/fintrack/transactions/application/TransferenciaServiceTest.java
  - backend/src/test/java/com/fintrack/transactions/infrastructure/TransacaoNaPortaIT.java
artefatos:
  - docs/artifacts/api.yml
  - docs/artifacts/schema.yml
regras: [1, 2]
---

## O quê
`GET` e `POST /api/v1/recurrences` e `PATCH` e `DELETE /api/v1/recurrences/{id}` cadastram um lançamento semanal, mensal ou
anual, e um job de hora em hora cria a transação no dia, no fuso da pessoa.

## Por quê
Fase 2, M-0056: é o último item de lançamento da fase. Leva junto os índices do `TODO.md` (G10 da M-0055 e `transfer_group_id`).

## Como
**Pedido.** `accountId`, `amount`, `direction`, `description`, `frequency` (`WEEKLY`, `MONTHLY`, `YEARLY`) e `startDate`
obrigatórios; `merchantName`, `categoryId` e `endDate` opcionais. Datas são dias `aaaa-mm-dd`, texto estrito. `startDate` vai de
hoje (no fuso) a 5 anos; `endDate` não vem antes dela e é inclusivo, sem teto. Conta, moeda, valor, categoria e sentido
recusam como no lançamento, nos mesmos campos. O `POST` só cadastra: quem lança é o job, mesmo a de hoje.

**Datas.** A ocorrência `k` é a primeira mais `k` períodos: dia 31 e 29 de fevereiro caem no último dia do mês e voltam. A
âncora fica em `rrule` (`FREQ=WEEKLY`, `FREQ=MONTHLY;BYMONTHDAY=31`, `FREQ=YEARLY;BYMONTH=2;BYMONTHDAY=29`), sem coluna de
primeira data. O lançamento sai ao meio-dia local do dia.

**Resposta.** `id`, `accountId`, `amount`, `direction`, `description`, `merchantName`, `categoryId`, `frequency`, `nextDate`,
`endDate`, `version`, `createdAt`. Sem valor, o campo é omitido; `nextDate` é omitida quando passa do `endDate` (encerrada).
`TransactionResponse` ganha `recurrenceId`, só na ocorrência.

**Listagem** no formato `Pagina`; ordem `nextDate` (padrão, `asc`), `createdAt`, `description`; desempate por `id`.

**Edição.** `If-Match` e a `ETag` na resposta; `version` vem em cada item. Ordem das recusas: forma, `If-Match` e corpo vazio
(400), 404, 409 de versão, regra (400). Edita conta, valor, sentido, descrição, estabelecimento, categoria, frequência e
`endDate`; `null` limpa `merchantName`, `categoryId` e `endDate`. Nada muda no já lançado. `nextDate` não muda, salvo: a
frequência **diferente** passa a contar a partir da próxima; e a encerrada que volta a valer avança até a primeira data de hoje
em diante. `endDate` enviado é de hoje em diante. `DELETE` é lógico, sem `If-Match`; a segunda vez é 404.

**Job.** `infrastructure.GeracaoDeRecorrencias.gerar()`, `@Scheduled(cron = "${fintrack.recorrencias.cron}", zone = "UTC")`,
minuto diferente do da efetivação, `"-"` no perfil `test`, `@SchedulerLock(name = "geracao-de-recorrencias")`. Lista as vivas
com próxima data até `agora + 2 dias` e não passada do fim, em lotes de 100 por posição de **`id`** (a próxima data anda durante
a rodada). Até 60 ocorrências por recorrência por rodada. **Uma transação de banco por ocorrência:** perfil ativo, senão pula;
dia alcançado no fuso dela; categoria travada; avanço da próxima data condicional à versão (sobe a versão; zero linhas, nada se
cria); e o lançamento pela porta `CreateTransaction`. Falha, `RuntimeException` ou `Error`, desfaz só a ocorrência, vai para o
log em `WARN` com o id e a classe (sem mensagem, valor nem texto), encerra aquela recorrência na rodada e é tentada na próxima.

**Ocorrência.** Conta, valor, sentido, descrição, estabelecimento e categoria da recorrência; sem categoria, o motor; origem
`MANUAL`, `POSTED`, sem nota, tag ou parcela; trilha `TRANSACTION_CREATED` **sem ator**. Apagada pela pessoa, não volta.

**Ordem de trava:** categoria, **recorrência**, transação, conta. `POST`, e o `PATCH` que troca de conta, movem **zero** na conta
(a trava da M-0055, G11), senão a exclusão dela passa ao lado.

**D9.** A exclusão de conta recusa (409) recorrência não excluída, mesmo encerrada. A de categoria solta `category_id` das
recorrências, subindo a versão, antes das transações. O expurgo apaga transações e depois recorrências.

**Trilha:** `RECURRENCE_CREATED`, `_UPDATED` (nomes dos campos) e `_DELETED`. Nenhum `toString()` com valor ou texto.

**V16.** `recurrences` (DER mais D2, «aud»+«sd»), com `CHECK` de valor, moeda, sentido e `rrule` e índice não parcial em cada
FK; em `transactions`, `recurrence_id` e `occurrence_date` (as duas ou nenhuma), FK, único **não parcial**
`(recurrence_id, occurrence_date)`, índice `(booked_at, id)` das pendentes vivas e índice de `transfer_group_id`. A V15 é da
M-0057 e entra antes; aqui o Flyway vai da V14 para a V16.

**Assinaturas que os testes usam:**
- `domain.Frequency` e `domain.Schedule` (`of(frequency, first)`, `after(date)`, `frequency()`);
- `Transaction.Occurrence(recurrenceId, date)`, nulo fora de ocorrência, último componente de `Transaction` e, em
  `CreateTransaction.Command`, antes de `ip`;
- `port.in`: `Recurrence(id, accountId, amount, direction, description, merchantName, categoryId, schedule, nextDate, endDate,
  createdAt, version)`; `CreateRecurrence.Command(userId, accountId, amount, direction, description, merchantName, categoryId,
  frequency, startDate, endDate, ip)`; `UpdateRecurrence.Command(userId, id, expectedVersion, accountId, amount, direction,
  description, merchantName, categoryId, frequency, endDate, cleared, ip)`; `DeleteRecurrence.delete(userId, id, ip)`;
  `ListRecurrences.list(userId, page)`; `GenerateDueTransactions.generateDue()`, que devolve quantas criou;
- `port.out.RecurrenceStore`: `insert`, `find`, `list`, `update(userId, changed, expectedVersion, now)`, `softDelete`,
  `findDue(until, afterId, limit)` com `Due(id, userId)`, `advance(userId, id, expectedVersion, next, now)`, `existsInAccount`,
  `uncategorize`, `purge`;
- `application.RecurrenceService(store, FindAccount, MoveBalance, LockCategory, FindProfile, CreateTransaction,
  TrilhaDeAuditoria, Clock, TransactionOperations)`; `api.RecurrenceController`, com `CreateRecurrenceRequest`,
  `UpdateRecurrenceRequest` e `RecurrenceResponse` no contrato; `operationId` `listarRecorrencias`, `criarRecorrencia`,
  `editarRecorrencia`, `excluirRecorrencia`.

**Armadilhas:** `corrigir`, `aplicar`, `withTags` e `withStatus` têm de levar a ocorrência adiante; o perfil `openapi` precisa
das portas novas sem banco; `POST` documenta 201, 400 e 401, e o `DELETE`, sem 409.

**Referência de implementação:** houve, num clone e fora do commit, pelo risco de dois jobs e do job contra `PATCH`, `DELETE`
e as exclusões de conta e categoria.

## Varredura (3a)
| Comando | Achado |
|---|---|
| `git grep -niE "recurr\|recorr" -- backend/src/main README.md docs/security.md Taskfile.yml .env.example docker-compose.yml tests docs/artifacts` | nada: comportamento novo |
| `git grep -nE "new (Transaction\|TransactionService\|CreateTransaction\.Command\|OuvintesDasTransacoesJdbc)\(\|implements (CreateTransaction\|TransactionStore)\b" -- backend/src/main` | só `transactions/**` |
| `git grep -nE "existsInAccount\|AccountDeleted\|CategoryDeleted\|AccountPurging" -- backend/src/main/java/com/fintrack/transactions` | `OuvintesDasTransacoesJdbc`, que muda |
| busca por `new Transaction(` e `new CreateTransaction.Command(` em `backend/src/test` | os arquivos de construtores de `testes:` |
| `grep -n "M-0056\|transfer_group" TODO.md` | os dois itens de índice |

Nenhum teste compara texto antigo que mude. `IndicesERestricoesIT` (colunas e FKs de `transactions`) muda de propósito.

## Testes
Cada caso tem a linha `prova: … · mata: …`.

**Medido em 2026-12-30**, sobre a M-0055 fechada, num clone com um esqueleto só de assinaturas (a expectativa sozinha não
compila).

| Teste | Vermelho | Saída |
|---|---|---|
| `ScheduleTest`, `RecorrenciaPropriedadeTest` | 8/8, 1/1 | esqueleto do `Schedule` |
| `RecorrenciaServiceTest`, `GeracaoDeRecorrenciasServiceTest` | 22/22, 15/15 | serviço não implementado |
| `OcorrenciaServiceTest` | 2/3 | `occurrence` chega nula; a trilha tem ator |
| `GeracaoDeRecorrenciasTest` | 2/3 | job vazio e sem agenda |
| `RecorrenciasWebTest` | 42/42 | controller vazio e `Schedule` não implementado |
| `AcceptNaoAtendidoWebTest` | 36/394 | 404 nas quatro rotas |
| `ContratoPublicadoTest` | 2/16 | rota e campos fora do contrato |
| `IndicesERestricoesIT` (sem a V16) | 7/54 | `relation "recurrences" does not exist` e colunas ausentes |
| `MigracaoSobreDadosIT`, `LgpdColetaIT`, `LgpdExpurgoIT` (sem a V16) | 1/1, 3/6, 1/1 | idem |

`GeracaoDeRecorrenciasIT` (17) e `RecorrenciasE2E` (4) não compilam sem a produção; matriz e `ExemplosDeErroReaisE2E` dariam
404. **Já passa no vermelho:** um caso de `OcorrenciaServiceTest` (a categoria pelo motor já é da porta).

**Com a referência:** unidade, IT, migration e LGPD acima verdes; os vizinhos de `transactions`, corridas de saldo, matriz
E2E e ArchUnit (859) verdes; Checkstyle sem violação. `RecorrenciasE2E` 4/4 **sem** o filtro de contrato. Não medidos: o
contrato publicado, o filtro de contrato do E2E e `ExemplosDeErroReaisE2E`, que pedem o `api.yml` exportado. **Nenhum mutante
foi aplicado.**

**Mutantes do confronto além dos dos casos:** avanço sem a versão no SQL; `findDue` sem `deleted_at`; único parcial pelas
vivas; job travando a recorrência antes da categoria; `existsInAccount` sem olhar o dono ou só as com data futura.

**Sem cobertura**
- SQL em `*Jdbc*`: o gate de mutação não o vê (só IT). A lógica está em `domain` e `application`, que ele vê.
- Dois contêineres com o ShedLock: só a anotação e o avanço condicional.
- Os dois jobs no agendador de uma thread: sem teste de duração; o teto de 60 limita a rodada por recorrência, não no total.
- Exclusão da conta de usuário no meio de uma geração, troca de fuso durante a rodada e de outro fuso entre ocorrências.
- `ConsultasPorListagemIT` não ganha caso: a listagem é uma tabela só.
- Mensagem exata dos 400 novos (`startDate`, `endDate`): só o campo.

## Gate (recomendada → alternativa)
- **G1. Hora da ocorrência:** meio-dia local → começo do dia.
- **G2. Primeira data hoje:** o job cria na hora seguinte → o `POST` já cria.
- **G3. Encerrada:** `nextDate` omitida → publicar a data que não vai acontecer.
- **G4. O que se edita:** tudo menos `startDate` e `nextDate` → permitir mudar a próxima data.
- **G5. Encerrada que volta:** recomeça de hoje → cria tudo o que ficou entre o fim antigo e hoje.
- **G6. Conta com recorrência encerrada e não excluída:** 409 → só a que ainda tem data segura a conta.
- **G7. Trilha da ocorrência:** sem ator, como a efetivação → o dono como ator.
- **G8. Teto:** 60 por recorrência e rodada, sem limite de datas perdidas → desistir das antigas.
- **G9. `recurrenceId` na resposta da transação:** sim (o DER tem a coluna) → não publicar.
- **G10. Âncora:** dentro de `rrule` → coluna de primeira data, que a D2 não prevê e pede nota no ADR-0001.
- **G11. Origem:** `MANUAL` → valor novo no DER e no `CHECK`, com nota no ADR.
- **G12. Item que falha** (conta estourada): `WARN` a cada hora, sem desistir → contador, que pede coluna.

Nas recomendadas, nenhuma muda ADR, cria coluna fora do DER e da D2 ou pede biblioteca. A D2 deixava o nome da data da
ocorrência para esta ficha: `occurrence_date`.

**Gate de 2026-12-30:** seguiram as recomendadas, sob a autorização geral do Arthur.

## Pronto quando
- [x] `task test:filtro -- '*Recorrencia*Test,ScheduleTest,OcorrenciaServiceTest,ContratoPublicadoTest'` passa
- [x] `task test:filtro -- 'RecorrenciasE2E,GeracaoDeRecorrenciasIT,MigracaoSobreDadosIT'` passa
- [x] Três semanas paradas e uma rodada criam três transações, cada uma no seu dia, e o saldo acompanha
- [x] `task test`, `task cover`, `task lint`, `task api:check` e `task mutation:diff` verdes
- [x] `api.yml` e `schema.yml` no mesmo commit

## Confronto
**2026-12-30, `qa-tester`, sobre `c255eb8..9b6472e`: DIVERGE.** Causa proposta, a confirmar pelo Arthur: `I`, com `E`
secundária (a ficha não dizia que o exemplo tem de valer no dia da entrega).

**Defeito.** O exemplo do `POST /api/v1/recurrences` no `api.yml` tem `startDate: 2026-02-10`, passado no dia da entrega: a
própria rota o recusa (400 em `startDate`). Os E2E não veem porque enviam o exemplo com o relógio em 2026-01-15. Vermelho em
`ContratoPublicadoTest.deve_publicar_no_cadastro_de_recorrencia_uma_primeira_data_que_a_rota_aceita`. Basta trocar o dia no
`EXEMPLO_CRIACAO` (e, por coerência, o `nextDate` das respostas) por um entre a entrega e 2031-01-15 e exportar o `api.yml`.

**Emenda.** Os três relatos conferem: a lista de colunas ganhou as duas da V16 (e um caso para `recurrences`), e o `api.yml`
passou a ser lido sem resolver data, nos dois leitores. Dia e instante à meia-noite UTC continuam distintos, com caso.

**Conferido** (leitura e testes): âncora do dia 31 e de 29 de fevereiro, fim inclusivo, retomada, fusos extremos; uma
transação por ocorrência, `Error` e `RuntimeException`, teto, posição por `id`; ordem de trava (as travas de categoria de quem
usa são compartilhadas, inclusive a do motor, e não achei ciclo); o job que pula a categoria sumida sai do laço e a relê na
rodada seguinte, e o `PATCH` que a regravaria perde pela versão; `POST` e troca de conta travam a conta; ordem das recusas,
`null`, `ETag`, isolamento; V16, expurgo, exportação; valor e texto fora de log, trilha e `toString()`.

**Casos acrescentados** (verdes): na edição, cada campo e o `null` chegam ao banco; a próxima data da retomada é gravada; o
`PATCH` da excluída é 404; e o da exclusão de categoria exige que não haja `WARN`.

**Mutantes manuais, um por vez num clone:**

| Mutante | Resultado |
|---|---|
| avanço sem a versão | morto (`deve_ordenar_a_edicao_e_o_job`) |
| `findDue` sem `deleted_at` | vivo, equivalente: a leitura e o avanço também filtram |
| único da ocorrência parcial pelas vivas | morto (`IndicesERestricoesIT`) |
| recorrência travada antes da categoria | só o unitário matava: na IT, a vítima do deadlock era o job; agora ela também mata |
| `existsInAccount` sem o dono | vivo, equivalente: a conta já foi conferida como da pessoa |
| `existsInAccount` só a que ainda tem data | morto |
| `end_date`, `rrule` ou `next_occurrence` fora do `UPDATE` | os três sobreviviam; mortos pelos casos novos |
| leitura sem `deleted_at` | sobrevivia; morto pelo caso do 404 |
| exclusão sem o dono; lista sem `deleted_at`; contagem sem o dono | mortos (`RecorrenciasE2E`) |
| categoria solta sem subir a versão | morto |
| expurgo com as recorrências antes das transações | morto (`LgpdExpurgoIT`) |
| `POST` ou troca de conta sem travar a conta | mortos |

**Lacunas**, além das de «Sem cobertura»:
- os `mata:` de `domain`, `application` e da borda não foram aplicados um a um: ficam com o `task mutation:diff` e os casos;
- o desempate por `id` e a ordem descendente da listagem não têm caso;
- na ordem por `nextDate`, a encerrada entra pela data guardada, que a resposta omite;
- `cover`, `lint`, `api:check` e `mutation:diff` completos não foram rodados neste confronto.

### Segundo confronto

**2026-12-30, `qa-tester`, sobre `4148212`: CONFORME.** O commit só troca os dias de exemplo (`startDate` e os três
`nextDate`) para `2030-02-10`, no `RecurrenceController` e no `api.yml`. O caso que estava vermelho passa (17 de 17 em
`ContratoPublicadoTest`), e o `OpenApiSnapshotIT` confirma o `api.yml` igual ao gerado (4 de 4).

Os mutantes e as lacunas do primeiro confronto continuam valendo; nem uns nem as suítes completas foram repetidos aqui.

**Casos a mais, para o portão de cobertura** (`transactions.domain` em 0,92 de linhas, mínimo 0,95), todos verdes: a ida e
volta de `parse` e `rrule()` e a recusa do que não é regra nossa; a excluída entre a lista e a leitura; a encerrada editada
que continua encerrada; a categoria pedida que não existe e a que sumiu no meio; o `PATCH` que perde para o `DELETE` (404);
o segundo lote do job no banco; e a listagem descendente com desempate por `id`. Fecham a lacuna da ordem, conferida com o
mutante sem o desempate (morto). Fica de fora o `default` da ordem, que a borda não deixa alcançar. `parse` aceita
`FREQ=MONTHLY` e `FREQ=YEARLY` sem dia; só o `CHECK` da V16 impede que isso chegue a ele.

**Suíte completa, loop principal, já junta com a M-0057 fechada:** `cover` 2808 + 1060, `lint` e `api:check` verdes; `mutation:diff` 509 de 566 (90%).
