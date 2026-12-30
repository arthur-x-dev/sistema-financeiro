---
id: M-0047
titulo: Listar instituições e criar, ver, listar, editar e excluir contas e cartões
origem: docs/fases/fase-2.md, seção «M-0047», com as regras da seção 1, as 4.2, 4.4 e 4.5 e as decisões D1, D2, D4, D7, D9 e D11 (aprovadas pelo Arthur em 2026-12-29)
status: fechada
# expectativa_commit: o hash do commit `test(...)`, preenchido ao commitar a expectativa.
expectativa_commit: 8a179be
ultimo_commit: 671a9b3
arquivos:
  - backend/src/main/java/com/fintrack/accounts/**
  - backend/src/main/resources/db/migration/V10__*.sql
  - backend/src/main/resources/messages.properties
  - backend/src/main/resources/messages_pt_BR.properties
  - docs/artifacts/api.yml
  - docs/artifacts/schema.yml
  - docs/artifacts/README.md
  - docs/security.md   # só as seis linhas da matriz de autorização
fora_do_escopo:
  - "`security/**`: `anyRequest().authenticated()` já cobre as rotas, e o CORS já libera PATCH, `If-Match` e `ETag`"
  - "`users/**`: a exportação acha `accounts` pela coluna `user_id`, e o expurgo avisa por `AccountPurging`"
  - "`shared/**`, `pom.xml` e `Taskfile.yml`: dinheiro e alcance da mutação vêm da M-0046"
  - "Mover o saldo por lançamento (porta que a M-0049 usará), recusar conta em uso e travar a linha: M-0049"
  - "Colunas de conexão bancária (Fase 3, D2) e `ispb`, nulo até alguém conferir na fonte oficial"
  - "`README.md` e o texto corrido do `docs/security.md`: M-0058"
testes:
  # novos
  - backend/src/test/java/com/fintrack/accounts/application/ContaServiceTest.java
  - backend/src/test/java/com/fintrack/accounts/api/ContasWebTest.java
  - backend/src/test/java/com/fintrack/accounts/ContasE2E.java
  - backend/src/test/java/com/fintrack/accounts/InstituicoesE2E.java
  - backend/src/test/java/com/fintrack/accounts/infrastructure/ContaNaPortaIT.java
  - backend/src/test/java/com/fintrack/accounts/ContaConcorrenteIT.java
  # linhas novas em teste de varredura
  - backend/src/test/java/com/fintrack/security/MatrizDeAutorizacao.java
  - backend/src/test/java/com/fintrack/security/PreparosDaMatriz.java
  - backend/src/test/java/com/fintrack/architecture/FintrackArchRules.java
  - backend/src/test/java/com/fintrack/contract/ContratoPublicadoTest.java
  - backend/src/test/java/com/fintrack/shared/web/AcceptNaoAtendidoWebTest.java
  - backend/src/test/java/com/fintrack/users/LgpdColetaIT.java
  - backend/src/test/java/com/fintrack/users/LgpdExpurgoIT.java
  - backend/src/test/java/com/fintrack/migration/IndicesERestricoesIT.java
  - backend/src/test/java/com/fintrack/build/EsquemaDocumentadoTest.java
  - backend/src/test/java/com/fintrack/contract/ExemplosDeErroReaisE2E.java   # emenda de 2026-12-30, em «Testes»
artefatos:
  - docs/artifacts/api.yml
  - docs/artifacts/schema.yml
  - docs/artifacts/README.md
regras: [2, 5, 7]
---

## O quê
Quem está autenticado lista as instituições (`GET /institutions`) e cria, vê, lista, edita e exclui as próprias contas e
cartões (`/accounts`). O saldo nasce igual à abertura e se desloca quando ela muda; a conta de outra pessoa é 404.

## Por quê
É a primeira entidade do domínio financeiro (`fase-2.md`, M-0047): a transação da M-0049 precisa de conta, de saldo e de um
evento de exclusão que ela possa recusar (D9).

## Como
**Banco (V10).** `institutions` (`id`, `name`, `ispb char(8)` nulo, `logo_url`, colunas «aud»), com as oito da D11 e sem
`ispb`. `accounts` (`id`, `user_id`, `institution_id`, `type`, `name`, `number_masked`, `opening_balance`, `balance`,
`balance_currency`, `balance_updated_at`, `credit_limit`, `closing_day`, `due_day`, «aud» e «sd»). `CHECK` de tipo, moeda,
4 dígitos, limite > 0, dias de 1 a 31 e «campo de cartão só em `CREDIT_CARD`». FKs `RESTRICT`. O índice
`(user_id) WHERE deleted_at IS NULL` do ADR-0001 **não** serve ao expurgo, que apaga também as excluídas: cada FK precisa
de um índice que a conferência dela use. Sem `GRANT`.

**Rotas (`USER`).** Listas em `Pagina`. Instituições: `{id, name}`, só ordem `name`. Contas: filtro `type` (vazio não
filtra), ordem `name` (padrão, `asc`) ou `createdAt`, desempate por `id` crescente nas duas direções. Resposta: `id`, `type`, `name`, `openingBalance`,
`balance`, `version`, `createdAt` sempre; `institutionId`, `numberLast4`, `creditLimit`, `closingDay`, `dueDay` omitidos sem
valor. `POST` é 201; `GET` e `PATCH` de uma conta mandam a `ETag`; `DELETE` é 204, lógico, e a segunda vez é 404.

**Entrada.** `type` e `name` estritos (texto, nome de exibição com `strip`), `openingBalance` `Money`, `numberLast4`
`^[0-9]{4}$`, dias inteiros JSON de 1 a 31 (sem coerção: `1.5` e `"10"` são 400). `creditLimit`, `closingDay` e `dueDay` só
em `CREDIT_CARD`, inclusive como `null` no `PATCH`; limite positivo, na moeda da conta. Instituição inexistente é 400 em
`institutionId`. `PATCH` exige `If-Match` e um campo ao menos; `null` limpa só opcional; `type` e moeda não mudam.

**Saldo.** A edição da abertura é um `UPDATE` só, `balance = balance + (nova - opening_balance)`, com `version = ?`,
`user_id = ?` e `deleted_at IS NULL` no `WHERE`. Zero linhas: conta ainda visível é 409, senão 404.

**Trilha:** `ACCOUNT_CREATED`, `ACCOUNT_UPDATED` (`fields`: nomes, inclusive os limpos) e `ACCOUNT_DELETED`, entidade
`account`, sem valor nenhum. **Evento:** `accounts.domain.event.AccountDeleted(userId, accountId)`, síncrono, na transação
da exclusão: ouvinte que lança a desfaz. O módulo ouve `AccountPurging` e apaga as contas.

**Assinaturas que os testes usam** (o resto é do implementador):

- `accounts.domain.AccountType`: `CHECKING`, `SAVINGS`, `CREDIT_CARD`, `INVESTMENT`, `CASH`, `OTHER`.
- `application.port.in`, com um método cada: `CreateAccount.create(CreateAccountCommand)`,
  `FindAccount.find(userId, id)` (`Optional`), `ListAccounts.list(userId, type, PedidoDePagina)` (`type` nulo não filtra),
  `UpdateAccount.update(UpdateAccountCommand)`, `DeleteAccount.delete(userId, id, ip)`,
  `ListInstitutions.list(PedidoDePagina)`.
- `AccountView(id, type, name, institutionId, numberLast4, openingBalance, balance, creditLimit, closingDay, dueDay,
  createdAt, long version)`; `Institution(id, name)`;
  `CreateAccountCommand(userId, type, name, openingBalance, institutionId, numberLast4, creditLimit, closingDay, dueDay, ip)`;
  `UpdateAccountCommand(userId, id, long expectedVersion, name, openingBalance, institutionId, numberLast4, creditLimit,
  closingDay, dueDay, Set<String> cleared, ip)` (nulo é ausente; o `null` explícito vai em `cleared`).
- `application.port.out`: `AccountStore` com `insert(userId, AccountView)`, `find(userId, id)`,
  `list(userId, type, pagina)`, `update(command, Instant)` (`Optional`), `softDelete(userId, id, Instant)` (`boolean`) e
  `purge(userId)`; `InstitutionStore` com `exists(id)` e `list(pagina)`.
- `application.AccountService(AccountStore, InstitutionStore, TrilhaDeAuditoria, Clock, TransactionOperations,
  ApplicationEventPublisher)`, implementando os casos de uso de conta.
- `api.AccountController` e `api.InstitutionController`, públicos; respostas `AccountResponse` e `InstitutionResponse`.

**Armadilhas:** o `PATCH` lê a conta (`find`) antes de gravar e passa o comando recebido ao `update`; o `ContaServiceTest`
conta com as duas coisas. O validador do `E2E` confere também o pedido: o esquema de `UpdateAccountRequest` no `api.yml`
(3.1) precisa admitir `null` nos cinco campos opcionais. O perfil `openapi` precisa de beans sem banco (o `SemBanco` do `UsersConfig`); Jackson converte `1.5` em
inteiro, número em texto e ordinal em enum; o exemplo de criação do `api.yml` é enviado à rota pelo `ContasE2E`, então não
leva `institutionId` inventado; ver `docs/references/armadilhas-de-rota-e-contrato.md`.

**Tamanho:** estimativa de 28 a 30 arquivos em `backend/src/main`, no limite da fase. Sem corte proposto.

**Referência de implementação:** não houve. A parte arriscada (saldo sob corrida e índices das FKs) é conferida pelos
próprios testes, por trava no banco e por plano.

## Varredura (3a)
| Comando | Achado |
|---|---|
| `git grep -nwE "AccountType\|AccountView\|AccountStore\|AccountService\|AccountDeleted\|institutions?" -- backend/src/main frontend README.md Taskfile.yml .github tests` | nada: módulo novo |
| `git grep -lE "NAO_NASCIDOS\|MatrizDeAutorizacao\b\|PreparosDaMatriz\|OMITIVEIS" -- backend/src tests` | os de `testes:`; `OpenApiCompletudeIT`, `ExemplosDeErroReaisE2E` e `MatrizDeAutorizacaoE2E` pegam a rota nova sem mudar; `tests/docs/security-secoes.sh` cobra as linhas no `docs/security.md` |
| `git grep -n AccountPurging -- backend/src/main` fora de `users` | só o `ExpurgoDaAutenticacao`: é o modelo do ouvinte |
| `git grep -nE "até a V9\|Estado: V9\|versao_do_esquema" -- docs README.md backend/src/test tests` | `schema.yml` e `docs/artifacts/README.md`; o `EsquemaDocumentadoTest` cobra a versão |
| `git grep -nE "admin/users\|data-exports" -- README.md Taskfile.yml .github docs/artifacts/README.md tests` | a lista de rotas do `docs/artifacts/README.md`; `smoke.sh` não muda (o fluxo novo é da M-0058) |

Comportamento antigo que muda: só `"accounts"` sai de `NAO_NASCIDOS`. A M-0048 mexe na mesma linha: no merge, ficam os dois
fora.

## Testes
Cada caso tem a linha `prova: … · mata: …`.

**Medido em 2026-12-30**, sobre o código da M-0046 (`b126180`).

**Vermelho de compilação**, no `task test` da árvore: os erros saem só de `ContaServiceTest`, `ContasWebTest`,
`ContaNaPortaIT` e `AcceptNaoAtendidoWebTest`.

```
[ERROR] .../accounts/api/ContasWebTest.java:[17,49] package com.fintrack.accounts.application.port.in does not exist
[ERROR] .../accounts/api/ContasWebTest.java:[79,18] cannot find symbol
  symbol:   class CreateAccount
[INFO] BUILD FAILURE
```

**O resto, em execução** (cópia da árvore sem os três primeiros e com o `AcceptNaoAtendidoWebTest` de antes). `task test`:
1687 casos, 7 falhas. Cinco são da ficha; as duas do `PortasDoComposeTest` são da cópia, que não tem `.git`.

```
ArchitectureRulesTest.deve_isentar_do_vazio_exatamente_os_modulos_sem_nenhuma_classe
ArchitectureRulesTest.deve_limitar_o_acesso_entre_modulos...r4   Rule 'R4: accounts ...' failed to check any classes
EsquemaDocumentadoTest.deve_documentar_institutions_e_accounts_quando_a_v10_existe
ScriptsDeInfraTest...   FALHA: docs/security.md: a matriz não tem a linha: GET /api/v1/accounts USER   (seis linhas)
ContratoPublicadoTest.deve_marcar_como_required...   entrada de OMITIVEIS que não existe mais no contrato
[ERROR] Tests run: 1687, Failures: 7, Errors: 0, Skipped: 0
```

`task test:filtro` dos `*E2E` e `*IT`: 75 casos, 24 vermelhos (os 8 do `ContasE2E`, o `InstituicoesE2E`, os 3 do
`ContaConcorrenteIT`, 4 da matriz, 4 do `IndicesERestricoesIT`, 3 do `LgpdColetaIT` e o do `LgpdExpurgoIT`), por rota 404,
rota fora do contrato e `relation "accounts" does not exist`.

**Os quatro que não compilam** foram conferidos numa cópia descartada, com esqueletos vazios de `accounts`: compilam, e os
casos de `accounts` falham (`ContaServiceTest`, `ContasWebTest` e as linhas novas do `AcceptNaoAtendidoWebTest`). O
`ContaNaPortaIT` só foi compilado.

**Emendas depois da expectativa (2026-12-30):**

- `EsquemaDocumentadoTest`, causa proposta `E`: ordenava as migrations como texto, e `V10__` vinha antes de `V1__`; ordena
  pela versão, com o mesmo texto da M-0048.
- `ExemplosDeErroReaisE2E` (entrou em `testes:`), causa proposta `E`: o 409 de versão era pedido sem recurso, e id que não
  existe é 404; rota com `If-Match` e exemplo no id genérico agora é pedida sobre o recurso da matriz, com versão velha.

**Mutantes do confronto além dos dos casos:** os itens (d) e (e) da matriz (leitura, edição, exclusão e listagem sem
`user_id`); o ouvinte de `AccountPurging` removido (`LgpdExpurgoIT`); rota de gravação fora da recusa de `Accept`.

**Sem cobertura:** 20 threads × 5 repetições (B9): as corridas são de dois pedidos, com a ordem forçada; `openingBalance`
que estoure o `NUMERIC(19,4)` não é alcançável com 12 dígitos; o texto das mensagens de 400 não é fixado, só o campo; a
atomicidade entre a conta e a trilha só é provada na exclusão.

## Gate (recomendada → alternativa)
- **G1. `GET /institutions`:** em `Pagina`, como as outras listas → lista simples.
- **G2. Sem coerção de tipo nos dias** (`1.5` e `"10"` são 400) → aceitar a coerção do Jackson.
- **G3. `null` em campo de cartão numa conta que não é cartão:** 400 → ignorar.
- **G4. Não expor `balanceUpdatedAt` nem `updatedAt`** → publicar `balanceUpdatedAt` na resposta.
- **G5. Corte:** nenhum → `GET /institutions` em ficha própria, se passar de 30 arquivos.

Nenhuma muda ADR.

**Gate de 2026-12-30:** seguiram as recomendadas, sob a autorização geral do Arthur.

## Pronto quando
- [x] `task test:filtro -- 'ContaServiceTest,ContasWebTest,AcceptNaoAtendidoWebTest,ContratoPublicadoTest,EsquemaDocumentadoTest'` passa
- [x] `task test:filtro -- 'ContasE2E,InstituicoesE2E,ContaNaPortaIT,ContaConcorrenteIT,LgpdColetaIT,LgpdExpurgoIT,IndicesERestricoesIT,MatrizDeAutorizacaoE2E,ExemplosDeErroReaisE2E'` passa
- [x] `POST /accounts` seguido de `GET /accounts/{id}` devolve o saldo informado, e B recebe 404 no id de A
- [x] `task test`, `task cover`, `task lint`, `task api:check` e `task mutation:diff` verdes
- [x] `api.yml`, `schema.yml`, `docs/artifacts/README.md` e a matriz do `docs/security.md` no mesmo commit

## Confronto
_Preenchido pelo `qa-tester` depois do diff. Nunca por quem implementou._

**Veredito: CONFORME**, sobre `d108610` com as emendas de teste abaixo, e condicionado aos gates do loop principal
(`task cover`, `mutation:diff`, `lint` e `api:check`, rodados por ele; este confronto não os repetiu).

**Mecânico** (`task confrontar -- M-0047 --ate 2a9c290`): 33 arquivos, todos no escopo. Depois veio `d108610`, que só toca
`AccountController` e `api.yml`. **Suíte:** `task test`, `task lint`, `task api:check` e os `*IT` e `*E2E` da ficha foram
dados como verdes pelo loop principal antes destas emendas; aqui rodaram só os testes da ficha e os investigados.
**Artefatos:** `api.yml`, `schema.yml`, `README.md` e as seis linhas da matriz conferem com o código.

**Achado do loop principal, corrigido em `d108610`:** excluir conta saía no `api.yml` como `excluirConta_1`, porque o
`operationId` repetia o de excluir o usuário. Agora é `excluirContaFinanceira`, e o `ContratoPublicadoTest` reprova nome
repetido ou com sufixo `_N` (visto vermelho antes da correção). Causa proposta: `I` (a anotação da rota nova repetiu um
nome existente), com lacuna de regra: nada conferia os nomes.

**Mutantes** (num clone; independentes juntados por rodada; hashes dos arquivos de volta aos de antes):

| Mutante | Antes das emendas | Quem mata |
|---|---|---|
| `PATCH`: fechamento e vencimento trocados; instituição, 4 dígitos e limite novos perdem para o gravado | **sobreviveu** | `ContaNaPortaIT`, caso novo |
| `PATCH`: `null` de limite e de vencimento ignorado | **sobreviveu** | `ContaNaPortaIT`, caso novo |
| `sort=createdAt,asc` devolve decrescente | **sobreviveu** | `ContasE2E`, linha nova |
| Instituições: `desc` ignorado; `offset` fixo em 0 | **sobreviveu** | `InstituicoesE2E`, pedido novo |
| `lower(name)` retirado da ordem das contas | **sobreviveu** | nada: a colação do banco dá a mesma ordem |
| Leitura sem `user_id` | | `MatrizDeAutorizacaoE2E`, item (d) |
| Listagem e `count` sem `user_id` | | `MatrizDeAutorizacaoE2E`, item (e) |
| Exclusão sem `user_id`; edição sem `user_id` | | `ContaNaPortaIT` (dois casos) |
| Versão conferida em Java, sem `version = ?` | | `ContaConcorrenteIT`, duas edições (`ContaNaPortaIT` passa) |
| Saldo somado em Java e gravado | | `ContaConcorrenteIT`, movimento em curso (`ContaNaPortaIT` passa) |
| Edição sem `deleted_at is null` | | `ContaNaPortaIT`; **não** o `ContaConcorrenteIT` |
| `AccountDeleted` publicado fora da transação | | `ContaNaPortaIT` |
| Ouvinte de `AccountPurging` removido | | `LgpdExpurgoIT` |
| `POST /accounts` com `produces = */*` (escapa da recusa de `Accept`) | | `AcceptNaoAtendidoWebTest` |
| Exemplo do 409 do `PATCH` com o tipo `not-found` | | `ExemplosDeErroReaisE2E` |
| `versao_do_esquema: 9` no `schema.yml` | | `EsquemaDocumentadoTest` |

**Emendas deste confronto** (lacuna de teste, causa proposta `E`; o código estava certo): os três casos novos ou ampliados da
tabela; a conta semeada no `LgpdColetaIT` passou a ser excluída, para provar que a exportação a leva; e o comentário do
`ContaConcorrenteIT` deixou de prometer o mutante de `deleted_at`, que ali sobrevive porque a exclusão sobe a versão.

**As duas emendas de `2a9c290` não enfraqueceram:** ordenar as migrations pela versão só corrige a comparação; o 409 sobre
recurso real continua reprovando exemplo que mente o tipo (mutante acima). Nessa rota o `instance` passa a ser o do pedido,
mas só se entra nesse ramo quando o exemplo tem a forma do caminho com o id genérico.

**Sondas sem defeito:** editar conta excluída é 404; iene com casas é 400 e sem casas é aceito; cartão negativo e limpo;
U+0000, nome em branco, corpo `null` ou lista e dia enorme são 400; 13 dígitos inteiros são 400; página 2147483647 é vazia;
o `creditLimit` anulável saiu igual em quatro pedidos seguidos a `/v3/api-docs`, em três línguas.

**Escolhas que a ficha não fixava,** sem objeção: o `OpenApiCustomizer`; o exemplo de 400 do `PATCH` em `id`; `unique` no
nome da instituição; os índices da V10 (o plano é cobrado pelo `IndicesERestricoesIT`); os textos de `page` e `size`, que não
falam em usuários.

**Sem cobertura:** os `mata:` dos testes de unidade e de fatia não foram aplicados um a um (ficam para o PIT, que não vê o
SQL); o estouro do `NUMERIC(19,4)` não é alcançável sem movimentos, e passa a ser assunto da M-0049; além do que «Testes»
já declara.

**Rodados pelo loop principal em 2026-12-30:** `task cover` (1817 e 670 testes, cobertura atendida), `task mutation:diff` (112 de 132, 85%),
`task lint` e `task api:check` verdes.
