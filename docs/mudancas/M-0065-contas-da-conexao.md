---
id: M-0065
titulo: Criar ou adotar a conta local de cada conta que vem da conexão bancária, com o saldo do banco
origem: docs/fases/fase-3.md, seção «M-0065», com a 5.1 (regra 7) e as decisões D4 e D5 (aprovadas pelo Arthur em 2026-12-30)
status: em-execucao
expectativa_commit: 213fcdd
ultimo_commit: 407b731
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
- [ ] Os testes de `testes:` passam (vermelhos em `expectativa_commit`)
- [ ] Depois do ajuste, `balance` é o informado e igual à abertura mais as efetivadas
- [ ] `task test`, `task test:it`, `task test:e2e`, `task lint`, `task api:check` e `task mutation:diff` verdes
- [ ] `docs/artifacts/api.yml` e `schema.yml` com a V18, no mesmo commit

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

## Sem cobertura
- A ordem de trava na adoção de várias contas ao mesmo tempo: o teste cobre a ordem dos saldos, por dublê.
- Entregas da mesma conexão com várias contas em ordens diferentes: a M-0067 as serializa pela trava da conexão (5.1).
- Conta de outra conexão com `connectionId` de outra pessoa: quem chama tira os dois da mesma linha; não há porta HTTP.
- `external_id` na exportação sai, por ser dado da conta da pessoa: não há caso que o proíba.

## Confronto
_Preenchido pelo `qa-tester` depois do diff. Nunca por quem implementou._
