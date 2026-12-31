---
id: M-0065
titulo: Criar ou adotar a conta local de cada conta que vem da conexão bancária, com o saldo do banco
origem: docs/fases/fase-3.md, seção «M-0065», com a 5.1 (regra 7) e as decisões D4 e D5 (aprovadas pelo Arthur em 2026-12-30)
status: fechada
expectativa_commit: 213fcdd
ultimo_commit: 2be3aab
arquivos:
  - backend/src/main/java/com/fintrack/accounts/**
  - backend/src/main/resources/db/migration/V18__*.sql
  - backend/src/main/resources/messages.properties
  - backend/src/main/resources/messages_pt_BR.properties
  - docs/artifacts/api.yml          # por `task api:export`
  - docs/artifacts/schema.yml
fora_do_escopo:
  - "`integrations`: ninguém chama a porta ainda (M-0067). O expurgo das conexões não muda: a ordem é declarada em `accounts`"
  - "Desligar a conta da conexão ao desconectar (`DELETE /bank-connections/{id}`): M-0069"
  - "`transactions`: nada muda. A ingestão e o índice externo das transações são da M-0066"
  - "`POST` e `DELETE /accounts`: mesmo comportamento. Não há rota nova, então matriz de rotas e `docs/security.md` não mudam"
  - "`shared`, `users`, `auth`, `Taskfile.yml`, `backend/pom.xml`: `accounts` já está no alcance do PIT"
  - "Arquivar conta: não existe no projeto, só a exclusão lógica"
testes:
  - backend/src/test/java/com/fintrack/accounts/application/ContasExternasServiceTest.java
  - backend/src/test/java/com/fintrack/accounts/infrastructure/OrdemDoExpurgoTest.java
  - backend/src/test/java/com/fintrack/accounts/ContasExternasIT.java
  - backend/src/test/java/com/fintrack/accounts/SaldoInformadoConcorrenteIT.java
  - backend/src/test/java/com/fintrack/accounts/ContasE2E.java
  - backend/src/test/java/com/fintrack/accounts/api/ContasWebTest.java
  - backend/src/test/java/com/fintrack/migration/IndicesERestricoesIT.java      # colunas e chaves de `accounts` mudam
  - backend/src/test/java/com/fintrack/migration/MigracaoSobreDadosIT.java      # a V18 altera tabela com dado
  - backend/src/test/java/com/fintrack/users/LgpdColetaIT.java                  # lista toda coluna exportada
  - backend/src/test/java/com/fintrack/users/LgpdExpurgoIT.java                 # semeia a conta presa à conexão
  - backend/src/test/java/com/fintrack/contract/ContratoPublicadoTest.java      # lista todo campo que se omite
  - backend/src/test/java/com/fintrack/build/EsquemaDocumentadoTest.java         # ampliado em 2026-12-30: lista as colunas de `accounts`
artefatos:
  - docs/artifacts/api.yml
  - docs/artifacts/schema.yml
regras: [1, 2]
---

## O quê
Entregues as contas de uma conexão, cada uma vira uma conta local (criada ou adotada) com o saldo do banco; repetir não
duplica, conta excluída não renasce e a abertura de conta conectada não se edita.

## Por quê
Fase 3, M-0065. A M-0066 precisa do id local de cada conta externa para gravar as transações; hoje `accounts` não sabe de
onde a conta veio.

## Como

### V18
`accounts` ganha `bank_connection_id uuid` (FK `bank_connections`, `restrict`) e `external_id text`, os dois ou nenhum
(`CHECK`), e o índice único `ux_accounts_external (bank_connection_id, external_id)`, **não parcial**. Os últimos 4 dígitos já
têm coluna: `number_masked`, que na conta manual vem do `numberLast4` do `POST` ou do `PATCH`.

### Porta (os testes compilam contra isto), em `accounts.application.port.in`
- `LinkBankAccounts`: `Map<String, UUID> link(LinkBankAccountsCommand)`, id externo para id local. **Fica fora do mapa** a conta
  que a pessoa excluiu: a M-0066 ignora as transações do que não vier.
- `LinkBankAccountsCommand(userId, connectionId, institutionId ou nulo, List<BankAccount> accounts)`.
- `BankAccount(externalId, AccountType type, name, numberLast4 ou nulo, CurrencyCode currency, Money balance ou nulo)`.
- Nenhum `toString` mostra nome, final nem saldo. `accounts` não importa nada de `integrations`.
- `AccountView` ganha `UUID bankConnectionId` como último componente; o construtor de 12 argumentos fica, para a conta manual.
- `AccountService` implementa a porta, com o mesmo construtor. Em `AccountStore`: `Optional<Linked> findByExternalId(userId,
  connectionId, externalId)`, **inclusive excluída**, com `record Linked(UUID id, CurrencyCode currency, boolean deleted)`;
  `List<UUID> findAdoptable(userId, institutionId, type, currency, numberLast4)`; `boolean adopt(userId, id, connectionId,
  externalId, now)`; `boolean insertLinked(userId, AccountView, externalId)`, `false` se o par já existe (`on conflict do
  nothing`); `void reportBalance(userId, id, Money balance, now)`.

### Regras, numa transação só (a de quem chama, se houver)
1. Já ligada `(conexão, id externo)`: devolve o id; excluída, omite. Nome, instituição e final não são regravados.
2. Senão, **candidata**: conta viva da pessoa, sem conexão, com a mesma instituição, tipo, moeda e últimos 4. Só se for uma, e só
   se uma única conta **desta entrega** disputar essa combinação. Sem instituição ou sem final, nem procura.
3. Adota com `update … where bank_connection_id is null and deleted_at is null`. Perdeu, cria.
4. Cria com `insert … on conflict do nothing`; se o par já existe, relê. Nome do banco: sem controle, quebra de linha e inversor
   de escrita, aparado, cortado em 100 sem partir surrogate; sem nada visível, «Conta conectada».
5. **Saldo informado**, num `UPDATE` só, sobre a linha que ele trava: `opening_balance = informado − (balance −
   opening_balance)` e `balance = informado`. A soma das efetivadas é `balance − opening_balance` (a invariante da Fase 2).
   Sem saldo: conta nova abre em zero, e a existente não muda. Moeda diferente da conta: não grava. Cartão: o sinal é o que
   veio. Passou de `NUMERIC(19,4)`: `ConflitoException`, e a entrega inteira é desfeita.
6. Saldos gravados em ordem crescente de id (5.1, regra 5). A versão da conta não sobe.
7. Trilha: `ACCOUNT_CREATED` e `ACCOUNT_LINKED`, sem valor; o ajuste de saldo não é auditado.

### API
`AccountResponse.bankConnectionId` (opcional, omitido na conta manual; `externalId` nunca sai). `PATCH` com `openingBalance` em
conta conectada: 409 `conflict`, mesmo com o valor atual, e **a recusa também está no SQL** do `PATCH`, porque a adoção não
sobe a versão. A descrição do 409 no `api.yml` passa a citar o caso.

### LGPD
O ouvinte de `accounts` ganha `@Order` depois das transações e antes das conexões (anexos, `transactions`, `accounts`,
`integrations`). A exportação leva as duas colunas novas sozinha.

## Pronto quando
- [x] Os testes de `testes:` passam (vermelhos em `expectativa_commit`)
- [x] Depois do ajuste, `balance` é o informado e igual à abertura mais as efetivadas
- [x] `task test`, `task test:it`, `task test:e2e`, `task lint`, `task api:check` e `task mutation:diff` verdes
- [x] `docs/artifacts/api.yml` e `schema.yml` com a V18, no mesmo commit

**Referência:** houve, em clone fora da árvore, só da V18, do SQL e da porta, por ser migration sobre dado e corrida.

## Varredura do raio

| Busca (em `backend/src`, `tests/`, `docs/`, `Taskfile.yml`) | Achado | Destino |
|---|---|---|
| `grep -rn "new AccountView("` | 6 testes e 2 classes de `accounts` constroem a visão | o construtor de 12 argumentos fica |
| `grep -rn "AccountPurging"` | 6 ouvintes; anexos e transações já ordenados, os demais não | `@Order` em `accounts` |
| `grep -rn number_masked` e `'accounts'` nos testes | `IndicesERestricoesIT`, `LgpdColetaIT`, `LgpdExpurgoIT`, `MigracaoSobreDadosIT` | `testes:` |
| `grep -n AccountResponse ContratoPublicadoTest` | lista de campos omitidos | `testes:` |
| `EsquemaDocumentadoTest` | migration nova exige `schema.yml` | `arquivos:` |
| `grep -rn "openapi.contas.editar.409"` (texto antigo) | só os bundles e o `api.yml`; nenhum teste compara | `arquivos:` |
| `MatrizDeAutorizacao`, `AcceptNaoAtendidoWebTest`, `ExemplosDeErro*`, `docs/security.md`, `PitAlcanceTest` | sem rota, tabela, código de erro ou pacote novo | nada |
| `grep -rn "implements .*AccountStore"` nos testes | nenhum dublê escrito à mão | nada |

## Casos: o que provam e o que matam
Cada caso traz `prova:` e `mata:` no próprio teste.

## Perguntas do gate
A recomendada vem primeiro.

| # | Pergunta | Recomendada | Alternativa |
|---|---|---|---|
| G1 | O que é «outra conexão viva», se `accounts` não vê `integrations`? | **Conta com `bank_connection_id` está ocupada**; a M-0069 desliga ao desconectar (porta nova em `accounts`, já nos `arquivos:` dela). Motivo: sem ciclo, e a desconectada volta a ser editável | o comando leva os ids das conexões vivas: a desconectada seguiria com a abertura travada |
| G2 | A regra 7 da 5.1 manda somar as efetivadas num segundo comando | **Um `UPDATE` só, pela invariante.** Motivo: somar `transactions` de dentro de `accounts` criaria ciclo entre os módulos, e a linha travada já é a mais nova | porta que `transactions` implementa, com dois comandos |
| G3 | Retorno para a conta excluída | **Fora do mapa.** Motivo: a M-0066 não tem como gravar nela por engano | devolver o id com uma marca |
| G4 | «Não renasce» vale numa conexão nova? | **Não: vale na mesma conexão** (inclusive reconectada). Motivo: conectar de novo é pedido novo da pessoa, e a excluída guarda o id externo da conexão antiga | lembrar por instituição, tipo e final, que é adivinhar |
| G5 | Duas contas da entrega iguais em tipo, moeda e final, com uma candidata | **Nenhuma adota.** Motivo: errar mistura duas contas | a primeira leva |
| G6 | Falta instituição ou últimos 4 | **Cria.** Motivo: a D5 só adota a conta igual | adotar por tipo e moeda |
| G7 | Mostrar a conexão na API | **`bankConnectionId`, aditivo.** Motivo: o front trava o campo da abertura e liga à conexão | `connected: boolean`; ou nada |
| G8 | O que mais do `PATCH` e do `DELETE` muda | **Nada.** Motivo: nome, final e cartão são da pessoa, e o vínculo é pelo id externo; o `DELETE` segue a regra das transações | travar também instituição e final |
| G9 | Banco passa a informar outra moeda para a mesma conta | **Devolve o id e não grava o saldo**; a M-0066 recusa a transação de outra moeda. Motivo: não há conversão | omitir do mapa |
| G10 | Nome do banco fora da regra do nome | **Limpar e cortar.** Motivo: um nome ruim não pode parar a sincronização | recusar a entrega |
| G11 | Lançamento manual em conta conectada | **Continua aceito**; o próximo saldo do banco o absorve na abertura (D4). Motivo: a fase não o proíbe | 409 no `POST /transactions`, que amplia a ficha |

**Gate de 2026-12-30:** seguiram as recomendadas, sob a autorização geral do Arthur. A G2 troca os dois comandos da regra 7 da 5.1
por um só, com o mesmo resultado; a G1 deixa à M-0069 desligar a conta ao desconectar.

**Emenda de 2026-12-30, do 1º confronto** (sob a autorização geral do Arthur; vale sobre o «Como»):
- **Índice:** `ux_accounts_external (bank_connection_id, external_id) where bank_connection_id is not null`, com o mesmo predicado no
  `on conflict`: pelo `CHECK` equivale a `external_id`, e ainda serve à busca por conexão. A excluída continua ocupando o par. Sem o predicado, o Postgres trata `external_id` como coluna de chave, e a adoção
  entra em deadlock com a transferência, que trava a conta pela chave estrangeira.
- **Adoção:** o `UPDATE` repete a condição da busca (instituição, tipo, moeda e final). Conta editada no meio não é adotada, e cria-se
  outra. `AccountStore.adopt(userId, id, connectionId, institutionId, BankAccount, now)`.
- **Id externo repetido na entrega:** vale a última ocorrência, e a disputa da G5 conta ids distintos.

## Sem cobertura
- A ordem de trava na adoção de várias contas ao mesmo tempo: o teste cobre a ordem dos saldos, por dublê.
- Entregas da mesma conexão com várias contas em ordens diferentes: a M-0067 as serializa pela trava da conexão (5.1).
- Conta de outra conexão com `connectionId` de outra pessoa: quem chama tira os dois da mesma linha; não há porta HTTP.
- `external_id` na exportação sai, por ser dado da conta da pessoa: não há caso que o proíba.

## Confronto
_Preenchido pelo `qa-tester` depois do diff. Nunca por quem implementou._

### Confronto, 2026-12-30 (`213fcdd`..`407b731`): **DIVERGE**

O diff não altera teste. Três defeitos, com casos vermelhos; as causas são propostas, e quem confirma é o Arthur.

1. **Adoção da conta que deixou de ser igual, causa `E`.** Se a pessoa edita a instituição ou o final entre a busca e a adoção, o
   `update` só confere «sem conexão e viva» e adota assim mesmo: o saldo do banco vai para uma conta que já não é a candidata, e
   não há como desligar antes da M-0069. O código fez o que a regra 3 manda; a regra é que não repete os critérios. Caso:
   `nao_deve_adotar_a_conta_que_deixa_de_ser_igual_entre_a_busca_e_a_adocao` (dois vermelhos).
2. **Deadlock na adoção com transferência, causa `E`.** `ux_accounts_external`, não parcial, faz de `external_id` coluna de chave
   para o Postgres: a adoção toma trava que conflita com a da chave estrangeira de `transactions`. Entrega que adota uma conta e
   toca outra, com transferência entre as duas em curso, termina em `deadlock detected` (500 na transferência ou entrega
   desfeita). Sondado em clone: com o índice `where external_id is not null` e o mesmo predicado no `on conflict`, o caso passa. A
   correção muda «não parcial» na ficha e o `doesNotContain("WHERE")` de `IndicesERestricoesIT` (emenda da expectativa). Caso:
   `deve_adotar_duas_contas_sem_deadlock_com_uma_transferencia_entre_elas`.
3. **Conta repetida na mesma entrega não adota, causa `I`** (ou `E`: a ficha não fala em id externo repetido). A disputa conta
   linhas da lista, não contas: a mesma conta duas vezes cria outra ao lado da manual, e o dinheiro aparece em dobro. O conector
   não garante id único. Caso: `deve_adotar_a_candidata_quando_o_banco_repete_a_mesma_conta_na_entrega`.

A correção do 1 tende a mudar a assinatura de `adopt`, que `ContasExternasServiceTest` dubla: é emenda, do `qa-tester`.

**Erro da expectativa, causa `E`, corrigido aqui:** `EsquemaDocumentadoTest` não listava `bank_connection_id` nem `external_id`.

**Casos acrescentados, verdes:** conta excluída entre a busca e a adoção; excluída entre a busca e o ajuste (o saldo não muda);
conta própria adotada mesmo com outra pessoa tendo uma igual.

**Rodada final** (`test:filtro`, com `ArchitectureRulesTest`): 266 casos, só os 4 vermelhos acima. `cover`, `mutation:diff`, `lint`
e `api:check` ficam com o loop principal.

**Mutantes** à mão, em clone, restaurados ao fim (árvore conferida). Três rodadas levaram dois mutantes juntos, cada um julgado
pelo seu próprio caso:

| Mutante | Resultado |
|---|---|
| adoção sem `deleted_at is null` | morto só pelo caso novo |
| adoção sem `bank_connection_id is null` | morto |
| candidata sem filtro de dono | o caso declarado sobrevive sozinho (a adoção também filtra o dono) e só morria por sobra de outros casos; morto pelo novo |
| busca por id externo com `deleted_at is null` | morto |
| abertura = saldo informado | morto |
| ajuste de saldo sem `deleted_at is null` | sobreviveu; morto pelo caso novo |
| `PATCH` sem a recusa no SQL | morto |
| saldos sem a ordem por id | morto |
| ouvinte de `accounts` sem `@Order` | morto |
| ajuste sem traduzir o estouro em 409 | morto |

Os demais `mata:` declarados não foram aplicados; os de Java são o alcance do `mutation:diff`.

**Para as próximas**
- **M-0066:** o mapa pode trazer conta excluída **durante** a entrega; a ingestão confere se a conta está viva. A conta adotada
  chega com os lançamentos manuais.
- **M-0067:** montar `BankAccount` só a partir de `ExternalAccount`, que valida o final: `BankAccount` não valida, e a violação de
  `CHECK` levaria a linha (nome e saldo) no detalhe da exceção. Saldo que não cabe desfaz a entrega inteira a cada tentativa: a
  ficha decide o que fazer com a conexão. O mesmo id externo com dados diferentes, e duas candidatas, viola o índice único.
- **M-0069:** desligar limpa as duas colunas juntas (`CHECK`). Enquanto o índice for não parcial, desligar várias contas tem a
  mesma trava forte do item 2.

### 2º confronto, 2026-12-30 (`407b731`..`2be3aab`): **CONFORME**

O código cumpre a «Emenda de 2026-12-30»; os três defeitos do 1º confronto estão consertados. Os quatro casos vermelhos e os três
do id repetido passam.

- **Deadlock:** o caso passa com o predicado `bank_connection_id is not null`. A adoção que perde na rechecagem mantém a linha
  travada até o commit, e a transferência só espera: as travas seguem em ordem crescente de id.
- **Invariante:** com id repetido, na adoção e na conta já ligada, o saldo é o da última ocorrência e a conta continua fechando.

**Casos ajustados ou acrescentados:** o predicado novo em `IndicesERestricoesIT`; tipo e moeda na conta que muda entre a busca e a
adoção (sem eles, tirar esses dois critérios não matava nada); adoção recusada com transferência em curso; invariante com id
repetido; a primeira ocorrência da adoção repetida passou a ter o mesmo final, para a unidade ver a disputa que conta linhas.

**Mutantes**, um por vez, em clone, com `sha256sum` conferido em cada restauração, todos mortos:

| Mutante | Quem matou |
|---|---|
| índice sem o predicado | `IndicesERestricoesIT` e os dois casos de deadlock |
| adoção sem a instituição | conta que deixa de ser igual |
| adoção sem o tipo | conta que deixa de ser igual (caso novo) |
| adoção sem a moeda | conta que deixa de ser igual (caso novo) |
| adoção sem o final | conta que deixa de ser igual |
| primeira ocorrência no lugar da última | três casos de unidade e a invariante |
| disputa contando linhas | a invariante; na unidade sobrevivia, e passou a morrer com o caso ajustado |

**Rodada final** (`test:filtro`, com `ArchitectureRulesTest`, `EsquemaDocumentadoTest` e `LgpdExpurgoIT`): 272 casos verdes.
`cover`, `mutation:diff`, `lint` e `api:check` ficam com o loop principal.

**Sem cobertura:** a transferência é imitada pelos mesmos `insert` e `update` em SQL, não pela porta `CreateTransfer`.

**Para as próximas:** a ressalva da M-0069 no 1º confronto caiu: com o índice parcial, desligar não toma a trava forte.

**Suíte completa, loop principal (2026-12-30), com a M-0064 junto:** `task lint`, `task cover` (3258 testes de unidade e 1197 de
integração e E2E), `task api:check` e `task mutation:diff` (107 de 125, 86%) verdes; `gitleaks` sobre o histórico, sem achado.
