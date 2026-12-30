---
id: M-0050
titulo: Buscar e listar as próprias transações, com filtros, ordem e páginas
origem: docs/fases/fase-2.md, seção «M-0050», com a seção 1 e as decisões D3 e D5; notas de 2026-12-29 do ADR-0002 (contagem no `DataSource` e teto do B18); filtros do ADR-0001 (seção 4)
status: em-execucao
# expectativa_commit: o hash do commit `test(...)`, preenchido ao commitar a expectativa.
expectativa_commit: 75b9817
ultimo_commit: 7dda0e1
arquivos:
  - backend/src/main/java/com/fintrack/transactions/**
  - backend/src/main/resources/messages.properties
  - backend/src/main/resources/messages_pt_BR.properties
  - docs/artifacts/api.yml
  - docs/artifacts/README.md
  - docs/security.md   # só a linha da matriz de autorização
fora_do_escopo:
  - "`users/**`, `accounts/**` e `categories/**`: `FindProfile`, `FindAccount` e `FindCategory` bastam"
  - "`security/**` e `shared/**`: página, erro, `Accept` e consulta ilegível estão prontos"
  - "Migration e índice (`schema.yml` incluído): a V13 é da M-0051, que entra antes"
  - "`backend/pom.xml` e `Taskfile.yml`: `transactions` já está no alcance da mutação"
  - "Filtro `tag` (M-0053), aprendizado (M-0052), totais ou somas na resposta, busca sem acento, cursor"
  - "`README.md` e o texto corrido do `docs/security.md`: M-0058"
testes:
  # novos
  - backend/src/test/java/com/fintrack/transactions/TransacoesBuscaE2E.java
  - backend/src/test/java/com/fintrack/transactions/ConsultasPorListagemIT.java
  - backend/src/test/java/com/fintrack/transactions/api/BuscaDeTransacoesWebTest.java
  - backend/src/test/java/com/fintrack/transactions/application/BuscaDeTransacoesServiceTest.java
  - backend/src/test/java/com/fintrack/testsupport/ContadorDeSql.java
  # linhas novas em teste que já existe
  - backend/src/test/java/com/fintrack/transactions/api/TransacoesWebTest.java   # só o dublê da porta nova
  - backend/src/test/java/com/fintrack/security/MatrizDeAutorizacao.java
  - backend/src/test/java/com/fintrack/security/PreparosDaMatriz.java
  - backend/src/test/java/com/fintrack/shared/web/AcceptNaoAtendidoWebTest.java
  - backend/src/test/java/com/fintrack/contract/ContratoPublicadoTest.java
artefatos:
  - docs/artifacts/api.yml
  - docs/artifacts/README.md
regras: [2, 5, 7]
---

## O quê
`GET /api/v1/transactions` (`USER`) devolve a página das transações vivas de quem pede, e só dela, filtrada, ordenada e
contada com os mesmos filtros, em até 3 comandos SQL.

## Por quê
O ADR-0001 (seção 4) e a fase 2 preveem a rota: a M-0049 criou o lançamento, e só se lê uma transação sabendo o id. É a
primeira listagem que cresce sem limite, e por isso a primeira sob o B18.

## Como
**Parâmetros**, todos opcionais; vazio é o mesmo que ausente:

| Parâmetro | Valores | Recusa (400 `validation` no nome do parâmetro) |
|---|---|---|
| `page`, `size` | os de `PedidoDePagina` (0; 20, de 1 a 100) | fora da faixa |
| `sort` | `bookedAt`, `amount`, `description`, com `asc` ou `desc`; padrão `bookedAt,desc` | outro campo ou direção |
| `from`, `to` | `AAAA-MM-DD`, dias inclusivos no fuso do perfil | outra forma, dia inexistente, ano com mais de 4 dígitos; `to` antes de `from` é erro em `to` |
| `accountId`, `categoryId` | UUID | não é UUID, ou a pessoa não vê o id (inexistente, excluído ou alheio), com a mesma mensagem |
| `minAmount`, `maxAmount` | texto `\d{1,12}(\.\d{1,4})?`, inclusivos, comparados como número, sem olhar a moeda | sinal, expoente, vírgula, casa a mais; `maxAmount` menor que `minAmount` é erro em `maxAmount` |
| `q` | até 254 caracteres, sem U+0000; em branco não filtra; não é aparado | longo demais ou com U+0000 |
| `status` | `PENDING`, `POSTED` | outro valor, também em minúsculas |
| `direction` | `CREDIT`, `DEBIT` | idem |

Parâmetro desconhecido é ignorado, como nas outras listagens. Os filtros somam (E).

**`q`** é texto, nunca padrão, como na M-0016: `strpos(lower(campo), lower(?)) > 0` em `description`, `merchant_name` e
`notes`, cada um por si (nada de concatenar), com a caixa do banco.

**Datas.** `from` vira `booked_at >= from.atStartOfDay(fuso)`; `to` vira `booked_at < (to + 1 dia).atStartOfDay(fuso)`.
O fuso vem de `FindProfile`, lido uma vez, no serviço, e só quando há `from` ou `to`. Transações futuras e pendentes aparecem.

**Ordem** por constantes (`booked_at`, `amount`, `lower(description)`), sempre com `id asc` no empate, nas duas direções.

**Resposta:** `Pagina` de `TransactionResponse`, igual ao `GET /transactions/{id}`, com `version` e sem campo nulo.
`operationId` `listarTransacoes`; respostas 200, 400 e 401. Sem trilha: nenhuma leitura própria audita.

**B18.** No máximo 3 comandos (contagem, página e fuso), com qualquer filtro e com resultado (G4). Por isso a posse de
`accountId` e `categoryId` **só se confere quando o total é zero**: um resultado já prova que o id é da pessoa, porque o
SQL filtra por `user_id`.

**Assinaturas que os testes usam** (o resto é do implementador):

- `transactions.application.port.in.SearchTransactions.search(Query)` devolve `Pagina<Transaction>`; `Query(UUID userId,
  PedidoDePagina page, LocalDate from, LocalDate to, UUID accountId, UUID categoryId, BigDecimal minAmount,
  BigDecimal maxAmount, String text, Transaction.Status status, Direction direction)`. `page` chega com campo e direção.
- `application.port.out.TransactionSearch` (porta nova, para não mexer no `TransactionStore` e no dublê dele):
  `find(userId, Filter, PedidoDePagina)` e `count(userId, Filter)`; `Filter(Instant from, Instant before, accountId,
  categoryId, minAmount, maxAmount, text, status, direction)`, com `before` exclusivo.
- `application.TransactionSearchService(TransactionSearch, FindAccount, FindCategory, FindProfile)`: a busca não trava a
  categoria (`LockCategory` é da gravação).
- A rota fica no `TransactionController`, que passa a receber também `SearchTransactions`.
- `toString()` de `Query` e de `Filter` sem `text` nem valores.

**Armadilhas:** o adaptador se chama `*Jdbc*` (senão o gate de mutação o conta sem teste) e o SQL é só de constantes (o
SpotBugs acusa concatenação, M-0016); o perfil `openapi` precisa do caso de uso sem banco; `accountId` e `categoryId` sem
`example` no contrato (o `TransacoesBuscaE2E` manda cada exemplo à rota); `minAmount` é texto no contrato, não número; o
400 de exemplo da rota aponta `size` (`@ExemploDeCampo`); ver `docs/references/armadilhas-de-rota-e-contrato.md`.

**Índice:** nenhum novo. A ordem por `amount` e por `description` e o `q` ordenam e varrem as linhas da pessoa; os índices
da V12 servem ao filtro por dono, conta e categoria. A carga com 100 mil linhas é da Fase 5.

**Tamanho:** uns 8 arquivos em `backend/src/main`.

**Referência de implementação:** não houve. O contador do B18 foi provado numa rota que já existe.

## Varredura (3a)
| Comando | Achado |
|---|---|
| `git grep -nE "api/v1/transactions" -- backend/src/main tests Taskfile.yml .github docs/artifacts/README.md README.md docs/security.md frontend` | o `TransactionController`, a matriz do `security.md` e o parágrafo da M-0049 no `docs/artifacts/README.md` |
| `git grep -lE "TransactionController" -- backend/src` | `TransacoesWebTest` e `AcceptNaoAtendidoWebTest`: os dois ganham o dublê |
| `git grep -nE "implements TransactionStore\|new TransactionService\(" -- backend/src` | `LivroDeTeste`: por isso a porta de busca é separada |
| `git grep -lE "MatrizDeAutorizacao\b\|PreparosDaMatriz\|PaginaAdminUserResponse" -- backend/src/test tests` | os de `testes:`; `ExemplosDeErroReaisE2E`, `OpenApiCompletudeIT`, `MatrizDeAutorizacaoE2E` e `security-secoes.sh` pegam a rota nova sem mudar |

Comportamento antigo que muda: `GET /api/v1/transactions` hoje é 405; nenhum teste fora de `testes:` o espera.

## Testes
Cada caso tem a linha `prova: … · mata: …`.

**Medido em 2026-12-30**, sobre `212fb03` (M-0049).

**Sem a implementação, compilação.** `task test` para no `testCompile`: faltam `SearchTransactions`,
`TransactionSearch` e `TransactionSearchService`.

**Sem a implementação, execução**, num clone fora da árvore com um esqueleto só de assinaturas (as duas portas e o
serviço, que lança `UnsupportedOperationException`; nenhuma rota). O esqueleto não entra no commit.

| Teste | Vermelho | Saída |
|---|---|---|
| `BuscaDeTransacoesWebTest` | 65/65 | a rota responde 405 |
| `BuscaDeTransacoesServiceTest` | 12/12 | o esqueleto não busca |
| `AcceptNaoAtendidoWebTest` | 12/291 | os casos da linha nova: 405 |
| `ContratoPublicadoTest` | 2/10 | sem a operação e sem `PaginaTransactionResponse` |
| `TransacoesBuscaE2E` | 34/34 | `GET operation not allowed on path` (validador), 405 sem ele, ou `api.yml sem /api/v1/transactions` |
| `ConsultasPorListagemIT` | 1/2 | 405; o caso do instrumento passa |
| `MatrizDeAutorizacaoE2E` | 3/7 | linha da matriz sem rota; 405 |
| `ScriptsDeInfraTest` | 1/3 | `security-secoes.sh`: a matriz não tem a linha |

`task lint` verde com o esqueleto. `TransacoesWebTest` 65/65 verde com o dublê novo, `ArchitectureRulesTest` e
`MatrizDeAutorizacaoTest` verdes.

**`ExemplosDeErroReaisE2E` 2/36 não é desta ficha:** é o 409 que a emenda da M-0049 (`8813c17`) resolve, ainda fora desta
branch. A M-0049 (até `e71c72e`) entra aqui antes da execução; a emenda não toca arquivo de `testes:`.

**O caso do instrumento** (`deve_contar_um_comando_a_mais…`) já passa, de propósito: roda em `GET /accounts` e prova que o
contador vê um e três comandos a mais, sem contar duas vezes, e que os dois da autenticação ficam fora.

Os casos de resultado (filtros, datas, ordem, `q`, B18 da rota) **nunca foram vistos verdes**: não houve referência.

**Mutantes do confronto além dos dos casos:** `strpos` sem `lower` num só dos três campos; filtro de `user_id` fora dos
parênteses do `q`; `count` sem `deleted_at`.

**Emenda na execução (causa proposta `E`):** o caso `q="   "` da busca por trecho sai por `ApiClient.semContrato`, porque o
validador do cliente recusa o pedido (`validation.request.parameter.missing`) antes de o servidor ser medido; os demais seguem validados.

**Sem cobertura:**
- Parâmetro repetido: fica o que o Spring fizer, como na M-0016.
- Sem instantâneo entre contagem e página, nem entre páginas (`offset`).
- Caixa fora do ASCII e acento no `q`: seguem o locale do banco.
- O contador do B18 só vê a thread do pedido e o que passa pelos `DataSource` do contexto: uma consulta feita em outra
  thread escaparia.
- O SQL de filtros e de ordem só tem E2E: o gate de mutação não o vê.
- Desempenho com volume (Fase 5). Rate limit: não há.
- O texto das mensagens de 400 não é fixado, só o campo e a igualdade entre id alheio e inexistente.

## Gate (recomendada → alternativa)
- **G1. Id alheio, excluído ou inexistente no filtro:** 400 no campo (regra 2 da fase) → lista vazia.
- **G2. Intervalo invertido:** erro no fim do intervalo (`to`, `maxAmount`) → no começo (`from`, `minAmount`).
- **G3. Valor do filtro:** sem sinal, até 4 casas (a escala da coluna, sem moeda para dizer menos); zero vale → só 2 casas;
  ou aceitar negativo.
- **G4. Teto do B18 com filtro:** vale com qualquer filtro que tenha resultado, e a posse só se confere com total zero →
  conferir antes e aceitar 4 ou 5 comandos com `accountId` ou `categoryId`.
- **G5. Empate da ordem:** `id asc` nas duas direções, como na M-0016 → o id segue a direção.

Nenhuma muda ADR.

**Gate de 2026-12-30:** seguiram as recomendadas, sob a autorização geral do Arthur.

## Pronto quando
- [ ] `task test:filtro -- 'BuscaDeTransacoes*,TransacoesWebTest,AcceptNaoAtendidoWebTest,ContratoPublicadoTest'` passa
- [ ] `task test:filtro -- 'TransacoesBuscaE2E,ConsultasPorListagemIT,MatrizDeAutorizacaoE2E,ExemplosDeErroReaisE2E'` passa
- [ ] página de 50 com categoria em até 3 comandos SQL, o mesmo número que a de 1
- [ ] `task test`, `task cover`, `task lint`, `task api:check` e `task mutation:diff` verdes
- [ ] `api.yml`, `docs/artifacts/README.md` e a matriz do `docs/security.md` no mesmo commit

## Confronto
_Preenchido pelo `qa-tester` depois do diff. Nunca por quem implementou._
