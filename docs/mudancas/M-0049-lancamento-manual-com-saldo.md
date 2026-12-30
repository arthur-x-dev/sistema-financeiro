---
id: M-0049
titulo: Criar, ver, editar e apagar uma transação manual, com o saldo da conta sempre certo
origem: docs/fases/fase-2.md, seção «M-0049», com as regras da seção 1, as 4.2, 4.4 e 4.5 e as decisões D1 a D9 (aprovadas pelo Arthur em 2026-12-29)
status: fechada
# expectativa_commit: o hash do commit `test(...)`, preenchido ao commitar a expectativa.
expectativa_commit: c6e6791
ultimo_commit: 7a152f9
arquivos:
  - backend/src/main/java/com/fintrack/transactions/**
  - backend/src/main/java/com/fintrack/accounts/application/**      # porta que move o saldo
  - backend/src/main/java/com/fintrack/accounts/api/AccountController.java   # ampliado: o DELETE passa a poder dar 409, e o contrato declara
  - backend/src/main/java/com/fintrack/accounts/infrastructure/**   # o UPDATE relativo e o estouro como 409
  - backend/src/main/java/com/fintrack/categories/application/**    # porta que segura a categoria (G4)
  - backend/src/main/java/com/fintrack/categories/infrastructure/CategoryStoreJdbc.java
  - backend/src/main/resources/db/migration/V12__*.sql
  - backend/src/main/resources/messages.properties
  - backend/src/main/resources/messages_pt_BR.properties
  - docs/artifacts/api.yml
  - docs/artifacts/schema.yml
  - docs/artifacts/README.md
  - docs/security.md   # só as quatro linhas da matriz de autorização
fora_do_escopo:
  - "`users/**`: o fuso vem de `FindProfile`, que já existe; o expurgo avisa por `AccountPurging`"
  - "`security/**` e `shared/**`: rota protegida por padrão; dinheiro, texto, `Accept`, erro e auditoria prontos"
  - "`backend/pom.xml` e `Taskfile.yml`: `transactions`, `accounts` e `categories` já estão no alcance da mutação"
  - "Listagem e busca (M-0050), aprendizado (M-0052), tags (M-0053), transferência (M-0054), parcelas e data futura (M-0055)"
  - "`external_id`, `fingerprint` e `bank_connection_id` (Fase 3, D2) e `recurrence_id` (V16)"
  - "`README.md` e o texto corrido do `docs/security.md`: M-0058"
testes:
  # novos
  - backend/src/test/java/com/fintrack/transactions/SaldoConcorrenteIT.java
  - backend/src/test/java/com/fintrack/transactions/TransacoesE2E.java
  - backend/src/test/java/com/fintrack/transactions/api/TransacoesWebTest.java
  - backend/src/test/java/com/fintrack/transactions/application/LivroDeTeste.java
  - backend/src/test/java/com/fintrack/transactions/application/TransacaoServiceTest.java
  - backend/src/test/java/com/fintrack/transactions/application/SaldoPropriedadeTest.java
  - backend/src/test/java/com/fintrack/transactions/infrastructure/TransacaoNaPortaIT.java
  - backend/src/test/java/com/fintrack/accounts/application/MovimentoDeSaldoTest.java
  - backend/src/test/java/com/fintrack/categories/application/TravaDaCategoriaTest.java
  # linhas novas em teste de varredura
  - backend/src/test/java/com/fintrack/security/MatrizDeAutorizacao.java
  - backend/src/test/java/com/fintrack/security/PreparosDaMatriz.java
  - backend/src/test/java/com/fintrack/architecture/FintrackArchRules.java
  - backend/src/test/java/com/fintrack/contract/ContratoPublicadoTest.java
  - backend/src/test/java/com/fintrack/contract/ExemplosDeErroReaisE2E.java   # ampliado: 409 que depende de estado, sem If-Match
  - backend/src/test/java/com/fintrack/shared/web/AcceptNaoAtendidoWebTest.java
  - backend/src/test/java/com/fintrack/users/LgpdColetaIT.java
  - backend/src/test/java/com/fintrack/users/LgpdExpurgoIT.java
  - backend/src/test/java/com/fintrack/migration/IndicesERestricoesIT.java
  - backend/src/test/java/com/fintrack/build/EsquemaDocumentadoTest.java
artefatos:
  - docs/artifacts/api.yml
  - docs/artifacts/schema.yml
  - docs/artifacts/README.md
regras: [2, 5, 7]
---

## O quê
Quem está autenticado cria, vê, edita e apaga as próprias transações (`POST /transactions`; `GET`, `PATCH` e `DELETE
/transactions/{id}`, todas `USER`). Em qualquer ordem de pedidos, inclusive simultâneos, o saldo de cada conta é a abertura
mais os créditos menos os débitos das efetivadas vivas.

## Por quê
É o primeiro número que dois pedidos mudam ao mesmo tempo (`fase-2.md`, seção 4.5): ler, somar em Java e gravar perde
lançamento.

## Como
**Banco (V12).** `transactions` com o DER menos o da Fase 3 e da V16: `id`, `user_id`, `account_id`, `amount`, `currency`,
`direction`, `status`, `booked_at`, `description`, `merchant_name`, `category_id`, `category_source`, `origin`,
`transfer_group_id`, `installment_group_id`, `installment_number`, `installment_total`, `international`, `duplicate_of_id`,
`notes`, «aud» e «sd». `CHECK` de `amount > 0`, moeda, `direction`, `status`, `category_source`, `origin` e do par de
parcela. FKs `RESTRICT` (`user_id`, `account_id`, `category_id`, `duplicate_of_id`), cada uma com índice **não parcial que
comece por ela**, mais os três do ADR-0001: `(user_id, booked_at DESC)`, `(account_id, booked_at DESC)` e
`(user_id, category_id, booked_at)`. Este último não serve à FK de `category_id`. Sem `GRANT`.

**Ordem de trava (única):** categoria (`for share`), depois a linha de `transactions`, depois as de `accounts` por `id`.
- O saldo só muda por `balance = balance + ?` com `user_id` e `deleted_at IS NULL`. Zero linhas: 400 em `accountId`, e a
  transação de banco é desfeita.
- `PATCH`: lê sem trava, confere a versão, grava com `version = ?` e só então move o saldo, com os valores lidos (a versão
  garante que são os atuais). Troca de conta move as duas, na ordem do `id` (a do texto do UUID, igual à do banco).
- `DELETE`: `UPDATE ... RETURNING`, e desfaz o que a linha devolvida diz.
- Estouro do `NUMERIC(19,4)` é 409, inclusive no `PATCH` de `openingBalance` de `accounts`, que hoje daria 500.

**Entrada.** `accountId`, `amount` (`Money` > 0, na moeda da conta), `direction`, `bookedAt` (texto ISO 8601 com fuso),
`description` e, opcionais, `merchantName`, `categoryId`, `notes`, `international` (booleano, padrão `false`). Textos pelos
limites do G5. `PATCH` exige `If-Match` e um campo ao menos; `null` limpa `merchantName`, `categoryId` e `notes`. Conta ou
categoria inexistente, excluída ou alheia no corpo: 400 no campo, com a mesma mensagem. Categoria contra a direção (G2):
400 em `categoryId` se ele veio, senão em `direction`.

**Resposta.** `id`, `accountId`, `amount`, `direction`, `status` (`POSTED`), `bookedAt`, `description`, `categorySource`
(`USER` com categoria, `NONE` sem), `origin` (`MANUAL`), `international`, `version` e `createdAt` sempre; `merchantName`,
`categoryId` e `notes` omitidos sem valor. `POST` é 201; `GET` e `PATCH` mandam a `ETag`; `DELETE` é 204, lógico, e a
segunda vez é 404. `operationId`: `criarTransacao`, `lerTransacao`, `editarTransacao`, `excluirTransacao`.

**D9.** `transactions` ouve `AccountDeleted` (transação viva: `ConflitoException`), `CategoryDeleted` (só as da pessoa:
`category_id` nulo, `NONE`, versão nova) e `AccountPurging`, este com `@Order` antes dos de `accounts` e `categories`.

**Trilha:** `TRANSACTION_CREATED`, `TRANSACTION_UPDATED` (`fields`) e `TRANSACTION_DELETED`, entidade `transaction`, sem
valor nem texto. `toString()` de view e comandos sem valor nem texto.

**Assinaturas que os testes usam** (o resto é do implementador):

- `transactions.domain.Direction` (`CREDIT`, `DEBIT`).
- `application.port.in`: `Transaction(id, accountId, Money amount, direction, Status status, bookedAt, description,
  merchantName, categoryId, CategorySource categorySource, Origin origin, notes, boolean international, createdAt,
  long version)`, com os três enums aninhados; `CreateTransaction.create(Command(userId, accountId, amount, direction,
  bookedAt, description, merchantName, categoryId, notes, boolean international, ip))`;
  `UpdateTransaction.update(Command(userId, id, long expectedVersion, accountId, amount, direction, bookedAt, description,
  merchantName, categoryId, notes, Boolean international, Set<String> cleared, ip))`; `FindTransaction.find(userId, id)`;
  `DeleteTransaction.delete(userId, id, ip)`.
- `application.port.out.TransactionStore`: `insert`, `find`, `update(userId, mudada, versaoEsperada, agora)` (`Optional`),
  `softDelete(userId, id, agora)` (`Optional`), `existsInAccount`, `uncategorize(userId, categoryId, agora)`, `purge`.
- `application.TransactionService(TransactionStore, FindAccount, MoveBalance, LockCategory, FindProfile,
  TrilhaDeAuditoria, Clock, TransactionOperations)`; `api.TransactionController`.
- `accounts.application.port.in.MoveBalance.move(userId, accountId, Money delta)` (`boolean`), implementada pelo
  `AccountService`; `AccountStore.move(userId, id, delta, Instant)` (`boolean`). Não sobe `version`.
- `categories.application.port.in.LockCategory.lock(userId, id)` (`Optional<Category>`), implementada pelo
  `CategoryService`; `CategoryStore.share(userId, id)`, com `for share`.

**Armadilhas:** ouvintes numa classe `*Jdbc*`, como na M-0048, senão o gate de mutação a conta sem teste; o exemplo de
criação do `api.yml` é enviado à rota pelo `TransacoesE2E`, trocada só a conta (sem `categoryId`); o `PATCH` do contrato
precisa admitir `null` nos três opcionais; o perfil `openapi` precisa dos casos de uso sem banco; `boolean` primitivo no
corpo faz o Jackson recusar o campo ausente; ver `docs/references/armadilhas-de-rota-e-contrato.md`.

**Tamanho:** 27 arquivos estimados em `backend/src/main`. Sem corte proposto (G7).

**Referência de implementação:** houve, num clone fora da árvore, só pela corrida e pela ordem de trava (serviço, SQL,
portas novas e um controller mínimo). Não entra no commit.

## Varredura (3a)
| Comando | Achado |
|---|---|
| `git grep -lwE "transactions?\|TransactionStore\|TransactionService" -- backend/src/main frontend README.md Taskfile.yml .github tests docs/security.md docs/artifacts` | só a palavra no sentido de transação de banco; módulo novo, sem quem o importe |
| `git grep -nE "AccountStore\b\|AccountService\(\|CategoryStore\b\|CategoryService\(" -- backend/src` | uma implementação de cada porta de saída; os testes usam `mock` e o construtor não muda |
| `git grep -lE "NAO_NASCIDOS\|MatrizDeAutorizacao\b\|PreparosDaMatriz\|OMITIVEIS\|AccountPurging" -- backend/src/test tests` | os de `testes:`; `ExemplosDeErroReaisE2E`, `OpenApiCompletudeIT` e `security-secoes.sh` pegam a rota nova sem mudar |
| `git grep -nE "AccountDeleted\|CategoryDeleted" -- backend/src/main` | só quem publica: ninguém ouve ainda |
| `git grep -nE "versao_do_esquema" -- docs backend/src/test` | `schema.yml` (11 → 12); o `EsquemaDocumentadoTest` cobra |
| `git grep -nE "api/v1/(accounts\|categories)" -- tests Taskfile.yml .github docs/artifacts/README.md README.md` | a lista de rotas do `docs/artifacts/README.md`; `smoke.sh` não muda (M-0058) |

Comportamento antigo que muda: `"transactions"` sai de `NAO_NASCIDOS`; excluir conta em uso passa a 409 (nenhum teste
atual exclui conta com transação).

## Testes
Cada caso tem a linha `prova: … · mata: …`. O `PreparosDaMatriz` passa a trocar `{id}` no corpo pelo recurso da semente.

As corridas têm ordem forçada: um gatilho de teste segura a primeira escrita com as travas que ela já tem, ou uma conexão
de fora trava uma linha e sonda, com `for no key update nowait`, que a seguinte ainda está livre. Os casos de 20 threads × 5
são a rede por cima, não a prova.

**Medido em 2026-12-30**, sobre `71d7530` (M-0047 e M-0048).

**Sem a implementação, compilação.** `task test` para no `testCompile` (o `javac` corta a lista em 100 erros): faltam
`com.fintrack.transactions.application.port.in`, `...transactions.domain` e `...categories.application.port.in`, em
`TransacoesWebTest`, `TransacaoServiceTest`, `SaldoPropriedadeTest`, `LivroDeTeste`, `TransacaoNaPortaIT` e
`AcceptNaoAtendidoWebTest`.

**Sem a implementação, execução** (fora os arquivos que não compilam e o `target/` anterior), `task test:filtro` com
`TransacoesE2E,SaldoConcorrenteIT,MatrizDeAutorizacaoE2E,IndicesERestricoesIT,LgpdColetaIT,LgpdExpurgoIT,ArchitectureRulesTest,EsquemaDocumentadoTest,ContratoPublicadoTest,ScriptsDeInfraTest`:
147 casos, 53 falhas e 13 erros.

| Teste | Vermelho | Saída |
|---|---|---|
| `SaldoConcorrenteIT` | 42/42 | a rota responde 404 |
| `TransacoesE2E` | 9/9 | rota fora do contrato; `api.yml sem /api/v1/transactions` |
| `MatrizDeAutorizacaoE2E` | 3/7 | linhas da matriz sem rota; `POST /api/v1/transactions` dá 404 |
| `IndicesERestricoesIT` | 3/43 | `relation "transactions" does not exist` |
| `LgpdColetaIT` | 3/6 | `bad SQL grammar [insert into transactions ...]` |
| `LgpdExpurgoIT` | 1/1 | `tabela nova com user_id: semeie-a aqui e apague-a no expurgo` |
| `ArchitectureRulesTest` | 2/17 | `transactions` sem classe e fora de `NAO_NASCIDOS` |
| `EsquemaDocumentadoTest` | 1/11 | `deve_documentar_transactions_quando_a_v12_existe` |
| `ContratoPublicadoTest` | 1/8 | `entrada de OMITIVEIS que não existe mais no contrato` |
| `ScriptsDeInfraTest` | 1/3 | `security-secoes.sh`: a matriz não tem as linhas das rotas |

**Com a referência:** `SaldoConcorrenteIT` 42/42, `TransacaoServiceTest` 35/35, `SaldoPropriedadeTest`,
`TransacaoNaPortaIT` 4/4, `MovimentoDeSaldoTest`, `TravaDaCategoriaTest`, `AcceptNaoAtendidoWebTest`,
`MatrizDeAutorizacaoE2E`, `IndicesERestricoesIT`, `LgpdColetaIT` e `LgpdExpurgoIT` verdes; `task lint` verde.
`TransacoesE2E` 8/9, com o filtro de contrato desligado no envio (não há rota no `api.yml`): falta o caso do exemplo
publicado. `TransacoesWebTest` 16/65: o controller mínimo não valida a entrada, então **os 49 restantes nunca foram vistos
verdes**.

**Mutantes aplicados na referência, `SaldoConcorrenteIT` (42 casos), todos mortos:**

| Mutante | Falhas | Quem matou |
|---|---|---|
| travar sempre a conta antiga primeiro | 6 | ordem das contas e as 20 trocas cruzadas |
| categoria lida sem `for share` | 3 | categoria antes da transação; categoria sendo excluída |
| saldo lido em Java e gravado | 14 | soma sobre movimento em curso, 20 lançamentos, invariante |
| zero linhas no `UPDATE` do saldo ignorado | 5 | conta sendo excluída |
| `update` sem `version = ?` no `WHERE` | 6 | duas e vinte edições com a mesma `ETag` |
| `DELETE` que desfaz a leitura anterior | 2 | exclusão atrás da edição; edições contra exclusões |

**Mutantes do confronto além dos dos casos:** os itens (d) da matriz (leitura, edição e exclusão sem `user_id`); o ouvinte
de `AccountPurging` sem `@Order`; rota de gravação fora da recusa de `Accept`.

**Sem cobertura:** a regra 3 da 4.5 (lançamento que não move saldo também trava a conta) não tem caso observável aqui, porque
toda transação desta ficha é efetivada: é da M-0055. A ordem entre transações de um mesmo `uncategorize` e a de outro
`UPDATE` em lote (nenhum outro existe até a M-0054). Ouvintes e SQL só têm IT: o gate de mutação não os vê. O texto das
mensagens de 400 não é fixado, só o campo. `duplicate_of_id`, parcelas e `transfer_group_id` nascem sem uso.

**Fora desta ficha, achado na leitura:** o `PATCH` de `openingBalance` (M-0047) dá 500 quando o saldo estoura; o caso
`deve_responder_409_quando_o_saldo_estoura_sem_gravar_nada` o cobre aqui.

**Emenda (2026-12-30), causa proposta `E`:** o 409 das duas exclusões (conta em uso e estouro ao desfazer) não estava no
contrato; declarado, o `ExemplosDeErroReaisE2E` reprovava as duas, porque o `instance` genérico dá 404. Cada uma ganhou um
preparo que provoca o 409 na rota; sem preparo e sem id próprio no exemplo, a operação continua reprovando.

## Gate (recomendada → alternativa)
- **G1. «Data futura»:** por dia no fuso do perfil (hoje inteiro vale; amanhã é 400), com piso em 1900-01-01 → comparar
  instantes (recusa o «hoje ao meio-dia» lançado de manhã), sem piso.
- **G2. Direção contra o `kind`:** `EXPENSE` só com `DEBIT`, `INCOME` só com `CREDIT`, `TRANSFER` recusada no lançamento
  manual (estorno vai em «Reembolsos») → qualquer categoria em qualquer direção.
- **G3. Excluir a categoria muda a transação:** sobe `version` (a ETag velha vira 409) → versão parada.
- **G4. Categoria segurada até o commit:** porta nova `LockCategory` em `categories` → aceitar a corrida, em que uma
  transação fica apontando para uma categoria excluída.
- **G5. Textos:** `description` e `merchantName` de 1 a 100 pela regra do nome de exibição; `notes` até 500, com quebra de
  linha → `description` até 255.
- **G6. Estouro na edição da abertura** (`accounts`, código da M-0047): entra aqui → ficha própria.
- **G7. Corte:** nenhum (27 arquivos) → o `PATCH` em ficha própria, como a fase indica.

Nenhuma muda ADR.

**Gate de 2026-12-30:** seguiram as recomendadas, sob a autorização geral do Arthur.

## Pronto quando
- [x] `task test:filtro -- 'TransacaoServiceTest,SaldoPropriedadeTest,TransacoesWebTest,MovimentoDeSaldoTest,TravaDaCategoriaTest,AcceptNaoAtendidoWebTest,ContratoPublicadoTest,EsquemaDocumentadoTest,ArchitectureRulesTest'` passa
- [x] `task test:filtro -- 'SaldoConcorrenteIT,TransacoesE2E,TransacaoNaPortaIT,LgpdColetaIT,LgpdExpurgoIT,IndicesERestricoesIT,MatrizDeAutorizacaoE2E,ExemplosDeErroReaisE2E'` passa
- [x] depois de 20 lançamentos simultâneos na mesma conta, `balance` é a abertura mais a soma
- [x] `task test`, `task cover`, `task lint`, `task api:check` e `task mutation:diff` verdes
- [x] `api.yml`, `schema.yml`, `docs/artifacts/README.md` e a matriz do `docs/security.md` no mesmo commit

## Confronto
_Preenchido pelo `qa-tester` depois do diff. Nunca por quem implementou._

### Veredito

**DIVERGE**: `bookedAt` com ano extremo responde 500, onde a ficha pede 400 em `bookedAt`. Saldo, travas, corridas,
isolamento e expurgo conferem.

**Janela:** `c6e6791..8813c17`. `task confrontar`: CONFORME (mecânico), 32 arquivos no escopo, nenhum fora. O único teste
alterado depois da expectativa é a emenda declarada do `ExemplosDeErroReaisE2E`; nada foi afrouxado para passar.

**Suíte:** `task test`, `task cover`, `task lint`, `task api:check` e `task mutation:diff` rodados pelo loop principal sobre
o commit em confronto, antes das linhas de teste que este confronto acrescentou.

### O que precisa mudar

**1. Data fora do que o dia local representa dá 500** (`POST` e, pelo mesmo caminho, `PATCH`). Medido na rota com
`+999999999-12-31T23:59:59-18:00` e `-999999999-01-01T00:00:00+18:00`: `500 internal`. `exigirData` chama
`LocalDate.ofInstant` antes de recusar, e o `DateTimeException` escapa. Fere o G1 («futuro é 400», piso de 1900).
**Causa proposta `I`** (`TransactionService.exigirData`); os casos da expectativa paravam em 1899 e no dia seguinte.
**Conserto sugerido:** recusar pelo `Instant`, com folga de fuso, antes de converter (abaixo de `1899-12-30T00:00:00Z` ou
acima de `clock.instant()` mais 2 dias é `validation.data-lancamento`), e só então comparar o dia. Vermelho à espera:
duas linhas novas em `TransacaoServiceTest.deve_aceitar_ate_o_fim_de_hoje_no_fuso_da_pessoa_e_recusar_o_dia_seguinte`.

### Mutantes

Num clone, aplicados e restaurados por script de troca exata, com o `sha256` conferido em cada restauração.

| Mutante | Resultado | Quem matou |
|---|---|---|
| sem `for share` na categoria | morto | categoria sendo excluída (2), categoria antes da transação |
| conta antiga sempre primeiro; conta nova sempre primeiro | mortos | ordem das contas, 20 trocas cruzadas |
| zero linhas no saldo ignorado | morto | conta sendo excluída (lançar e trocar de conta) |
| `DELETE` desfaz o que leu antes | morto | exclusão atrás da edição |
| saldo lido e somado em Java | morto | 15 casos, com a invariante |
| `update` sem `version = ?` | morto | duas e vinte edições com a mesma `ETag` |
| evento `AccountDeleted` antes do `softDelete` | morto | exclusão atrás do lançamento |
| sem o ouvinte de `AccountDeleted` | morto | corridas e `TransacoesE2E` |
| expurgo sem `@Order` | morto | `LgpdExpurgoIT` |
| leitura e exclusão sem `user_id` (item (d)) | mortos | `MatrizDeAutorizacaoE2E` |
| só a edição sem `user_id` (item (d)) | morto pela porta; a matriz não vê, porque a leitura anterior filtra | `TransacaoNaPortaIT` |
| `find`, `update`, `softDelete`, `existsInAccount`, `uncategorize` e `purge` sem cada filtro de dono, `deleted_at`, versão, conta ou categoria; `version` parada; `category_source` mantida | mortos, salvo o da última linha | `TransacaoNaPortaIT` |
| `MOVE` sem `deleted_at`; `MOVE` subindo `version` | mortos | corridas da conta; `TransacoesE2E` |
| `share` sem dono; `share` sem `deleted_at` | mortos | `TransacoesE2E`, categoria sendo excluída |
| qualquer erro do banco vira 409 | morto | falha do saldo que tem de ser 500 |
| entrada de `conflitosDeEstado` retirada | morto | `ExemplosDeErroReaisE2E` |
| `update` que não grava a categoria trocada ou limpa | **sobreviveu** a 90 casos; morto depois da emenda | `deve_gravar_na_edicao_toda_coluna_que_muda` |
| `update` que não grava `international` | **sobreviveu** a 90 casos; morto depois da emenda | o mesmo |
| `MOVE` sem `user_id` | **sobreviveu**; morto depois da emenda | `deve_mover_o_saldo_e_entregar_a_categoria_so_ao_dono_do_que_esta_vivo` |
| `uncategorize` sem `deleted_at` | **sobrevive** (só muda linha excluída, que nenhuma rota lê; sairia na exportação sem a categoria) | ninguém |

### Análise

- **Invariante:** não achei sequência que a quebre. O efeito antigo vem de valores que a versão garante; a troca de conta
  desfaz numa e aplica na outra na mesma transação de banco; zero linhas e estouro desfazem tudo.
- **Corridas que faltavam:** excluir a conta contra lançar nela e duas exclusões já tinham caso. Editar a descrição contra
  excluir a categoria não tinha: o código responde 409 e a transação fica sem categoria; o caso entrou.
- **22003:** só `accounts` traduz, e só esse `SQLSTATE`.
- **Emenda do `ExemplosDeErroReaisE2E`:** estreita (409, sem `If-Match`, id genérico e operação na tabela; entrada sem
  operação reprova). Como os demais, confere status e código, não o texto. O 409 do `POST`, sem parâmetro no caminho,
  fica fora dela; quem o provoca é o `TransacoesE2E`.
- **Contrato:** rotas, campos, obrigatórios, `null` nos três e status batem com o código; `schema.yml`, `README.md` e as
  quatro linhas da matriz conferem; no `AccountController` mudou só a declaração do 409.

### Emenda dos testes neste confronto

`TransacaoNaPortaIT` (dois casos), `SaldoConcorrenteIT` (um) e `TransacaoServiceTest` (duas linhas). Contra o código
atual, os dois primeiros passam (6/6 e 43/43) e o terceiro fica vermelho só nas duas linhas do item 1 (35 de 37).
`task lint` verde com eles.

### Ressalvas, sem reprovar

- `notes` vazia ou só de espaços é gravada como veio, e controle ou marca de direção passam. A ficha só limita o tamanho:
  aceito por ela; se não for o desejado, é decisão de gate.
- `"international": null` no `POST` vale `false`, embora o esquema publique `boolean`.
- O 409 do `PATCH /accounts/{id}` no contrato só fala de versão, e agora também é estouro (`openapi.contas.editar.409`):
  uma frase, a corrigir junto do item 1.
- Sem caso próprio: fusos `Pacific/Kiritimati` e `Pacific/Pago_Pago` e horário de verão (o código usa a regra do fuso, e
  Tóquio e Honolulu já matam o fuso fixo); ouvintes e SQL seguem fora do gate de mutação.

### Segundo confronto

**CONFORME.** Conferida só a diferença `e71c72e..82a9c4d`: o conserto do item 1, o texto de `openapi.contas.editar.409`
(com o `api.yml`) e a emenda do primeiro confronto.

- **As duas datas extremas:** 400 em `bookedAt` na rota, no `POST` e no `PATCH`, sem gravar nada.
- **Intervalo não estreitou:** em `Pacific/Kiritimati` e `Pacific/Pago_Pago` o último segundo de hoje entra e o seguinte
  não; nesses dois e em `Asia/Tokyo` o primeiro instante de 1900 entra e o segundo anterior não.
- **Mutantes:** sem a guarda nova, reprovam as duas linhas extremas e o caso da rota (500); guarda do piso sem a folga de
  fuso, reprova o piso em `Asia/Tokyo`. `sha256` conferido na restauração.
- **409 da conta:** o texto agora diz versão ou limite do saldo, como o código.

**Casos acrescentados:** quatro linhas de fuso e `deve_comecar_o_piso_no_primeiro_instante_de_1900_no_fuso_da_pessoa` em
`TransacaoServiceTest`; `deve_responder_400_na_data_que_o_calendario_nao_representa` em `TransacoesE2E`. Com eles,
`TransacaoServiceTest` passa 44/44, `TransacoesE2E` 10/10 e `task lint` fica verde. A suíte completa é do loop principal.

**Rodados pelo loop principal em 2026-12-30, com o conserto:** `task cover` (2045 e 770 testes, cobertura atendida), `task mutation:diff`
(274 de 325, 84%), `task lint` e `task api:check` verdes.
