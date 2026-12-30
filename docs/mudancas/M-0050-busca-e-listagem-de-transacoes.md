---
id: M-0050
titulo: Buscar e listar as próprias transações, com filtros, ordem e páginas
origem: docs/fases/fase-2.md, seção «M-0050», com a seção 1 e as decisões D3 e D5; notas de 2026-12-29 do ADR-0002 (contagem no `DataSource` e teto do B18); filtros do ADR-0001 (seção 4)
status: fechada
# expectativa_commit: o hash do commit `test(...)`, preenchido ao commitar a expectativa.
expectativa_commit: 75b9817
ultimo_commit: d4b9bfc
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
- [x] `task test:filtro -- 'BuscaDeTransacoes*,TransacoesWebTest,AcceptNaoAtendidoWebTest,ContratoPublicadoTest'` passa
- [x] `task test:filtro -- 'TransacoesBuscaE2E,ConsultasPorListagemIT,MatrizDeAutorizacaoE2E,ExemplosDeErroReaisE2E'` passa
- [x] página de 50 com categoria em até 3 comandos SQL, o mesmo número que a de 1
- [x] `task test`, `task cover`, `task lint`, `task api:check` e `task mutation:diff` verdes
- [x] `api.yml`, `docs/artifacts/README.md` e a matriz do `docs/security.md` no mesmo commit

## Confronto
**CONFORME** (2026-12-30), com uma emenda de teste a commitar: o código faz o que a ficha pede, e só isso.

**Mecânico** (`task confrontar -- M-0050 --ate 7dda0e1`): 12 arquivos dentro do escopo, nenhum fora. `api.yml`,
`docs/artifacts/README.md` e a matriz do `security.md` estão no mesmo commit (`09f6f20`).

**Suíte.** `task test` (2271), `lint` e `api:check` verdes pelo implementador. `task cover`, `mutation:diff`, `lint` e
`api:check`: rodados pelo loop principal, que confere o resultado antes de fechar. No confronto, num clone:
`TransacoesBuscaE2E` 35/35 com a emenda e `task lint` verde. O vermelho de `expectativa_commit` não foi refeito.

**Teste alterado depois da expectativa:** só o caso `q="   "` (`7dda0e1`), já registrado em «Emenda na execução». Não
afrouxa a asserção.

**Método dos mutantes.** Em vez de um `Edit` por mutante: chave temporária no adaptador e no serviço do clone, e
`@ParameterizedClass` nas duas classes, numa rodada só, com a linha `nenhum` toda verde. Depois os arquivos voltaram, com
o `sha256sum` igual ao de antes. Os dois sobreviventes foram reaplicados por `Edit`, um a um.

| Mutante | Quem matou |
|---|---|
| cada um dos 9 filtros retirado (`from`, `to`, conta, categoria, mínimo, máximo, `status`, `direction`; no `q`, descrição, estabelecimento e nota) | filtros combinados, datas, extremos ou `q` |
| `>=` por `>` e `<=` por `<` (`from`, `minAmount`, `maxAmount`); `<` por `<=` (`to`) | datas e extremos |
| `like` no lugar de `strpos`; `lower` fora do parâmetro; `lower` fora do estabelecimento | `q` |
| **`lower` fora da descrição; `lower` fora da nota** | **sobreviveram**; matados pela emenda, cada um na sua asserção |
| `or` do `q` sem parênteses (escapa do dono e da exclusão) | `q` e filtros |
| sem `user_id` | isolamento e mais 6 casos; `MatrizDeAutorizacaoE2E`, item (e) («B em /api/v1/transactions») |
| sem `deleted_at` nos dois, só na contagem, só na página; contagem sem `q` ou sem categoria | filtros combinados |
| sem desempate; desempate `desc`; desempate que segue a direção | ordem |
| cada uma das 6 ordens invertida; valor como texto; descrição sem `lower` | ordem |
| `limit` com um a mais; `offset` igual ao número da página | ordem, página a página |
| interrogações trocadas: `from`/`before`, conta/categoria, mínimo/máximo, `status`/`direction`, `q`/`status` | filtros, datas, extremos, isolamento ou `q` |
| dias em UTC; dia de 24 h; `to` sem somar o dia | datas (o de 24 h, nos casos de 23 e 25 horas) |
| posse não conferida | isolamento |
| posse conferida antes; categoria lida linha a linha; fuso lido por linha | `ConsultasPorListagemIT` |

Retirar o `coalesce` é mutante equivalente (nulo com `or` dá no mesmo) e não foi contado.

**Lacuna achada e fechada** (causa proposta `E`): a ficha pedia `strpos` sem `lower` num campo só, mas o único texto
gravado com maiúscula que um caso procurava em minúscula era o do estabelecimento. Caso novo no `TransacoesBuscaE2E`:
`deve_achar_o_texto_gravado_em_maiusculas_em_cada_um_dos_tres_campos`.

**Sondas** (clone; nenhuma deu 500):
- anos 0000 e 9999-12-31 (o dia seguinte tem 5 dígitos) respondem 200, também em `Pacific/Kiritimati`, `Etc/GMT+12` e
  `Pacific/Apia`, com o dia que Apia pulou;
- dígito não ASCII, sinal, espaço e quebra de linha em valor ou dia são 400 no campo; `q` vai até 254 unidades UTF-16
  (127 emojis);
- página além do fim, até `page=2147483647`, é 200 vazia com o total certo;
- id de outra pessoa dá o mesmo 400 que o inexistente, sozinho ou combinado; conta com transação viva não se exclui
  (409) e a categoria excluída solta as transações, então um resultado não esconde id excluído;
- parâmetro repetido (o que a ficha deixou ao Spring): `q`, `from`, `to`, valores, `status` e `direction` juntam por
  vírgula (`q=&q=` procura «,»); `page`, `size`, `accountId` e `categoryId` ficam com o primeiro; `sort=amount&sort=desc`
  vale como `amount,desc`.

**Contrato e dado pessoal.** `from` e `to` sem exemplo, com o motivo no `TransactionController`; `accountId` e
`categoryId` também sem. O `InstitutionResponse` só mudou de posição no `api.yml`: os esquemas que já existiam são
iguais, e o único novo é `PaginaTransactionResponse`. `toString()` de `Query` e `Filter` sem texto nem valores; o código
novo não registra log.

**Observação, sem pedir mudança:** com total zero, conta, categoria e dias juntos somam 4 comandos; o G4 limita o teto
ao pedido com resultado.

**Rodados pelo loop principal em 2026-12-30, antes da última emenda de teste:** `task cover` (2271 e 837 testes, cobertura atendida),
`task mutation:diff` (395 de 450, 88%), `task lint` e `task api:check` verdes.
