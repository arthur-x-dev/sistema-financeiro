---
id: M-0052
titulo: Categorizar o lançamento criado sem categoria e aprender com a correção da pessoa
origem: docs/fases/fase-2.md, seção «M-0052», com a seção «M-0051», as seções 1, 4.2 e 4.5 e as decisões D9 e D10 (aprovadas pelo Arthur em 2026-12-29)
status: fechada
# expectativa_commit: o hash do commit `test(...)`, preenchido ao commitar a expectativa.
expectativa_commit: 0a89707
ultimo_commit: 9ea2620
arquivos:
  - backend/src/main/java/com/fintrack/transactions/**
  - backend/src/main/java/com/fintrack/categories/application/**      # porta do motor, porta de aprendizado, serviços
  - backend/src/main/java/com/fintrack/categories/infrastructure/**   # o upsert da regra aprendida e a fiação
  - backend/src/main/resources/messages.properties
  - backend/src/main/resources/messages_pt_BR.properties
  - docs/artifacts/api.yml
  - docs/artifacts/README.md
  - docs/security.md   # só a linha da matriz
fora_do_escopo:
  - "Migration: `category_rules` e `transactions` já têm o que se grava (`source`, `category_source`, `hit_count`)"
  - "`ArchUnit`: `transactions` já usa `categories` por `application.port.in`; nenhuma dependência nova nem ciclo"
  - "`accounts/**`: a correção não move saldo"
  - "`security/**`, `shared/**`, `users/**`, `backend/pom.xml` e `Taskfile.yml`: nada muda"
  - "Recategorizar o passado (D10), transferência (M-0054), tags (M-0053)"
  - "`README.md` e o texto corrido do `docs/security.md`: M-0058"
testes:
  # novos
  - backend/src/test/java/com/fintrack/transactions/AprendizadoE2E.java
  - backend/src/test/java/com/fintrack/transactions/AprendizadoConcorrenteIT.java
  - backend/src/test/java/com/fintrack/transactions/application/CategorizacaoServiceTest.java
  - backend/src/test/java/com/fintrack/transactions/api/CategoriaDaTransacaoWebTest.java
  - backend/src/test/java/com/fintrack/categories/application/AprendizadoDeRegraTest.java
  # mudados
  - backend/src/test/java/com/fintrack/categories/application/CategorizadorTest.java
  - backend/src/test/java/com/fintrack/categories/CategorizadorNaPortaIT.java
  - backend/src/test/java/com/fintrack/transactions/application/LivroDeTeste.java
  - backend/src/test/java/com/fintrack/transactions/api/TransacoesWebTest.java          # só o dublê da porta nova
  - backend/src/test/java/com/fintrack/transactions/api/BuscaDeTransacoesWebTest.java   # idem
  - backend/src/test/java/com/fintrack/shared/web/AcceptNaoAtendidoWebTest.java
  - backend/src/test/java/com/fintrack/users/application/port/in/DadosForaDoToStringTest.java
  - backend/src/test/java/com/fintrack/security/MatrizDeAutorizacao.java
  - backend/src/test/java/com/fintrack/security/PreparosDaMatriz.java
  - backend/src/test/java/com/fintrack/contract/ContratoPublicadoTest.java
artefatos:
  - docs/artifacts/api.yml
regras: []
---

## O quê
A transação criada sem categoria recebe a da regra da pessoa (`categorySource` `RULE` ou `LEARNED`), e
`PUT /api/v1/transactions/{id}/category` (`USER`, com `If-Match`) corrige a categoria e ensina: a próxima do mesmo
estabelecimento nasce com ela.

## Por quê
A M-0051 deixou o motor sem quem o chame (`categories.application.port.in.Categorizer`), e
`TransactionService.criar` grava `NONE` sem categoria.

## Como
**Criação.** Com `categoryId`: `USER`, sem consultar regra e sem ensinar. Sem ele, o motor recebe o tipo que a direção
pede (`DEBIT` é `EXPENSE`, `CREDIT` é `INCOME`); regra `USER` dá `RULE`, `LEARNED` dá `LEARNED`, nenhuma dá `NONE`.
`PATCH` não muda: não consulta o motor nem ensina.

**Motor.** `Categorizer.categorize(Text, Category.Kind)`. Percorre as regras que casam na ordem de vitória, segura cada
categoria com a trava compartilhada (`CategoryStore.share`, nunca `lock`) e devolve a primeira viva e do tipo pedido. A
trava vale até o commit de quem chama. `CategorizationService(CategoryRuleStore, CategoryStore)`.

**Correção.** Corpo só com `categoryId`, obrigatório. Ordem das recusas: `If-Match` e corpo 400; transação alheia,
excluída ou inexistente 404; versão velha 409; categoria alheia, excluída, inexistente ou contra a direção 400 em
`categoryId` (mesma mensagem nas três primeiras). 200 com `ETag`, `categorySource` `USER`, versão nova, saldo parado.
Trilha `TRANSACTION_UPDATED` com `fields: ["categoryId"]`.

**Aprendizado.** `LearnCategory.learn(Command(userId, merchant, description, categoryId, ip))`, implementada pelo
`CategoryRuleService`, na transação de quem chama, que já segura a categoria (não chamar `lock` de novo).
- Com estabelecimento, regra `MERCHANT` `EQUALS`; sem ele, `DESCRIPTION` `EQUALS` com a descrição inteira. Padrão
  normalizado, `LEARNED`, prioridade 100. Menos de 3 caracteres (`code points`): não ensina e não falha.
- Um comando só: `CategoryRuleStore.learn(user, rule, when)` (`Optional<CategoryRule>`) faz `insert ... on conflict ...
  where deleted_at is null do update` da categoria e da versão, só em regra `LEARNED` com outra categoria. Vazio se nada
  foi gravado (a regra é `USER` ou já tinha a categoria).
- Trilha `CATEGORY_RULE_CREATED` (versão 0) ou `CATEGORY_RULE_UPDATED` (`fields: ["categoryId"]`), sem o padrão.

**Ordem de trava (única):** categoria (`share`), transação, contas (só no lançamento), regra.
- A exclusão da categoria trava a categoria (`for update`) e depois as linhas. Os ouvintes têm de seguir a mesma ordem:
  `uncategorize` antes das regras, com `@Order(Ordered.HIGHEST_PRECEDENCE)` em `aoExcluirCategoria` de
  `OuvintesDasTransacoesJdbc`. Hoje as regras saem primeiro, e a correção de uma transação da categoria excluída, que
  trava a transação e depois a regra, **entra em deadlock** (medido na referência, sem o `@Order`: 500 na exclusão).
- A correção nunca espera a exclusão segurando linha: se a categoria nova está saindo, espera na primeira trava.

**Assinaturas** (além das acima): `transactions.application.port.in.CategorizeTransaction.categorize(Command(userId, id,
long expectedVersion, categoryId, ip))`, implementada pelo `TransactionService(TransactionStore, FindAccount,
MoveBalance, LockCategory, Categorizer, LearnCategory, FindProfile, TrilhaDeAuditoria, Clock, TransactionOperations)`;
no contrato, `CategorizeTransactionRequest` e o `operationId` `categorizarTransacao`. Os `toString()` de
`LearnCategory.Command` não levam texto.

**Armadilhas:** o controller precisa de `consumes` e `produces`, `@ExemploDeCampo(campo = "id", chave =
"validation.tipo")` e exemplo no pedido e no 200; o perfil `openapi` precisa do caso de uso sem banco.

**Referência de implementação:** houve, num clone fora da árvore, pelas corridas e pela ordem de trava. Não entra no
commit.

## Varredura (3a)
| Comando | Achado |
|---|---|
| `git grep -nE "Categorizer\|categorize\(\|CategorizationService\|CategoryRuleStore\|new TransactionService" -- backend/src/main` | só `categories` e `TransactionsConfig`: dentro de `arquivos:` |
| `git grep -lE "Categorizer\|CategorizationService\|CategoryRuleStore\|TransactionService\|TransactionController" -- backend/src/test` | os de `testes:`; `RegraDeCategoriaServiceTest`, `PitAlcanceTest`, `TransacaoServiceTest` e `SaldoPropriedadeTest` não mudam |
| `git grep -niE "aprendiz\|aprendid\|ninguém (o )?(chama\|incrementa)\|sem categoria\|categorySource" -- backend/src/main/resources docs/artifacts docs/security.md README.md tests` | os textos das duas chaves `openapi.*` e do `api.yml` continuam verdadeiros; «ninguém o incrementa» do `schema.yml` e da V13 depende da G1 |
| `git grep -nE "CategoryDeleted" -- backend/src` | dois ouvintes sem ordem declarada: é o achado da ordem de trava |
| `git grep -nE "CategorySource.NONE\|\"NONE\"" -- backend/src/test` | os casos da M-0049 que esperam `NONE` criam sem regra nenhuma: **continuam valendo** (`TransacoesE2E` 9/9 e `SaldoConcorrenteIT` 42/42 verdes na referência; `TransacaoServiceTest` com o dublê que não acha nada) |
| `git grep -lE "api/v1/transactions" -- tests Taskfile.yml .github docs/artifacts/README.md README.md` | só `docs/artifacts/README.md` |

## Testes
Cada caso tem a linha `prova: … · mata: …`. Medido em 2026-12-30, sobre o código da M-0050.

**Sem a implementação, compilação.** `task test` para no `testCompile`: faltam `LearnCategory` e
`CategorizeTransaction`, e `categorize` e os dois construtores têm outra assinatura.

```
[ERROR] .../categories/CategorizadorNaPortaIT.java:[12,51] cannot find symbol
  symbol:   class LearnCategory
[ERROR] .../categories/application/CategorizadorTest.java:[44,49] constructor CategorizationService in class ... cannot be applied to given types
[ERROR] .../transactions/application/LivroDeTeste.java:[73,16] constructor TransactionService in class ... cannot be applied to given types
```

**Sem a implementação, execução** (sem os arquivos que não compilam), `task test:filtro`:

| Teste | Vermelho | Saída |
|---|---|---|
| `AprendizadoE2E` | 8/8 | a rota não está no contrato (`OpenApiValidation`); a criação sai `NONE` |
| `AprendizadoConcorrenteIT` | 18/18 | `PUT` responde 404; a criação não recebe a categoria |
| `MatrizDeAutorizacaoE2E` | 2/7 | linha da matriz sem rota; `PUT` dá 404 |
| `ContratoPublicadoTest` | 1/12 | `PUT /api/v1/transactions/{id}/category no contrato` |
| `ScriptsDeInfraTest` | 1/3 | `security-secoes.sh`: a matriz não tem a linha da rota |

**Com a referência:** `task test` 2338 casos, só as falhas esperadas (sem `api.yml`, sem a linha do `security.md` e com o
filtro de contrato desligado no clone, que reprova o `ApiClientTest`); `task lint` verde; `AprendizadoE2E`,
`AprendizadoConcorrenteIT`, `CategorizadorNaPortaIT`, `MatrizDeAutorizacaoE2E`, `SaldoConcorrenteIT`, `TransacoesE2E`,
`CategoriaConcorrenteIT` e `RegraConcorrenteIT`, 102/102 (`AprendizadoE2E` sem o filtro de contrato).

**Mutantes aplicados na referência, `AprendizadoConcorrenteIT`, mortos:** ouvinte das transações sem `@Order` (2 casos:
ordem na exclusão e deadlock com 500); motor lendo a categoria sem trava (1 caso: criação com a categoria saindo).

**Sem cobertura:** o upsert e o `@Order` só têm IT (o gate de mutação não os vê); o texto das mensagens de 400 não é
fixado, só o campo; a exportação da LGPD não ganha caso, porque a regra aprendida está na mesma tabela da M-0051; o
mutante «motor sem trava» não aparece na ordem criação primeiro, onde a chave estrangeira já segura a exclusão; duas
correções que trocam uma regra já existente ao mesmo tempo só entram nas 20 threads.

## Gate (recomendada → alternativa)
- **G1. `hit_count`** (a fase não diz quem incrementa): ninguém, segue 0, e nada o lê (`AprendizadoE2E` confere) →
  `hit_count = hit_count + 1` na criação que usou a regra, o que põe uma trava de linha da regra em todo lançamento.
- **G2. Limpar a categoria pela rota** (a fase não diz): `categoryId` obrigatório; limpar segue no `PATCH` → `null`
  limpa, sem ensinar.
- **G3. Estabelecimento com menos de 3 caracteres:** não ensina → ensinar a descrição.
- **G4. Mesmo estabelecimento nas duas direções** (a chave da regra não leva o tipo): a última correção vence, e um
  reembolso corrigido troca a regra da compra, que deixa de servir ao débito → só trocar quando o tipo for o mesmo.

Nenhuma muda ADR.

**Gate de 2026-12-30:** seguiram as recomendadas, sob a autorização geral do Arthur. A G4 muda o que a pessoa vê e fica destacada
para ele rever.

## Pronto quando
- [x] os testes declarados passam (vermelhos em `expectativa_commit`)
- [x] corrigir uma transação faz a próxima do mesmo estabelecimento nascer com a categoria corrigida
- [x] `task test`, `task cover`, `task lint`, `task api:check` e `task mutation:diff` verdes
- [x] `api.yml`, `docs/artifacts/README.md` e a matriz do `docs/security.md` no mesmo commit

## Confronto
_Preenchido pelo `qa-tester` depois do diff. Nunca por quem implementou._

Confronto de 2026-12-30, `0a89707..9ea2620`, por um `qa-tester` que não escreveu os testes nem o código.

**Mecânico.** `task confrontar`: 18 arquivos, todos dentro do escopo; CONFORME (mecânico). Nenhum teste mudou entre
`expectativa_commit` e `ultimo_commit`.

**Suíte.** `task test` (2347), `lint` e `api:check` verdes, rodados pelo implementador; `cover`, `mutation:diff`, `lint` e
`api:check` rodados pelo loop principal, que os confere antes de fechar. Aqui: `AprendizadoConcorrenteIT` 21/21 e
`CategorizacaoServiceTest` 19/19, já com a emenda abaixo, e `task lint` verde com ela. `task test` inteiro não foi
repetido depois da emenda.

**Análise.** O diff faz o pedido. A mais, só a frase na descrição da criação («Sem categoryId, a categoria vem das suas
regras, quando alguma serve»): a ficha não a pedia, mas descreve o comportamento novo da rota, está em `arquivos:` e
cabe. Ordem das recusas, ordem de trava, `share` no motor, aprendizado na transação de quem chama (a trilha entra nela),
`toString()` sem texto, artefatos e `regras: []` conferem.

**Mutantes**, num clone, agrupados só quando o caso que mata cada um é distinguível. Depois de cada rodada,
`sha256sum -c` voltou OK nos arquivos mutados (`LearnCategory.java` conferido com o da árvore).

| Mutante | Quem matou |
|---|---|
| upsert sem `source = 'LEARNED'` | `CategorizadorNaPortaIT.nao_deve_alterar_a_regra_que_a_pessoa_escreveu...` |
| upsert sem comparar a categoria | `CategorizadorNaPortaIT.deve_trocar_a_categoria...` |
| upsert sem subir a versão | idem |
| upsert com alvo sem `where deleted_at is null` | `CategorizadorNaPortaIT`, três casos (SQL recusado) |
| origem gravada como `USER` | `CategorizadorNaPortaIT.deve_trocar_a_categoria...` |
| ouvinte das transações sem `@Order` | `AprendizadoConcorrenteIT`: deadlock (500) e ordem na exclusão |
| motor sem trava (`find`) | `CategorizadorTest` e `...nascer_com_a_regra_seguinte...` |
| motor com `lock` | `CategorizadorTest.deve_segurar_a_categoria_com_a_trava_compartilhada...` |
| motor para na primeira regra que casa | `CategorizadorTest`, `CategorizadorNaPortaIT` e `AprendizadoConcorrenteIT` |
| `LockCategory` com `for update` | `AprendizadoConcorrenteIT.nao_deve_esperar_quem_tambem_so_usa_a_categoria` |
| aprender antes de gravar a transação | `...travar_a_transacao_antes_da_regra`, deadlock e `CategorizacaoServiceTest` |
| aprender fora da transação | `...desfazer_a_correcao...` e `CategorizacaoServiceTest` |
| falha do aprendizado engolida | `...desfazer_a_correcao...` |
| categoria conferida antes de achar a transação | `CategorizacaoServiceTest` (404 virava 400) |
| categoria conferida antes da versão | **só o caso novo** (`...deve_recusar_na_ordem...`) |
| mínimo em UTF-16 | `AprendizadoDeRegraTest` |
| leitura da transação sem o dono | `MatrizDeAutorizacaoE2E` e `AprendizadoE2E` |
| regras do motor sem o dono | `AprendizadoE2E.nao_deve_dar_a_categoria_pela_regra_de_outra_pessoa` |
| `toString()` com o estabelecimento | `DadosForaDoToStringTest` |

**Lacunas achadas e fechadas** (casos acrescentados, em arquivos de `testes:`; nenhum alterado; o código passa neles):
- a ordem 409 antes do 400 da categoria não tinha caso: `CategorizacaoServiceTest`, um caso;
- a regra que muda de A para B enquanto A é excluída só era testada com a transação corrigida dentro de A, em que as
  duas se serializam antes da regra: `AprendizadoConcorrenteIT`, transação fora de A, nas duas ordens;
- correção contra edição da mesma transação (`PATCH` primeiro: 200, 409, nada ensinado): `AprendizadoConcorrenteIT`.

**Sem cobertura.** Nem todo `mata:` foi aplicado: ficaram de fora os de aplicação e de fatia que o `mutation:diff` mede ou
que o unitário fixa (aprender na criação ou no `PATCH`, descrição como reserva do estabelecimento curto, trilha, contrato). O
`updated_at` da regra trocada não é lido por teste nenhum (visto na leitura, sem mutante). Falha da trilha da regra não
é injetada: desfaz tudo por estar na mesma transação.

**Observação, não é divergência.** A descrição de `categorizarTransacao` promete que as próximas «nascem com a
escolhida»; não nascem quando uma regra escrita pela pessoa também casa (D10), quando o texto tem menos de 3 caracteres
(G3) ou quando o sentido é o oposto (G4). Só o texto do contrato generaliza; o comportamento é o da ficha. Se for
ajustar, é uma frase em `openapi.transacoes.categorizar.descricao`.

**Loop principal,** antes da emenda: `task cover` (2347 de unidade e 874 de integração e E2E), `task lint` e `task api:check`
verdes; `task mutation:diff` com 428 de 483 (89%). Depois da emenda, `task cover` e `task lint` de novo, antes do PR.

**Veredito: CONFORME.**
