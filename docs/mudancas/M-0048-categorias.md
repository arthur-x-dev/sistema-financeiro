---
id: M-0048
titulo: Oferecer as categorias do sistema e deixar a pessoa criar, renomear e excluir as dela
origem: docs/fases/fase-2.md, seção «M-0048», com as decisões D1, D9 e D11 (aprovadas pelo Arthur em 2026-12-29)
status: fechada
# expectativa_commit: o hash do commit `test(...)`, preenchido ao commitar a expectativa.
expectativa_commit: 5a40a01
ultimo_commit: b0dd861
arquivos:
  - backend/src/main/java/com/fintrack/categories/**
  - backend/src/main/resources/db/migration/V11__*.sql
  - backend/src/main/resources/messages*.properties
  - docs/artifacts/api.yml
  - docs/artifacts/schema.yml
  - docs/artifacts/README.md
  - docs/security.md   # só as quatro linhas da matriz
fora_do_escopo:
  - "Regras de categoria, `Categorizer` e aprendizado: M-0051 e M-0052"
  - "Ouvinte de `CategoryDeleted` em transações: M-0049"
  - "`backend/src/main/java/com/fintrack/security/**`: `anyRequest().authenticated()` já cobre as rotas"
  - "`backend/src/main/java/com/fintrack/shared/**` e `users/**`: erro, página, texto, `Accept`, export e expurgo servem como estão"
  - "`backend/pom.xml` e `Taskfile.yml`: a M-0046 já pôs `categories` no alcance da mutação"
  - "Texto corrido de `docs/security.md` e `README.md`: M-0058"
testes:
  - backend/src/test/java/com/fintrack/categories/CategoriasE2E.java
  - backend/src/test/java/com/fintrack/categories/CategoriaConcorrenteIT.java
  - backend/src/test/java/com/fintrack/categories/CategoriaNaPortaIT.java
  - backend/src/test/java/com/fintrack/categories/api/CategoriasWebTest.java
  - backend/src/test/java/com/fintrack/categories/application/CategoriaServiceTest.java
  - backend/src/test/java/com/fintrack/architecture/FintrackArchRules.java
  - backend/src/test/java/com/fintrack/build/EsquemaDocumentadoTest.java
  - backend/src/test/java/com/fintrack/contract/ContratoPublicadoTest.java
  - backend/src/test/java/com/fintrack/migration/IndicesERestricoesIT.java
  - backend/src/test/java/com/fintrack/security/MatrizDeAutorizacao.java
  - backend/src/test/java/com/fintrack/security/MatrizDeAutorizacaoTest.java
  - backend/src/test/java/com/fintrack/security/PreparosDaMatriz.java
  - backend/src/test/java/com/fintrack/shared/web/AcceptNaoAtendidoWebTest.java
  - backend/src/test/java/com/fintrack/users/LgpdColetaIT.java
  - backend/src/test/java/com/fintrack/users/LgpdExpurgoIT.java
  - backend/src/test/java/com/fintrack/users/application/port/in/DadosForaDoToStringTest.java
artefatos:
  - docs/artifacts/api.yml
  - docs/artifacts/schema.yml
regras: []
---

## O quê
`GET` e `POST /api/v1/categories`, `PATCH` e `DELETE /api/v1/categories/{id}`, todas `USER`: a pessoa vê as 17 categorias
do sistema (D11) e as dela, e só cria, renomeia e exclui as dela.

## Por quê
Lançamento (M-0049) e regras (M-0051) precisam de categoria (`fase-2.md`, seção 4).

## Como
- **Comportamento:** o da `fase-2.md`. Resposta: `id`, `name`, `kind`, `parentId` (omitido na raiz), `system`, `version`.
  `POST` responde 201; `PATCH` responde 200 com `ETag`; `DELETE`, 204. Lista em `Pagina`, filtro `kind`, ordem só por `name`
  (sem olhar a caixa), desempate por `id`. Nome aparado, 1 a 60, com a regra do `@NomeDeExibicao`.
- **Ordem das recusas em `{id}`:** `If-Match` ausente ou malformado 400; alheia, excluída ou inexistente 404; do sistema 409;
  versão velha 409.
- **V11:** colunas do DER com «aud» e «sd»; `check` do `kind`; FKs `restrict`; índice único em
  `(user_id, parent_id, lower(name))` com `nulls not distinct where deleted_at is null`; índices **não parciais** em
  `user_id` e em `parent_id` (o parcial não serve ao expurgo); as 17 do sistema com **id fixo**.
- **Corrida:** criar filha lê o pai com trava de linha (`for share`) na transação do insert; excluir trava a própria linha
  **antes**, num comando à parte, de procurar filhas. O índice não vê o nome do sistema contra o da pessoa (G2): confere no
  SQL, sem corrida, porque as do sistema só mudam por migration.
- **Nomes que os testes fixam:** em `categories.application.port.in`, o record `Category(id, name, kind, parentId, system,
  version)` com o enum `Category.Kind`, e `ListCategories.Query`, `CreateCategory.Command`, `RenameCategory.Command`,
  `DeleteCategory.Command` e `FindCategory.find(user, id)`; `port.out.CategoryStore`; `application.CategoryService(store,
  trilha, clock, transacao, eventos)`; `domain.event.CategoryDeleted(userId, categoryId)`; `api.CategoryController`; no
  contrato, `CategoryResponse` e `CreateCategoryRequest`. As assinaturas estão no `CategoriaServiceTest`.
- **Trilha:** `CATEGORY_CREATED`, `CATEGORY_UPDATED` (`fields: [name]`), `CATEGORY_DELETED`; entidade `category`, sem nome.
  O `toString()` de `Category` e dos comandos com nome não o leva.
- **LGPD:** o export já enumera pela coluna `user_id`; o módulo ouve `AccountPurging`. O ouvinte fica numa classe `*Jdbc*`:
  fora disso ele entra no gate de mutação sem teste unitário.

**Armadilhas do contrato** (medidas na referência):
- `PATCH` precisa de `@ExemploDeCampo(campo = "id", chave = "validation.tipo")`: com o `name` do corpo como campo do
  exemplo, o 400 pedido com um id qualquer vira 404 no `ExemplosDeErroReaisE2E`.
- O 409 de `PATCH` e `DELETE` precisa de `@ExemploDeCaminho(status = "409", parametro = "id", valor = <id do sistema>)`.
- Só `@Size(max = 60)` publica `minLength: 0`: é `@Size(min = 1, max = 60)`.
- O exemplo do `POST` não usa nome do sistema; o perfil `openapi` precisa dos quatro casos de uso sem banco.

**Referência de implementação:** houve, num clone fora da árvore, pelas corridas e pela migration. Não entra no commit.

## Varredura (3a)
| Comando | Achado |
|---|---|
| `grep -rniE "categor" backend/src/main frontend/src docs/security.md README.md tests` | nada: módulo novo, sem comportamento antigo nem quem importe |
| `git grep -n NAO_NASCIDOS -- backend/src/test` | tirado `categories` (a M-0047 tira `accounts` da mesma linha) |
| `git grep -lE "RequestMappingHandlerMapping\|docs/artifacts/api.yml" -- backend/src/test tests Taskfile.yml` | varrem toda rota: matriz e preparos, `AcceptNaoAtendidoWebTest`, `ContratoPublicadoTest` (mudados); `ExemplosDeErroReaisE2E`, `OpenApiSnapshotIT`, `OpenApiCompletudeIT` e `security-secoes.sh` (sem mudança) |
| `git grep -lE "information_schema\|AccountPurging" -- backend/src` | `ColetorDeDadosJdbc` (automático), `LgpdColetaIT`, `LgpdExpurgoIT`, `DadosForaDoToStringTest` (mudados); `MigrationsDoZeroIT` conta arquivos, sem número fixo |
| `git grep -nE "V9__\|versao_do_esquema" -- . ':!docs/mudancas'` | `schema.yml`, `docs/artifacts/README.md` e `EsquemaDocumentadoTest` |

## Testes
Cada caso tem a linha `prova: … · mata: …`. Medido em 2026-12-30, sobre o código da M-0046.

**Vermelho de compilação** (classes que não existem), no `task test`: os erros saem de `CategoriaServiceTest`,
`CategoriasWebTest`, `CategoriaNaPortaIT`, `AcceptNaoAtendidoWebTest` e, além do corte de 100 erros do `javac`,
`DadosForaDoToStringTest`.

```
[ERROR] COMPILATION ERROR :
[ERROR] .../categories/CategoriaNaPortaIT.java:[5,51] package com.fintrack.categories.application.port.in does not exist
[ERROR] .../categories/application/CategoriaServiceTest.java:[17,52] package com.fintrack.categories.application.port.out does not exist
[ERROR] .../shared/web/AcceptNaoAtendidoWebTest.java:[188,61] package com.fintrack.categories.application.port.in does not exist
```

**O resto compila sem eles** (clone só com as outras mudanças de teste). `task test`, 1688 casos, 6 vermelhos: os dois do
`ArchitectureRulesTest` (módulo sem classe), `EsquemaDocumentadoTest`, os dois do `ContratoPublicadoTest` e a matriz de
`docs/security.md` (`ScriptsDeInfraTest`). `task test:filtro` com `CategoriasE2E`, `CategoriaConcorrenteIT`,
`MatrizDeAutorizacaoE2E`, `IndicesERestricoesIT`, `LgpdColetaIT` e `LgpdExpurgoIT`: 66 casos, 29 vermelhos.

```
CategoriaConcorrenteIT ... "status":404 ... "instance":"/api/v1/categories"
IndicesERestricoesIT ... PSQL ERROR: relation "categories" does not exist
CategoriasE2E ... » OpenApiValidation   (a rota não está no contrato)
LgpdExpurgoIT ... [tabela nova com user_id: semeie-a aqui e apague-a no expurgo]
[ERROR] Tests run: 66, Failures: 13, Errors: 16, Skipped: 0
```

Com a referência, os casos passam (`task test` e o filtro dos `*E2E` e `*IT` acima, mais `ExemplosDeErroReaisE2E` e
`OpenApiCompletudeIT`). Sem o `for update` nela, os dois casos do pai com a filha reprovam.

**Correção num teste que já existia:** o `EsquemaDocumentadoTest` ordenava as migrations como texto, e `V11` vinha antes de
`V1`. Agora ordena pela versão (a M-0047 esbarra no mesmo com a `V10`).

**Sem cobertura:** o teto de SQL da listagem (B18 é da M-0050); o limite de 60 com par substituto (conta em UTF-16, como o
nome de exibição); `version` velha em `DELETE`, que não pede `If-Match`; excluir e renomear a mesma categoria juntos. O
ouvinte do expurgo e o SQL só têm IT: o gate de mutação não os vê.

## Gate (recomendada → alternativa)
- **G1. Subcategoria sob categoria do sistema:** permitir, do mesmo `kind` → só sob as da pessoa.
- **G2. Nome igual ao de uma irmã do sistema:** 409 → permitir duas «Mercado» na lista.
- **G3. `kind` na unicidade:** não entra, como no DER (raiz «Outros» de gasto e de receita colidem) → entra na chave.
- **G4. Ordem da lista:** só `name` → também `createdAt`, como nas contas.

Nenhuma muda ADR.

**Gate de 2026-12-30:** seguiram as recomendadas, sob a autorização geral do Arthur.

## Pronto quando
- [x] os testes declarados passam (vermelhos em `expectativa_commit`)
- [x] `task test`, `task cover`, `task lint` e `task api:check` verdes; `task mutation:diff` com ≥ 70%
- [x] `api.yml`, `schema.yml`, `docs/artifacts/README.md` e a matriz em `docs/security.md` no mesmo commit
- [x] conta nova lista as categorias da D11, e B não vê as de A

**Mutantes do confronto além dos declarados nos casos:** a listagem sem filtrar por usuário (mata o item (e) da matriz) e o
`PATCH` sem filtrar por usuário (mata o item (d)).

## Confronto
_Preenchido pelo `qa-tester` depois do diff. Nunca por quem implementou._

**CONFORME.** O diff faz o pedido e só o pedido. As lacunas achadas eram de teste, no SQL que o gate de mutação não vê,
e foram fechadas; nenhum código de produção mudou. Falta, para o **Pronto quando**, o resultado de `task cover`,
`mutation:diff`, `lint` e `api:check` depois do merge, **rodados pelo loop principal**.

**Mecânico** (`task confrontar -- M-0048 --ate b0dd861`): 23 arquivos, todos no escopo. O commit do código não toca em
teste. As mudanças em `EsquemaDocumentadoTest` e `ExemplosDeErroReaisE2E` depois da expectativa são emenda da M-0047
(`2a9c290`).

**Merge da M-0047** (`71d7530`): nada se perdeu em matriz, preparos, `OMITIVEIS`, `AcceptNaoAtendidoWebTest`, LGPD,
índices, `EsquemaDocumentadoTest`, `schema.yml` e `docs/artifacts/README.md`. As únicas linhas de um dos pais que não
estão iguais no resultado são as listas unidas à mão, com os itens dos dois lados.

**Trava.** A ficha dizia `for share` no pai; o código usa `for update` na categoria da pessoa (pai ou alvo da exclusão) e
`for share` na do sistema. O comportamento pedido se mantém: a trava da pessoa é mais forte (filhas do mesmo pai entram
em fila), e sem ela, ou com `for share`, a corrida reprova.

**Mutantes**, num clone do commit do merge. `CategoryStoreJdbc`, `ExpurgoDasCategoriasJdbc`, `CategoryService` e `V11`
voltaram ao sha256 de antes (`73848d8d…`, `5d323761…`, `84603475…`, `2e8c0fe8…`).

| Mutante | Quem matou |
|---|---|
| lista sem filtro de dono (item (e) da matriz) | matriz (e), D11, raiz e filha |
| `PATCH` sem dono (na busca e no `update`) | matriz (d), 404 da alheia, `CategoriaNaPortaIT` |
| trava da pessoa sem dono | matriz (d) no `DELETE`, 404 da alheia |
| trava do sistema sem `user_id is null` | matriz (d), 404 da alheia, pai alheio |
| busca sem `deleted_at` | `CategoriaNaPortaIT` |
| trava da pessoa sem `deleted_at` | pai excluído, segundo `DELETE` |
| trava do sistema desligada | filha sob a do sistema, 409 da do sistema |
| `update` sem `version` | versão velha, duas edições juntas |
| lista sem `deleted_at`; sem as do sistema | exclusão lógica; D11 |
| lista sem filtro de `kind` | filtro e paginação |
| criar sem o `not exists`; sem `user_id is null` nele; sem o pai nele | 409 entre irmãos |
| renomear sem o `not exists` | versão certa e velha |
| «tem filha» sem `deleted_at` | exclusão com filha excluída |
| sem trava na da pessoa; `for share` nela | as corridas do pai com a filha (com `for share`, a da filha nascendo) |
| procurar filhas antes da trava | `CategoriaConcorrenteIT`, `CategoriaServiceTest` |
| expurgo só das vivas; também das do sistema | `LgpdExpurgoIT` |
| índice sem `nulls not distinct` | `IndicesERestricoesIT` |
| renomear: `not exists` sem `lower` | **sobrevivia**; só o caso novo |
| renomear: `not exists` sem o pai | **sobrevivia**; só o caso novo |
| `count` sem `deleted_at` | **sobrevivia**; só o caso novo |
| `order by name` sem `lower` | **sobrevivia**; só o caso novo |
| desempate `id desc` na ordem inversa | **sobrevivia**; só o caso novo |
| expurgo sem apagar as filhas primeiro | sobrevive: equivalente, o `restrict` é conferido ao fim do comando |

Não rodados, equivalentes pela leitura: o dono no `update` do renomear sozinho (a busca vem antes), os filtros do
`update` da exclusão e o dono em «tem filha» (a trava já conferiu), e `deleted_at` nas do sistema (só migration as muda).
Também não foram aplicados à mão os mutantes declarados nos casos de `CategoriaServiceTest` e `CategoriasWebTest` (fora a
ordem da trava): são Java, medidos pelo `mutation:diff`.

**Emenda dos testes** (vão sem commit, junto deste texto):
- `CategoriasE2E`: três casos novos (renomear contra o nome do sistema; total só das vivas e de quem pede; ordem sem
  caixa e desempate nas duas direções) e, no caso de G1, o nome repetido entre filhas de uma do sistema, por pessoa.
- `CategoriaConcorrenteIT`: «filha viva de pai excluído» agora conta só o pai do caso; contava o banco da classe, e a
  falha de um caso reprovava o seguinte.
- Verdes sobre o código sem mutante: `CategoriasE2E` e `CategoriaConcorrenteIT`, 19 casos, 0 falhas.

**Sem cobertura,** além do declarado em **Testes:** `for update` no lugar do `for share` nas do sistema (só custo de fila).
Pela leitura, sem execução: o nome é comparado sem normalização Unicode, e `strip()` não tira o espaço inseparável; um nome
igual na tela ao de uma irmã (NFD, U+00A0 ou U+200B na ponta) passa sem 409. É a regra do `@NomeDeExibicao`, a que a ficha
pede; se incomodar, é decisão para todos os nomes, não desta ficha.

**Rodados pelo loop principal em 2026-12-30, já somada à M-0047:** `task cover` (1903 e 698 testes, cobertura atendida), `task mutation:diff`
(159 de 181, 88%), `task lint` e `task api:check` verdes.
