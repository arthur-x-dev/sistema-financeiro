---
id: M-0051
titulo: Deixar a pessoa criar regras de categoria e oferecer o motor que diz a categoria de um texto
origem: docs/fases/fase-2.md, seção «M-0051», com as decisões D1, D9 e D10 (aprovadas pelo Arthur em 2026-12-29)
status: fechada
# expectativa_commit: o hash do commit `test(...)`, preenchido ao commitar a expectativa.
expectativa_commit: c484de3
ultimo_commit: 17f1253
arquivos:
  - backend/src/main/java/com/fintrack/categories/**
  - backend/src/main/resources/db/migration/V13__*.sql
  - backend/src/main/resources/messages*.properties
  - docs/artifacts/api.yml
  - docs/artifacts/schema.yml
  - docs/artifacts/README.md
  - docs/security.md   # só as quatro linhas da matriz
fora_do_escopo:
  - "Quem chama o `Categorizer`, o `PUT /transactions/{id}/category` e o aprendizado: M-0052"
  - "`transactions` e `accounts`: M-0049 (V12) e M-0050, em paralelo"
  - "Regra do sistema (`source = SYSTEM`): não há nesta fase (`fase-2.md`, seção 5.2)"
  - "`backend/src/main/java/com/fintrack/security/**`: `anyRequest().authenticated()` já cobre as rotas"
  - "`backend/src/main/java/com/fintrack/shared/**` e `users/**`: erro, página, texto, `Accept`, export e expurgo servem como estão"
  - "`backend/pom.xml` e `Taskfile.yml`: `categories` já está no alcance da mutação"
  - "Texto corrido de `docs/security.md` e `README.md`: M-0058"
testes:
  - backend/src/test/java/com/fintrack/categories/CategorizadorNaPortaIT.java
  - backend/src/test/java/com/fintrack/categories/RegraConcorrenteIT.java
  - backend/src/test/java/com/fintrack/categories/RegrasE2E.java
  - backend/src/test/java/com/fintrack/categories/api/RegrasWebTest.java
  - backend/src/test/java/com/fintrack/categories/application/CategorizadorTest.java
  - backend/src/test/java/com/fintrack/categories/application/RegraDeCategoriaServiceTest.java
  - backend/src/test/java/com/fintrack/categories/domain/NormalizacaoPropriedadeTest.java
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
`GET` e `POST /api/v1/category-rules`, `PATCH` e `DELETE /api/v1/category-rules/{id}`, todas `USER`, e a porta
`Categorizer`, que dá a categoria de um estabelecimento e uma descrição. Ainda ninguém a chama.

## Por quê
A M-0052 categoriza o lançamento e aprende com a correção (`fase-2.md`, seção 4).

## Como
- **Regra:** `matchField` (`MERCHANT`, `DESCRIPTION`), `matchType` (`EQUALS`, `CONTAINS`, `STARTS_WITH`), `pattern`,
  `categoryId`, `priority` (0 a 1000, padrão 100), `source` (só leitura: `USER` ou `LEARNED`) e `version`. Nada é omitido.
  `POST` responde 201; `PATCH` é parcial, exige `If-Match`, não aceita `null` nem corpo vazio e responde 200 com `ETag`;
  `DELETE` é lógico, 204. Lista em `Pagina`, ordem por `priority` (padrão) ou `pattern`, desempate por `id`.
- **Padrão:** até 100, com a regra do `@NomeDeExibicao`; gravado e devolvido **normalizado** (minúsculas com `Locale.ROOT`,
  sem acento, qualquer espaço vira um só, aparado), com 3 caracteres ou mais depois disso, senão 400 em `pattern`. `%`, `_`,
  `\` e sinais de regex são texto.
- **Categoria:** a do sistema ou a da pessoa, de qualquer `kind`; senão 400 em `categoryId`, a mesma mensagem para alheia,
  excluída e inexistente. Lida com trava (`CategoryStore.lock`) na transação da escrita.
- **Ordem das recusas em `{id}`:** `If-Match` 400; regra alheia, excluída ou inexistente 404; categoria 400; versão velha 409.
- **Unicidade:** uma regra viva por pessoa, campo, tipo e padrão normalizado; repetir é 409.
- **Vitória:** `USER` sobre `LEARNED`; menor `priority`; padrão normalizado mais longo; menor `id`. Sem regra que case, vazio.
- **Exclusão da categoria:** leva junto, por exclusão lógica, as regras dela, na mesma transação.
- **V13:** colunas do DER (inclusive `hit_count`, que nasce 0 e ninguém incrementa aqui) com «aud» e «sd»; `check` dos três
  enums; FKs `restrict`; índice único parcial `(user_id, match_field, match_type, pattern) where deleted_at is null`;
  `(user_id, priority)` e `category_id` **não parciais**. No expurgo, as regras saem **antes** das categorias.
- **Nomes que os testes fixam:** `categories.domain.TextNormalizer.normalize(String)`; em `port.in`, o record
  `CategoryRule(id, matchField, matchType, pattern, categoryId, priority, source, version)` com os três enums, e
  `ListCategoryRules.Query`, `CreateCategoryRule.Command`, `UpdateCategoryRule.Command`, `DeleteCategoryRule.Command`,
  `Categorizer.categorize(Text) -> Optional<Match>`; `port.out.CategoryRuleStore` (`find`, `all`, `insert`, `update`,
  `delete`, `page`, `count`); `application.CategoryRuleService(regras, categorias, trilha, clock, transacao)` e
  `CategorizationService(regras)`; `api.CategoryRuleController`; no contrato, `CategoryRuleResponse` e
  `CreateCategoryRuleRequest`. As assinaturas estão nos `*ServiceTest` e `CategorizadorTest`.
- **Trilha:** `CATEGORY_RULE_CREATED`, `CATEGORY_RULE_UPDATED` (`fields`, na ordem `matchField`, `matchType`, `pattern`,
  `categoryId`, `priority`) e `CATEGORY_RULE_DELETED`; entidade `category_rule`, sem o padrão. O `toString()` de
  `CategoryRule`, dos comandos com padrão e de `Categorizer.Text` não leva texto.

**Armadilhas** (medidas na referência, ou herdadas da M-0048):
- `PATCH` precisa de `@ExemploDeCampo(campo = "id", chave = "validation.tipo")`.
- Toda resposta de sucesso com corpo leva exemplo, inclusive a lista (`OpenApiCompletudeIT`).
- O exemplo do `POST` usa o id fixo de uma categoria do sistema e um padrão de 3 caracteres ou mais.
- O perfil `openapi` precisa dos quatro casos de uso sem banco.
- `operationId`: `listarRegrasDeCategoria`, `criarRegraDeCategoria`, `editarRegraDeCategoria`, `excluirRegraDeCategoria`.

**Referência de implementação:** houve, num clone fora da árvore, pelas corridas, pela migration nova e pela
normalização. Não entra no commit. Com ela, `task test` passa (2037 casos) e o filtro dos `*IT` e `*E2E` acima, mais
`CategorizadorNaPortaIT`, `CategoriasE2E`, `CategoriaConcorrenteIT`, `ExemplosDeErroReaisE2E` e `OpenApiCompletudeIT`,
só reprova o exemplo da lista, que a referência não escreveu. Sem a trava da categoria, os casos «está sendo excluída»
do `POST` e do `PATCH` reprovam.

## Varredura (3a)
| Comando | Achado |
|---|---|
| `grep -rniE "category.?rule\|categori[sz]\|regra de categoria\|Categorizer" backend/src/main frontend/src docs/security.md README.md tests` | nada: não há comportamento antigo nem quem importe |
| `grep -rn "CategoryDeleted\|AccountPurging" backend/src/main/java` | `CategoryService` publica o evento e `ExpurgoDasCategoriasJdbc` apaga as categorias: os dois dentro de `categories/**` |
| `git grep -lE "RequestMappingHandlerMapping\|docs/artifacts/api.yml" -- backend/src/test tests Taskfile.yml` | varrem toda rota: matriz e preparos, `AcceptNaoAtendidoWebTest`, `ContratoPublicadoTest` (mudados); `ExemplosDeErroReaisE2E`, `OpenApiSnapshotIT`, `OpenApiCompletudeIT` e `security-secoes.sh` (sem mudança) |
| `git grep -lE "information_schema\|AccountPurging" -- backend/src/test` | `LgpdColetaIT`, `LgpdExpurgoIT`, `IndicesERestricoesIT`, `DadosForaDoToStringTest` (mudados); os demais sem mudança |
| `git grep -nE "V11__\|versao_do_esquema" -- . ':!docs/mudancas'` | `schema.yml` (`versao_do_esquema` passa a 13) e `EsquemaDocumentadoTest` |

## Testes
Cada caso tem a linha `prova: … · mata: …`. Medido em 2026-12-30, sobre o código da M-0048, sem a V12.

**Vermelho de compilação** (classes que não existem), no `task test`: os erros saem de `CategorizadorTest`,
`RegrasWebTest`, `RegraDeCategoriaServiceTest`, `CategorizadorNaPortaIT`, `AcceptNaoAtendidoWebTest` e, além do corte de
100 erros do `javac`, de `NormalizacaoPropriedadeTest` e `DadosForaDoToStringTest`.

```
[ERROR] COMPILATION ERROR :
[ERROR] .../categories/CategorizadorNaPortaIT.java:[5,51] cannot find symbol
  symbol:   class Categorizer
```

**O resto compila sem eles** (clone só com as outras mudanças de teste). `task test`, 1905 casos, 3 vermelhos:
`EsquemaDocumentadoTest`, `ContratoPublicadoTest` e a matriz de `docs/security.md` (`ScriptsDeInfraTest`).
`task test:filtro` com `RegrasE2E`, `RegraConcorrenteIT`, `MatrizDeAutorizacaoE2E`, `IndicesERestricoesIT`,
`LgpdColetaIT` e `LgpdExpurgoIT`: 73 casos, 27 vermelhos.

```
RegraConcorrenteIT ... "status":404 ... "instance":"/api/v1/category-rules"
IndicesERestricoesIT ... PSQL ERROR: relation "category_rules" does not exist
RegrasE2E ... » OpenApiValidation   (a rota não está no contrato)
LgpdExpurgoIT ... [tabela nova com user_id: semeie-a aqui e apague-a no expurgo]
[ERROR] Tests run: 73, Failures: 13, Errors: 14, Skipped: 0
```

**Sem cobertura:** limite de regras por pessoa (não há); o mínimo de 3 com par substituto (conta em `code points` ou em
UTF-16); a ordem dos ouvintes do expurgo, se não for declarada, pode passar por sorte; excluir e editar a mesma regra
juntos (`DELETE` não pede `If-Match`); o teto de SQL da listagem (B18 é da M-0050). O SQL e os ouvintes só têm IT: o
gate de mutação não os vê.

## Gate (recomendada → alternativa)
- **G1. Condição repetida (campo, tipo, padrão):** 409, sem olhar a origem → a origem entra na chave, e a regra da pessoa
  convive com a aprendida igual. A M-0052 não tem migration: a chave fica decidida aqui.
- **G2. Editar uma regra aprendida:** ela vira `USER` → continua `LEARNED`.
- **G3. Regra contra o `kind`:** a fase não diz nada; vale qualquer categoria visível, inclusive `TRANSFER`, e o motor não
  recebe a direção → o motor recebe a direção e ignora a categoria de tipo contrário.
- **G4. `priority`:** opcional, 0 a 1000, padrão 100 → obrigatória.
- **G5. Ordem da lista:** `priority` e `pattern` → a ordem de vitória.

Nenhuma muda ADR.

**Gate de 2026-12-30:** seguiram as recomendadas, sob a autorização geral do Arthur. Sobre a G3: a M-0049 recusa categoria de gasto
em crédito e de receita em débito, então a M-0052, que liga o motor ao lançamento, precisa ignorar a regra cuja categoria não
serve à direção e passar à seguinte. Ela pode mudar a porta: `categories/application/**` está nos arquivos dela.

## Pronto quando
- [x] os testes declarados passam (vermelhos em `expectativa_commit`)
- [x] `task test`, `task cover`, `task lint` e `task api:check` verdes; `task mutation:diff` com ≥ 70%
- [x] `api.yml`, `schema.yml`, `docs/artifacts/README.md` e a matriz em `docs/security.md` no mesmo commit
- [x] B não lê, não altera nem lista a regra de A, e a categoria excluída leva as regras dela

**Mutantes do confronto além dos declarados nos casos:** a listagem sem filtrar por usuário (item (e) da matriz), e o
`PATCH` e o `DELETE` sem filtrar por usuário (item (d)).

## Confronto
Feito em 2026-12-30 por um `qa-tester` que não escreveu os testes nem o código. Janela `c484de3..2446dda`.

**Mecânico:** `task confrontar` deu CONFORME, 26 arquivos no escopo. Nenhum teste foi alterado entre a expectativa e a
implementação.

**Suíte:** 245 casos verdes (categorias, matriz E2E, LGPD e índices, já com a emenda) e `task lint` verde. `task test`
(2038), `lint` e `api:check` sobre o `2446dda` foram rodados pelo implementador; `cover`, `mutation:diff`, `lint` e
`api:check` são rodados pelo loop principal. O `task test` inteiro não rodou de novo depois da emenda.

**Análise:** o diff faz o que a ficha pede, e só isso. SQL com dono, `deleted_at` e versão onde precisa; a categoria é
travada antes da regra nos dois caminhos; V13, `api.yml`, `schema.yml`, `README.md` e a matriz batem com o pedido. A G2
é provada com uma regra `LEARNED` semeada por SQL.

### Mutantes

Aplicados num clone, em rodadas com o caso que mata cada um distinguível; `sha256sum` de cada arquivo conferido igual
ao de antes depois de cada rodada. A restauração foi por script (cópia do original), não pelo `Edit` inverso; na
primeira rodada o script parou no meio e o arquivo voltou por `git checkout`, com o `sha256` conferido.

| Mutante | Quem matou |
|---|---|
| Listagem sem filtro de dono (item (e)) | matriz E2E, `RegrasE2E`, `CategorizadorNaPortaIT` |
| `find`, `update` e `delete` sem filtro de dono (item (d)) | matriz E2E, `deve_dar_404_na_regra_alheia` |
| `all` com as excluídas | `CategorizadorNaPortaIT` |
| `update` sem versão | `duas_edicoes_chegam_com_a_mesma_etag`, `RegrasE2E` |
| Sem `on conflict` | `vinte_pedidos_criam_a_mesma_regra`, 409 em `RegrasE2E` |
| 409 do `PATCH` virando 500 | `condicao_repetida` |
| Desempate `id desc` na ordem por prioridade | `deve_paginar_por_prioridade` |
| Criar e editar sem travar a categoria | as duas corridas «está sendo excluída» |
| Trava só na criação | `recusar_a_troca_para_a_categoria` |
| Regras apagadas antes da trava da categoria | `levar_a_regra_que_estava_nascendo` |
| Exclusão da categoria levando todas as regras | `levar_so_as_regras_da_categoria_excluida` |
| Aprendida editada continua `LEARNED` | `tornar_a_aprendida_da_pessoa` |
| Origem ignorada; prioridade invertida; padrão curto vence | `CategorizadorTest` |
| `toLowerCase()` sem `Locale.ROOT`; sem `isSpaceChar` | `NormalizacaoPropriedadeTest` |
| Expurgo com a ordem trocada; só as vivas | `LgpdExpurgoIT` |
| `toLowerCase` antes do NFD | sobreviveu: equivalente (as marcas continuam saindo depois) |
| **`count` com as excluídas** | sobreviveu à expectativa; emenda: `contar_so_as_regras_vivas` |
| **`pattern,desc` crescente; empate por padrão com `id desc`** | idem; `ordenar_por_padrao_ao_contrario` |
| **`delete` sem `deleted_at is null`** (dois `DELETE`, duas trilhas) | idem; `auditar_uma_exclusao_so` |
| **Exclusão da categoria sem `deleted_at is null`** | idem; `deixar_como_esta_a_regra_ja_excluida` |
| **Regras apagadas depois do commit** (`@TransactionalEventListener`) | idem; `manter_a_categoria_quando...falha` |
| **Desempate por `compareTo` do `UUID`** | idem; `desempatar_o_id_como_o_banco_ordena` |
| **Sem `ς` para `σ`; sem U+0085; sem o NFC final** | idem; três casos em `NormalizacaoPropriedadeTest` |
| **Mínimo de 3 em UTF-16** | idem; `contar_o_par_substituto` |

O caso `recusar_a_edicao_da_regra_que_a_exclusao_da_categoria_esta_levando` cobre o `PATCH` sem trocar de categoria
(204 e 409); ele só cai se o `update` perder a versão **e** o `deleted_at`.

### Lacunas que ficam

- Não apliquei todos os «mata:» declarados: os da borda (`RegrasWebTest`), os de restrição e índice da V13, os do
  contrato e parte dos do serviço ficaram para o gate de mutação, onde ele alcança; a V13 e o contrato ele não vê.
- `update` e `delete` sem filtro de dono **sozinhos**, com o `find` intacto, não têm como ser vistos por rota: é defesa
  em camada.
- O export de regra **excluída** não tem caso próprio: o `LgpdColetaIT` semeia uma regra viva. O coletor é genérico,
  fora dos `arquivos:`, e não filtra `deleted_at`.
- Observação, sem contrariar a ficha: o máximo de 100 vale sobre a entrada, e alguns símbolos (musicais, por exemplo)
  crescem ao normalizar; o padrão gravado passa de 100 e não volta a ser aceito num `PATCH` que o reenvie.
- Observação, idem: «sem acento» tira toda marca `Mn`, o que em escritas índicas e no tailandês inclui vogais.
- Sonda: a normalização é idempotente para os caracteres que decompõem, mudam de caixa, são marca ou espaço, combinados
  com 15 vizinhos.

**Veredito: CONFORME** (com a emenda de testes acima, a commitar; nada a mudar no código de produção).

**Rodados pelo loop principal em 2026-12-30, antes das emendas de teste:** `task cover` (2038 e 729 testes, cobertura atendida),
`task mutation:diff` (236 de 262, 90%), `task lint` e `task api:check` verdes.
