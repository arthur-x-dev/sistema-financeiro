---
id: M-0046
titulo: Criar Money e CurrencyCode no kernel e preparar os testes de varredura para as rotas da Fase 2
origem: docs/fases/fase-2.md, seção «M-0046», com as decisões D3 e D4 (aprovadas pelo Arthur em 2026-12-29)
status: fechada
# expectativa_commit: o hash do commit `test(...)`, preenchido ao commitar a expectativa.
expectativa_commit: b0e00d2
ultimo_commit: b126180
arquivos:
  - backend/src/main/java/com/fintrack/shared/money/**
  - backend/src/main/java/com/fintrack/shared/web/*Dinheiro*.java
  - backend/pom.xml   # só `targetClasses` e `excludedClasses` do PIT
  - Taskfile.yml      # só o filtro de pacotes do `mutation:diff`
  - README.md         # só a linha do `task mutation`, que passa a descrever alcance antigo
  # não são da implementação: chegaram pelo merge da branch `fase-2`, com a divisão e as notas aprovadas pelo Arthur em 2026-12-29
  - docs/fases/fase-2.md
  - docs/adr/0001-fintrack-stack-e-arquitetura.md
  - docs/adr/0002-estrategia-de-testes.md
fora_do_escopo:
  - "Rota, migration, `api.yml` e `messages*.properties`: não há rota nova, e o erro reusa `validation.tipo`"
  - "`backend/src/main/java/com/fintrack/shared/problem/**`: o nome do campo sai do caminho que o Jackson já monta"
  - "JaCoCo no `pom.xml`: `shared.money` já está nos pacotes críticos de 95% e 85%"
  - "`docs/adr/**`: as notas de D1 a D3 são do `tech-lead`, e chegaram por merge"
  - "`split` recusar parcela zero: é da M-0055 (`fase-2.md`)"
testes:
  # vermelhos
  - backend/src/test/java/com/fintrack/shared/money/MoneyTest.java
  - backend/src/test/java/com/fintrack/shared/money/MoneyPropriedadeTest.java
  - backend/src/test/java/com/fintrack/shared/money/MoneyEsquemaTest.java
  - backend/src/test/java/com/fintrack/shared/money/CurrencyCodeTest.java
  - backend/src/test/java/com/fintrack/shared/web/DinheiroWebTest.java
  - backend/src/test/java/exemplo/fundacaohttp/ControladorDeDinheiro.java
  - backend/src/test/java/com/fintrack/build/PitAlcanceTest.java
  # preparo: verde com o código de hoje
  - backend/src/test/java/com/fintrack/security/PreparosDaMatriz.java
  - backend/src/test/java/com/fintrack/security/MatrizDeAutorizacaoE2E.java
  - backend/src/test/java/com/fintrack/security/MatrizDeAutorizacaoTest.java
  - backend/src/test/java/com/fintrack/contract/ExemplosDeErroReaisE2E.java
  - backend/src/test/java/com/fintrack/architecture/ArchitectureRulesTest.java
  - backend/src/test/java/com/fintrack/architecture/FintrackArchRules.java
  - backend/src/test/resources/archunit.properties
artefatos: []
regras: []
---

## O quê
Existem `Money` e `CurrencyCode` em `shared.money`, com a forma JSON `{"amount": "10.00", "currency": "BRL"}`: casa decimal
a mais, número no lugar do texto e moeda que não seja o código ISO 4217 exato são 400 `validation` no campo. O teste de
mutação alcança `accounts`, `categories` e `transactions`, e os testes de varredura passam a pedir um preparo por rota.

## Por quê
Toda a Fase 2 usa dinheiro (`fase-2.md`, regra 3 e R7), e as fichas seguintes disputariam `pom.xml`, `Taskfile.yml` e a
matriz de autorização. Três testes de hoje não aguentam a primeira rota com recurso (`fase-2.md`, 4.4): o
`ExemplosDeErroReaisE2E` supõe que uma conta nova basta, a matriz tem o preparo num `if` por rota e não prova os itens (d)
e (e) da 4.2 do ADR-0002, e o `failOnEmptyShould=false` deixa regra de arquitetura passar no vácuo.

## Como
**Dinheiro (`shared.money`, sem arredondar sozinho):**

- `record CurrencyCode(String code)`, com `decimalPlaces()`. Sem normalizar o texto; moeda sem casas definidas (`XXX`,
  `XAU`) é recusada.
- `record Money(BigDecimal amount, CurrencyCode currency)`. O construtor guarda o valor nas casas da moeda e aceita zeros
  a mais (o `NUMERIC(19,4)` volta com quatro casas); valor que não cabe é recusado. Pode ser negativo e passar de 12 dígitos.
- `Money.of(String, String)`, `Money.rounded(BigDecimal, CurrencyCode)` (`HALF_EVEN`), `add`, `subtract` e
  `List<Money> split(int)`, de 1 a 48: parcelas 2..n truncadas na menor unidade, e a primeira fica com a sobra inteira.
- Recusa é `IllegalArgumentException` (moeda, casa a mais, moedas diferentes, número de parcelas); nulo é
  `NullPointerException`.
- O record leva a anotação de esquema: `amount` e `currency` são texto e obrigatórios (G4).

**JSON (`shared.web`, arquivo com `Dinheiro` no nome, registrado no Jackson da aplicação, como o `TextoDeEntrada`):**

- Saída: os dois campos como texto, `amount` nas casas da moeda.
- Entrada: objeto com exatamente `amount` e `currency`, ambos texto; `amount` é `-?` com 1 a 12 dígitos ASCII e, se a
  moeda tem casas, um ponto com até tantos dígitos. O resto é `reportInputMismatch` no nível do `Money`: o
  `ManipuladorDeProblemas` responde 400 no nome do campo do dinheiro, com `validation.tipo`, sem mudar nada nele.

**Alcance da mutação (D3):** acrescentar `com.fintrack.accounts.*`, `categories.*` e `transactions.*` ao `targetClasses`,
com `*Jdbc*` e `*Config*` deles no `excludedClasses`; a linha `transactions.domain.*` fica (o `PomGatesTest` a exige). No
`mutation:diff`, os três módulos inteiros no filtro. O gate **não** vê `shared.web`: o conversor só tem os mutantes do
confronto.

**Aviso ao implementador:** o find-sec-bugs acusa ReDOS em expressão com grupo opcional para as casas
(`-?[0-9]{1,12}(\.([0-9]+))?`, também com quantificador possessivo) e quebra o `task lint`. Vale outra forma de conferir;
`\d` e `new BigDecimal` aceitam dígito não ASCII, e os testes o recusam.

**Referência de implementação:** houve, num clone fora da árvore, só de `shared.money`, do conversor e do alcance do PIT
(risco: o nome do campo no erro do Jackson e o esquema do swagger-core, que a leitura não mostra). Não entra no commit.

## Preparo dos testes (verde com o código de hoje)
- **`PreparosDaMatriz`**: uma entrada por linha protegida (posse, semente e corpo). Posses: próprio, recurso de dono,
  listagem de dono e administração. O `MatrizDeAutorizacaoTest` reprova, sem Docker, linha sem preparo, preparo órfão e
  rota com `{id}` sem a prova do item (d).
- **Itens (d) e (e)** no `MatrizDeAutorizacaoE2E`, genéricos: hoje (d) cobre `GET /users/me/data-exports/{id}` e (e) cobre
  `GET /users/me/consents` (a marca é a hora da concessão de A).
- **`ExemplosDeErroReaisE2E`**: usa a mesma semente antes do caso do 400 (parâmetro de caminho e `If-Match`). O caso do
  `instance` segue sem semente, porque o exemplo de erro fala de quem não tem nada.
- **ArchUnit**: `failOnEmptyShould=true`. A exceção é `FintrackArchRules.NAO_NASCIDOS` (`accounts`, `transactions`,
  `categories`, `budgets`, `integrations`, `reports`), e o `ArchitectureRulesTest` exige que ela seja exatamente os módulos
  sem classe. **Para a M-0047 e a M-0048:** a expectativa tira o módulo da lista (fica vermelha até ele nascer) e põe as
  linhas novas na matriz e no `PreparosDaMatriz`. A `fase-2.md` cita três exceções; as outras três saem assim.

## Varredura (3a)
| Comando | Achado |
|---|---|
| `grep -rnwE "Money\|CurrencyCode" backend/src/main frontend` | nada: tipos novos, sem quem importe |
| `git grep -lE "shared\.money\|shared/money"` | `pom.xml` (já no PIT e no JaCoCo), `PomGatesTest`, `PitAlcanceTest`, plantada `MoneyComFloat` (R7), ADRs, `fase-2.md`, `TODO.md`: nada a mudar além do `PitAlcanceTest` |
| `git grep -nE "transactions\\?\.domain" -- Taskfile.yml backend/pom.xml .github` | filtro do `mutation:diff` e `targetClasses`: os dois em `arquivos:`; o include do JaCoCo não muda |
| `git grep -nE "Teste de mutação\|task mutation" -- README.md docs/security.md docs/artifacts .github` | `README.md:79` descreve o alcance antigo (entra em `arquivos:`, apesar de a `fase-2.md` 4.2 só prever o `README` na M-0057 e na M-0058); `ci.yml` e `noturno.yml` só chamam o alvo |
| `git grep -nE "failOnEmptyShould"` | `archunit.properties`, `ArchitectureRulesTest` (texto antigo, atualizado), ADR-0002 (descreve a Fase 0 e já prevê a volta) |
| `git grep -lE "FintrackArchRules\|MatrizDeAutorizacao\b\|ExemplosDeErroReaisE2E" -- backend/src` | `FintrackArchRulesTest`, `ContratoPublicadoTest` e `OpenApiCompletudeIT` só leem regras e linhas, que não mudam de assinatura |

## Testes
Cada caso tem a linha `prova: … · mata: …`. Medido em 2026-12-29.

**Vermelho de compilação** (classes que não existem), no `task test`: os erros saem só de `CurrencyCodeTest`, `MoneyTest`,
`MoneyPropriedadeTest`, `MoneyEsquemaTest`, `DinheiroWebTest` e `ControladorDeDinheiro`.

```
[ERROR] .../shared/money/CurrencyCodeTest.java:[17,9] cannot find symbol
[ERROR] .../shared/money/MoneyEsquemaTest.java:[22,60] cannot find symbol
[ERROR] .../shared/money/MoneyPropriedadeTest.java:[28,15] cannot find symbol
[INFO] BUILD FAILURE
```

**O resto compila sem eles** (clone do `HEAD` só com as outras mudanças de teste): `task test`, 1551 casos, **14 vermelhos,
todos do `PitAlcanceTest`** (3 pacotes fora do `targetClasses`, 6 exclusões, 5 classes que o `mutation:diff` não vê):

```
[ERROR] Tests run: 47, Failures: 14, Errors: 0, Skipped: 0 <<< FAILURE! -- in com.fintrack.build.PitAlcanceTest
[ERROR] Tests run: 1551, Failures: 14, Errors: 0, Skipped: 0
```

No mesmo clone, `task test:filtro` com `MatrizDeAutorizacaoE2E` e `ExemplosDeErroReaisE2E`: 21 de 21. Trocando B por A no
próprio teste, os casos (d) e (e) reprovam (2 de 7), ou seja, não passam no vácuo.

Com a referência: `task test` verde (1686) e `task mutation:diff` em `shared.money` com 19 de 19 mutantes mortos. O
`task test` levou 1 min 43 s nesta máquina (teto de 90 s da fase; 1 min 41 s sem os casos de dinheiro).

**Mutantes do confronto além dos declarados nos casos:** a consulta da exportação sem filtrar por usuário (mata o item (d))
e a dos consentimentos sem filtrar por usuário (mata o item (e)).

**Sem cobertura:** zeros à esquerda (`"007"`) não são fixados; o texto da mensagem do 400 também não (só o campo).
Não rodaram na expectativa: `task test:it`, `task cover` e `task api:check`.

## Gate (recomendada → alternativa)
- **G1. Campo do erro:** o do dinheiro (`price`, `openingBalance`) → `openingBalance.amount`, que exige mexer no
  `ManipuladorDeProblemas`. Numa lista, o campo é o da lista (`items`), como já acontece com os demais erros do Jackson.
- **G2. Zero a mais no JSON** (`"10.000"` em BRL): recusar, só o construtor aceita → aceitar, porque o valor é o mesmo.
- **G3. `split` de valor negativo:** espelho do positivo (-33,34, -33,33, -33,33) → recusar.
- **G4. Esquema OpenAPI do `Money` já nesta ficha** (`MoneyEsquemaTest`) → deixar para a M-0047, que teria de pôr
  `shared/money` em `arquivos:`. Sem isto, a primeira rota publica `amount` numérico e `currency` objeto.

Nenhuma muda ADR.

**Gate de 2026-12-29:** seguiram as recomendadas, sob a autorização geral do Arthur.

## Pronto quando
- [x] `task test:filtro -- 'MoneyTest,MoneyPropriedadeTest,MoneyEsquemaTest,CurrencyCodeTest,DinheiroWebTest,PitAlcanceTest'` passa (vermelho em `expectativa_commit`)
- [x] `task test`, `task cover`, `task lint` e `task api:check` verdes, com o `api.yml` inalterado
- [x] `task mutation` mede `shared.money` com ≥ 70%
- [x] `task test:filtro -- 'MatrizDeAutorizacaoE2E,ExemplosDeErroReaisE2E'` segue verde

## Confronto
_Preenchido pelo `qa-tester` depois do diff. Nunca por quem implementou._

**Veredito: CONFORME.** 2026-12-30, código em `b126180`, expectativa em `b0e00d2`.

**Mecânico:** `task confrontar -- M-0046` dá CONFORME, 9 arquivos no escopo. Os três de `docs/` vieram do merge da
`fase-2`, e `arquivos:` os declarou depois do código (`5cd6dc0`). Só no trecho do código (`--desde 4c06916`), são 6
arquivos, também no escopo. Nenhum teste mudou desde `b0e00d2`, e o `api.yml` não mudou.

**Suíte (números do loop principal):** `task test` 1686 verdes, `task lint` e `task api:check` verdes,
`MatrizDeAutorizacaoE2E` e `ExemplosDeErroReaisE2E` 21 de 21. `task mutation:diff` e `task cover` são rodados pelo loop
principal, que confere o resultado antes de fechar.

**Diff contra o pedido:** faz o que «O quê» e «Como» pedem, com os gates G1 a G4 nas recomendadas, e nada além.

**Mutantes,** num clone, com o `sha256` de todos os arquivos mutados igual ao de antes no fim:

| Onde | Mutante | Quem matou |
|---|---|---|
| `DinheiroJson` | `amount` numérico na saída | ler e escrever; ida e volta |
| `DinheiroJson` | `Character::isDigit` | dígitos árabe e de largura cheia |
| `DinheiroJson` | teto de 13 e teto de 11 | 13 dígitos; 999999999999.99 |
| `DinheiroJson` | uma casa a mais; 2 casas fixas | `"10.000"`, `"1.0"` JPY, CLF |
| `DinheiroJson` | sem `size() != 2` | terceiro campo |
| `DinheiroJson` | moeda em maiúsculas; moeda padrão BRL | `brl`; objeto sem `currency` |
| `DinheiroJson` | sinal não removido; `trim`; aceitar número | negativos; `" 10"`; `10`, `10.5` e o item da lista |
| `DinheiroJson` | aceitar trecho sem dígito | `".5"`, `"5."` |
| `DinheiroJson` | sem o `try/catch` do `CurrencyCode` | **sobreviveu**, equivalente: o Jackson embrulha a exceção, e o 400 em `price` é o mesmo |
| `Money.split` | `FLOOR`; `HALF_EVEN`; sobra na última | `MoneyTest`, `MoneyPropriedadeTest` |
| `Money.split` | teto 47; sem teto; `parts < 0` | limites 1 e 48; fora da faixa |
| `Money` | `HALF_UP` no `rounded`; `HALF_EVEN` no construtor | empate; casa a mais |
| `Money` | `subtract` sem conferir a moeda; comparar só as casas | moedas diferentes |
| `Money` | sem `@Schema` em `amount`; `currency` não obrigatória | `MoneyEsquemaTest` |
| `CurrencyCode` | aceitar casas -1; `toUpperCase` | `CurrencyCodeTest` |
| `pom.xml` | sem `accounts.*`; exclusão larga `users.*Exp*` | `PitAlcanceTest` |
| `Taskfile.yml` | sem `categories` no filtro do `mutation:diff` | `PitAlcanceTest` |
| `NAO_NASCIDOS` | tirar `accounts` | R4 falha no vazio e a lista acusa |
| `NAO_NASCIDOS` | acrescentar `users` | a lista acusa (mesmo caso da linha acima, na mesma rodada) |
| `archunit.properties` | `failOnEmptyShould=false` | `ArchitectureRulesTest` |
| itens (d) e (e) | os dois stores ignorando quem pede (ver abaixo) | os dois casos da matriz, 2 de 7 |

**Itens (d) e (e), com um substituto:** o SQL de `DataExportStoreJdbc` e `ConsentStoreJdbc` não foi mutado, porque os
dois arquivos não estão em `arquivos:`, e a licença de mutante do confronto só vale para eles. No lugar, um componente de
teste, só no clone, embrulhou as duas portas e trocou o dono do pedido pelo dono do dado. O (d) reprovou (B recebeu o
export de A) e o (e) também (B viu o consentimento de A). Isso prova que os casos mordem um vazamento, não a consulta
literal. Para a próxima ficha que pedir mutante fora do próprio escopo: declarar o arquivo ou pedir o substituto.

**Lacunas (nenhuma é desvio da ficha):**

- **Campo repetido é aceito, e o último vale:** `{"amount":"1","amount":"2","currency":"BRL"}` responde 200 com 2.00, e o
  mesmo com `currency` repetida. O `price` repetido na raiz também passa, então é o Jackson da aplicação inteira, não só
  o conversor. Nenhum teste fixa isso, num sentido ou no outro. Recusar é decisão a tomar antes das rotas de dinheiro.
- `"items":[null]` passa: nulo em lista é do DTO da rota (`List<@NotNull Money>`), a cobrar nas fichas que tiverem lista.
- Zeros à esquerda e o texto da mensagem do 400 seguem sem caso, como a expectativa declarou.
- O PIT não vê `shared.web`: o conversor só tem os testes e os mutantes acima.

**Rodados pelo loop principal em 2026-12-29 e 30:** `task cover` verde (1686 e 639 testes, cobertura atendida) e `task mutation:diff` com 17 de 17
mutantes mortos.
