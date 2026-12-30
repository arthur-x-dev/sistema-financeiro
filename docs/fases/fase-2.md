# Fase 2, backend — decomposição em fichas candidatas

- **Status:** **aprovada pelo Arthur em 2026-12-29**, com as onze decisões da seção 5 pela recomendada (D1 a D11), incluídas as
  notas de D1 e D2 no ADR-0001 e a de D3 no ADR-0002. Os ids começam na M-0046: M-0018 a M-0022 são do front, e a última do
  back é a M-0045.
- **Alcance:** só o backend de `accounts`, `transactions` e `categories`. As telas estão na seção 6.
- **Fontes:** [ADR-0001](../adr/0001-fintrack-stack-e-arquitetura.md) (seções 2, 3, 4 e 7; Q8, Q11, Q14),
  [ADR-0002](../adr/0002-estrategia-de-testes.md) (3.1, 4.1 a 4.5 e 5; M1, M2, M5),
  [ADR-0004](../adr/0004-catalogo-de-codigos-de-erro-do-problemdetail.md), [pedido](../references/pedido-fintrack.md),
  [security.md](../security.md), [armadilhas de rota e contrato](../references/armadilhas-de-rota-e-contrato.md), `TODO.md`, as
  fichas da Fase 1 e o código da branch `fase-2`. Nada foi executado: o que segue vem de leitura.

## 1. Objetivo e critério de pronto

**Objetivo:** a pessoa cadastra contas e cartões, lança, busca, edita e apaga transações, e o saldo acompanha. Há categorias
com regra e aprendizado, tags, transferências, parcelas, recorrências e comprovantes.

| # | Comando | Passa quando |
|---|---|---|
| C1 | `task test:e2e` | E2E 6 estendido: B não lê, não altera nem lista conta, transação, categoria, regra, recorrência ou anexo de A; `MatrizDeAutorizacaoE2E` completa |
| C2 | `task cover` | ≥ 95% de linhas e ≥ 85% de ramos em `shared.money` e `transactions.domain`; geral ≥ 85% e 75% |
| C3 | `task mutation` | ≥ 70%, com os módulos novos no alcance (D3) |
| C4 | `task test:it` | migrations e índices (B4, B5), corridas de saldo (B9), LGPD com as tabelas novas (B16), listagem em até 3 comandos SQL, sem contar os da autenticação (B18) |
| C5 | `task test` | propriedades de `Money`, parcelas, normalização e recorrência (4.1); ArchUnit com `failOnEmptyShould=true`; documentação conferida contra o código |
| C6 | `task smoke` | cadastro → login → conta → transação → saldo certo, contra o compose |
| C7 | `task api:check` e `task lint` | snapshot igual, sem quebra no `oasdiff`, 0 violação |
| C8 | CI | E0 a E3 verdes em cada PR |

### Regras que todo prompt desta fase leva

Todo prompt leva **o bloco inteiro** de [`subagent-checklist.md`](../references/subagent-checklist.md) e estas regras:

1. Teste é do `qa-tester`; ninguém altera teste para o diff passar.
2. Id de outro usuário **no caminho** é 404. Id inexistente ou alheio **no corpo ou no filtro** é 400 `validation` no campo,
   com a mesma mensagem nos dois casos. 403 só por falta de papel.
3. Dinheiro é `Money`: texto no JSON, nunca `double` (R7) e nunca somado entre moedas.
4. Saldo só muda por `UPDATE` relativo, na mesma transação do lançamento, com a ordem de trava da seção 4.5.
5. Todo SQL filtra por `user_id` e por `deleted_at is null`. Não há filtro automático (D1).
6. `transactions` usa `accounts`, `categories` e `users` por `application.port.in`. O caminho contrário é proibido (R5). Eles
   avisam `transactions` por evento em `domain.event`.
7. Tabela com dado de pessoa tem `user_id`. O módulo dono ouve `AccountPurging`, o evento que apaga a conta **de usuário**.
8. Rota nova leva, no mesmo commit: linha na matriz com o preparo dela, `api.yml` por `task api:export`, chaves nos dois
   bundles e a linha da tabela em `docs/security.md`.
9. A trilha recebe ação, id e nomes de campos. Nunca valor, descrição, nota ou nome de arquivo.
10. O tempo vem do `Clock`. Todo `@Scheduled` tem `@SchedulerLock`, e o cron fica desligado no perfil `test`.

## 2. O que já existe e o que falta

| Assunto | Estado no código | Efeito na fase |
|---|---|---|
| Persistência | Tudo é `JdbcTemplate`. Não há `@Entity`, repositório Spring Data nem MapStruct, e o ADR-0001 diz JPA e MapStruct | D1 |
| Exportação LGPD | `ColetorDeDadosJdbc` enumera as tabelas que têm coluna `user_id` | Tabela nova entra sozinha; `transaction_tags` e `attachments`, sem `user_id` no DER, ficariam **de fora em silêncio**: D2 |
| Exclusão LGPD | `AccountPurging` é síncrono, na transação do expurgo | Com FK entre módulos, `transactions` precisa apagar antes de `accounts` e `categories` |
| Privilégios | `fintrack_app` recebe DML por privilégio padrão do esquema | Migration nova não leva `GRANT` |
| PIT e JaCoCo | O PIT não vê `accounts`, `categories` nem `transactions` fora de `domain` | D3 |
| N+1 (B18) | O ADR-0002 mede pelo `Statistics` do Hibernate, que não vê `JdbcTemplate` | D3 |
| ArchUnit | `failOnEmptyShould=false`, a religar nesta fase | `budgets`, `integrations` e `reports` seguem vazios: exceção nomeada por módulo ainda não nascido |
| Multipart | Desligado desde a M-0041. O `TODO.md` prevê religá-lo na Fase 3 | O anexo antecipa isso para a M-0057 |
| Página, erro, texto, `Accept`, auditoria | Prontos em `shared` | Usar como estão |

## 3. Fichas candidatas, em ordem

**Tamanho,** pelo que os commits da Fase 1 mostraram em `backend/src/main`: P até 12 arquivos (M-0016), M até 30 (M-0006 e
M-0015, 28 cada). A M-0011 chegou a 53. Acima de 30, a ficha é cortada antes do gate.

**Dono:** o `qa-tester` escreve a ficha e os testes vermelhos, e outro `qa-tester` confronta. O `implementador` escreve o código
dentro de `arquivos:`. Na M-0058 o executor é o `docs-writer`. Antes da M-0046, o `tech-lead` registra as notas de D1 a D3.

**Em todas:** `backend/src/main/resources/messages*.properties` e, se houver rota, `docs/artifacts/api.yml` e `docs/security.md`
(ali, a linha da matriz é do `implementador`); se houver migration, `docs/artifacts/schema.yml` e `docs/artifacts/README.md`.
Abaixo, `java/` é `backend/src/main/java/com/fintrack/` e `db/` é `backend/src/main/resources/db/migration/`.

**Pronto, em toda ficha:** testes declarados verdes (vermelhos na expectativa), `task test`, `task cover`, `task lint` e
`task api:check` verdes, e `task confrontar -- M-NNNN` sem arquivo fora do escopo. Cada ficha acrescenta o que está em
«Pronto quando».

**Migrations reservadas** (a última aplicada é a V9):

| `V` | Ficha | Conteúdo |
|---|---|---|
| V10 | M-0047 | `institutions` (com a lista inicial), `accounts` |
| V11 | M-0048 | `categories` (com a lista inicial) |
| V12 | M-0049 | `transactions` |
| V13 | M-0051 | `category_rules` |
| V14 | M-0053 | `tags`, `transaction_tags` |
| V15 | M-0057 | `attachments` |
| V16 | M-0056 | `recurrences` e as colunas dela em `transactions` |

**A ordem de merge é a ordem do `V`.** Um banco que já aplicou a V11 recusa a V10 que chega depois. Se a ordem inverter, a ficha
ainda não mergeada troca de número. A V16 altera tabela existente, e com ela nasce o `MigracaoSobreDadosIT` (ADR-0002, 4.5).

---

### M-0046 — Dinheiro no kernel e preparo dos testes da fase

- **Objetivo:** criar `Money` e `CurrencyCode`, com a forma JSON, e deixar os testes de varredura prontos para rotas que
  precisam de um recurso existente.
- **`arquivos:`** `java/shared/money/**`, `java/shared/web/*Dinheiro*.java`, `backend/pom.xml` e `Taskfile.yml` (só o alcance do
  PIT). Sem rota e sem migration.
- **Comportamento:**
  - `Money(BigDecimal amount, CurrencyCode currency)`, guardado nas casas da moeda (BRL 2, JPY 0, KWD 3). Pode ser negativo: é
    saldo. Soma e subtração de moedas diferentes lançam exceção.
  - Entrada estrita: casa decimal a mais é recusada, nunca arredondada. O arredondamento `HALF_EVEN` é operação à parte.
  - `split(n)`, de 1 a 48: a soma é o total e a sobra vai na primeira parcela. R$ 100,00 em 3 dá 33,34, 33,33 e 33,33.
  - Moeda: código ISO 4217 em maiúsculas, exato, com casas decimais definidas. `brl` e `XXX` são recusados.
  - JSON: `{"amount": "10.00", "currency": "BRL"}`. Número no lugar do texto, expoente, espaço, sinal `+` e mais de 12 dígitos
    inteiros são 400 `validation` no campo. O teto deixa folga no `NUMERIC(19,4)`.
- **Testes:** `MoneyTest`, `MoneyPropriedadeTest` (jqwik, 4.1), `CurrencyCodeTest`, `DinheiroWebTest` (controller de
  `exemplo.fundacaohttp`). Preparo, sem vermelho próprio: preparo por linha na `MatrizDeAutorizacaoE2E`, com os itens (d) e (e)
  genéricos; o mesmo recurso prévio no `ExemplosDeErroReaisE2E`; `failOnEmptyShould=true`; `PitAlcanceTest` com os módulos novos.
- **Pronto quando:** `task mutation` mede `shared.money` com ≥ 70%; `task api:check` verde com o `api.yml` inalterado.
- **Depende de:** D3 e D4. **Paralelo:** não; ela evita que as seguintes disputem `pom.xml`, `Taskfile.yml` e matriz.
- **Riscos:** o locale turco da suíte quebra maiúscula sem `Locale.ROOT`; `split` de valor menor que `n` centavos gera
  parcela zero, e quem recusa é a M-0055.
- **Tamanho:** P.

### M-0047 — Instituições e contas

- **Objetivo:** listar instituições e criar, ver, listar, editar e excluir contas e cartões.
- **`arquivos:`** `java/accounts/**`, `db/V10__*.sql`.
- **Rotas (todas `USER`):** `GET /institutions`; `GET` e `POST /accounts`; `GET`, `PATCH` e `DELETE /accounts/{id}`.
- **Comportamento:**
  - Criar: `type` e `name` (1 a 100, regra do nome de exibição), `openingBalance` (`Money`, pode ser negativo) e, opcionais,
    `institutionId` e `numberLast4` (`^\d{4}$`: o número inteiro nunca entra).
  - `creditLimit`, `closingDay` e `dueDay` (1 a 31) só em `CREDIT_CARD`; em outro tipo, 400. O limite é positivo, na moeda da
    conta.
  - `balance` nasce igual a `openingBalance`. Cartão com fatura aberta tem saldo negativo.
  - `PATCH` exige `If-Match`, como o perfil. Não muda `type` nem moeda. `null` limpa só campo opcional. Mudar `openingBalance`
    desloca `balance` pela diferença, no próprio `UPDATE`.
  - Movimento de saldo **não** sobe `version`; editar os dados da conta, sim.
  - `DELETE` é lógico e publica, na mesma transação, o evento que `transactions` usará para recusar (D9). A segunda vez é 404.
  - Listas no formato `Pagina`. Contas: filtro `type`; ordem `name`, `createdAt`; padrão `name,asc`; desempate por `id`. Cada
    item traz `version`, para editar direto da lista.
  - Campo sem valor é omitido (`NON_NULL`) e entra em `OMITIVEIS` do `ContratoPublicadoTest`.
- **Testes:** `ContasE2E`, `InstituicoesE2E`, `ContasWebTest`, `ContaServiceTest`, `ContaNaPortaIT`, `ContaConcorrenteIT` (dois
  `PATCH` com a mesma versão: um 200 e um 409), `LgpdColetaIT` e `LgpdExpurgoIT` com `accounts`, `IndicesERestricoesIT`.
- **Pronto quando:** `POST /accounts` seguido de `GET /accounts/{id}` devolve o saldo informado, e B recebe 404 no id de A.
- **Depende de:** M-0046, D1, D2, D4, D7, D9 e D11. **Paralelo:** M-0048.
- **Riscos:** as colunas de conexão bancária ficam para a Fase 3 (D2); a V10 grava `ispb` nulo até alguém conferir na fonte
  oficial; é a maior das três primeiras, e o corte, se passar de 30 arquivos, é `GET /institutions` em ficha própria.
- **Tamanho:** M, no limite.

### M-0048 — Categorias

- **Objetivo:** oferecer as categorias do sistema e deixar a pessoa criar, renomear e excluir as dela.
- **`arquivos:`** `java/categories/**`, `db/V11__*.sql`. Publica em `application.port.in` a consulta que a M-0049 usará.
- **Rotas (todas `USER`):** `GET` e `POST /categories`; `PATCH` e `DELETE /categories/{id}`.
- **Comportamento:**
  - Categoria tem `name` (1 a 60), `kind` (`EXPENSE`, `INCOME`, `TRANSFER`) e `parentId` opcional. A resposta traz `system` e
    `version`.
  - Um nível só: o pai não pode ter pai, e o filho tem o `kind` dele. Fora disso, 400 no `parentId`.
  - A pessoa não cria `TRANSFER`: 400 no `kind`.
  - Nome repetido entre irmãos, sem olhar a caixa, é 409. Quem garante é índice único parcial com `NULLS NOT DISTINCT`, e a
    corrida também dá 409, nunca 500.
  - `PATCH` muda só o nome e exige `If-Match`. Categoria do sistema não se edita nem se exclui: 409, porque ela é visível, e o
    403 é só de papel.
  - `DELETE` é lógico. Com subcategoria viva é 409. Publica o evento que limpará transações e regras (D9).
  - `GET` no formato `Pagina`: as do sistema e as da pessoa; filtro `kind`; padrão `name,asc`; desempate por `id`.
- **Testes:** `CategoriasE2E`, `CategoriasWebTest`, `CategoriaServiceTest`, `CategoriaConcorrenteIT` (dois nomes iguais; filho
  criado enquanto o pai é excluído), `CategoriaNaPortaIT`, LGPD (as do sistema não saem no export nem no expurgo), índices.
- **Pronto quando:** uma conta nova lista as categorias da D11, e B não vê as de A.
- **Depende de:** M-0046 (só pelos testes de varredura), D1, D9 e D11. **Paralelo:** M-0047.
- **Riscos:** nome do sistema é dado, em pt-BR, e mora na migration: no código, o `SemMensagemSoltaTest` o reprova; mudar a
  lista depois é migration nova.
- **Tamanho:** M.

### M-0049 — Lançamento manual com saldo

- **Objetivo:** criar, ver, editar e apagar uma transação, com o saldo da conta sempre certo.
- **`arquivos:`** `java/transactions/**`, `java/accounts/application/**` e `java/accounts/infrastructure/**` (porta que move o
  saldo), `db/V12__*.sql`. A consulta de categoria já vem pronta da M-0048.
- **Rotas:** `POST /transactions`; `GET`, `PATCH` e `DELETE /transactions/{id}`.
- **Comportamento:**
  - Entrada: `accountId`, `amount` (`Money` > 0, na moeda da conta), `direction`, `bookedAt`, `description` e, opcionais,
    `merchantName`, `categoryId`, `notes` e `international`. `status`, `origin` e `categorySource` não se enviam (M5).
  - Nesta ficha `bookedAt` futuro é 400; a M-0055 o libera.
  - `CREDIT` soma e `DEBIT` subtrai, em qualquer tipo de conta. Editar valor, direção ou conta desfaz o efeito antigo e aplica
    o novo na mesma transação. Apagar desfaz.
  - `PATCH` exige `If-Match`. `null` limpa `merchantName`, `categoryId` e `notes`; nos demais é 400.
  - Ouve a exclusão de conta (recusa se houver transação viva) e de categoria (deixa sem categoria), conforme a D9.
- **Testes:** `TransacoesE2E`, `TransacoesWebTest`, `TransacaoServiceTest`, `SaldoPropriedadeTest`, `SaldoConcorrenteIT` (seção
  4.5), `TransacaoNaPortaIT`, `LgpdColetaIT` e `LgpdExpurgoIT` (ordem dos ouvintes), índices da tabela do ADR-0001.
- **Pronto quando:** depois de 20 lançamentos simultâneos na mesma conta, `balance` é igual à abertura mais a soma.
- **Depende de:** M-0047, M-0048, D7, D8 e D9. **Paralelo:** M-0051.
- **Riscos:** é a ficha mais delicada da fase; estouro do saldo é 409, nunca 500; duas pessoas no mesmo clique criam duas
  transações, porque não há chave de idempotência; a V12 deixa de fora `external_id` e `fingerprint` (Fase 3).
- **Tamanho:** M, no limite. Se passar, o corte é o `PATCH`.

### M-0050 — Busca e listagem de transações

- **Objetivo:** `GET /transactions`, com página, ordem e os filtros do ADR-0001, menos `tag` (M-0053).
- **`arquivos:`** `java/transactions/api/**`, `java/transactions/application/**`, `java/transactions/infrastructure/**`,
  `java/users/application/port/in/**` (só leitura do fuso, se `FindProfile` não bastar).
- **Comportamento:** `from` e `to` são dias, inclusivos, no fuso do usuário (D5). `minAmount` e `maxAmount` são texto decimal.
  `q` procura em descrição, estabelecimento e nota, por trecho literal, como na M-0016. Ordem por `bookedAt`, `amount` e
  `description`; padrão `bookedAt,desc`; desempate por `id`. Intervalo invertido é 400. Transações futuras aparecem.
- **Testes:** `TransacoesBuscaE2E` (cada filtro, os pares e as bordas do dia), `ConsultasPorListagemIT` (B18), `q` com `%`, `_`,
  `'`, U+0000 e `%zz`.
- **Pronto quando:** uma página de 50 com categoria usa até 3 comandos SQL, sem contar os da autenticação, e o mesmo número que uma
  página de 1 (nota do teto do B18, ADR-0002).
- **Depende de:** M-0049, D3 e D5. **Paralelo:** M-0051.
- **Riscos:** filtros opcionais num SQL de constantes: o SpotBugs acusa concatenação (M-0016); `offset` profundo é lento, e o
  teste de carga é da Fase 5.
- **Tamanho:** P.

### M-0051 — Regras de categoria e motor de categorização

- **Objetivo:** CRUD de regras e a porta `Categorizer`, que dá a categoria de um texto. Ainda ninguém a chama.
- **`arquivos:`** `java/categories/**`, `db/V13__*.sql`.
- **Rotas:** `GET` e `POST /category-rules`; `PATCH` e `DELETE /category-rules/{id}`.
- **Comportamento:** compara `EQUALS`, `CONTAINS` ou `STARTS_WITH` sobre texto normalizado (minúsculas, sem acento, espaços
  únicos), sem regex. Vence `USER` sobre `LEARNED`; depois a menor `priority`; depois o padrão mais longo; depois o `id`. Padrão
  que normaliza para vazio é 400. A categoria excluída leva junto as regras dela.
- **Testes:** `NormalizacaoPropriedadeTest`, `CategorizadorTest`, `RegrasE2E`, LGPD, índices.
- **Depende de:** M-0048 e D10. **Paralelo:** M-0049 e M-0050 (pacotes disjuntos).
- **Riscos:** normalizar depende de locale; `CONTAINS` com uma letra casa com tudo: mínimo de 3 caracteres.
- **Tamanho:** M.

### M-0052 — Categorização automática e aprendizado

- **Objetivo:** transação criada sem categoria recebe a da regra, e a correção da pessoa vira regra.
- **`arquivos:`** `java/transactions/**`, `java/categories/application/**`, `java/categories/infrastructure/**`.
- **Rota:** `PUT /transactions/{id}/category`, com `If-Match`.
- **Comportamento:** categoria enviada na criação é `USER` e não ensina. Só o `PUT` ensina, conforme a D10. A chamada é direta
  de `transactions` à porta de `categories`: se `categories` ouvisse um evento de `transactions`, haveria ciclo (R5).
- **Testes:** `AprendizadoE2E`, `AprendizadoConcorrenteIT` (duas correções do mesmo estabelecimento deixam uma regra),
  `CategorizacaoServiceTest`.
- **Pronto quando:** corrigir uma transação faz a próxima do mesmo estabelecimento nascer com a categoria corrigida.
- **Depende de:** M-0049 e M-0051. **Paralelo:** não.
- **Tamanho:** P.

### M-0053 — Tags

- **Objetivo:** marcar transações, filtrar por `tag` e listar as tags em uso.
- **`arquivos:`** `java/transactions/**`, `db/V14__*.sql`. **Rota:** `GET /tags`.
- **Comportamento:** `tags` é lista de textos na criação e no `PATCH`, onde substitui a lista inteira. Até 10 por transação, de
  1 a 40 caracteres, iguais sem olhar a caixa. A tag nasce no primeiro uso.
- **Testes:** `TagsE2E`, `TagConcorrenteIT` (a mesma tag nova em 20 pedidos: uma linha, nenhum 500), B18 com tags, LGPD das duas
  tabelas.
- **Depende de:** M-0050 e D2. **Paralelo:** não.
- **Riscos:** muda o pedido e a resposta de transação: não corre com outra ficha que os toque (M-0052, M-0055).
- **Tamanho:** P.

### M-0054 — Transferências entre contas próprias

- **Objetivo:** `POST /transfers` cria o par débito e crédito, que não conta como gasto.
- **`arquivos:`** `java/transactions/**`. Sem migration: `transfer_group_id` já está na V12.
- **Comportamento:** contas diferentes, da mesma pessoa e da mesma moeda (D4); senão, 400 no campo. As duas pernas têm a
  categoria de sistema `TRANSFER`. Apagar uma apaga as duas. No `PATCH` de uma perna só mudam `notes` e `tags`; o resto é 409, e
  o `PUT` de categoria também.
- **Testes:** `TransferenciasE2E`, `TransferenciaConcorrenteIT` (A→B e B→A ao mesmo tempo, sem deadlock), `SaldoPropriedadeTest`
  ampliado (a soma das duas contas não muda).
- **Depende de:** M-0052 e M-0053. **Paralelo:** M-0057.
- **Tamanho:** P.

### M-0055 — Parcelas e lançamento futuro

- **Objetivo:** `POST /transactions` aceita `installments` e data futura; um job efetiva o que venceu.
- **`arquivos:`** `java/transactions/**`, `backend/src/main/resources/application*.yml`.
- **Comportamento:** `installments` de 2 a 48 divide o total com `Money.split`, uma por mês no fuso da pessoa; dia 31 cai no
  último dia do mês. A resposta 201 é a primeira parcela, com `installmentGroupId`. Total menor que `n` unidades mínimas é 400.
  O estado vem da data (D8): futura é `PENDING` e fica fora do saldo; o job de hora em hora a efetiva e soma. Mudar a data no
  `PATCH` recalcula o estado. Cada parcela se edita e se apaga sozinha: a soma só é garantida na criação.
- **Testes:** `ParcelasPropriedadeTest`, `ParcelasE2E`, `EfetivacaoIT` (com `TestClock`), corrida entre o job e o `DELETE`, uma
  linha com falha que não trava as outras.
- **Pronto quando:** avançar o `TestClock` um mês e chamar o job muda o saldo por exatamente uma parcela.
- **Depende de:** M-0054 e D8. **Paralelo:** M-0057, com `application*.yml` a reconciliar.
- **Riscos:** o agendador tem uma thread só; conta de usuário em exclusão não pode ser efetivada.
- **Tamanho:** M.

### M-0056 — Recorrências

- **Objetivo:** cadastrar um lançamento que se repete, e um job que o cria no dia.
- **`arquivos:`** `java/transactions/**`, `db/V16__*.sql`, `backend/src/main/resources/application*.yml`.
- **Rotas:** `GET` e `POST /recurrences`; `PATCH` e `DELETE /recurrences/{id}`.
- **Comportamento:** semanal, mensal ou anual; primeira data de hoje em diante; fim opcional. No dia, no fuso da pessoa, o job
  cria a transação pela mesma porta do lançamento manual. Depois de uma parada, cria todas as ocorrências perdidas, cada uma com
  a sua data. Editar ou excluir não mexe no que já foi criado. A exclusão de conta conta recorrência viva como uso.
- **Testes:** `RecorrenciaPropriedadeTest`, `RecorrenciasE2E`, `GeracaoDeRecorrenciasIT` (dois jobs juntos criam uma só, por
  índice único da ocorrência), `MigracaoSobreDadosIT`, LGPD.
- **Depende de:** M-0055, D2 e D5. **Paralelo:** não recomendado.
- **Riscos:** o DER não guarda descrição, direção nem categoria da recorrência: sem elas o job não tem o que criar (D2).
- **Tamanho:** M.

### M-0057 — Comprovantes

- **Objetivo:** anexar, baixar, listar e apagar PDF, PNG e JPEG de uma transação.
- **`arquivos:`** `java/transactions/*/attachments/**`, `java/shared/problem/ManipuladorDeProblemas.java`, `db/V15__*.sql`,
  `backend/src/main/resources/application*.yml`, `docker-compose.yml`, `backend/Dockerfile`, `.env.example`, `README.md`.
- **Rotas:** `POST` e `GET /transactions/{id}/attachments`; `GET` e `DELETE /transactions/{id}/attachments/{attachmentId}`.
- **Comportamento:** porta `AttachmentStorage` (D6). O tipo sai dos bytes do arquivo, não do cabeçalho. O nome enviado só serve
  para exibir; o caminho no disco vem do id. O download sai com `Content-Disposition: attachment`. Acima do limite, 413;
  multipart quebrado, 400 `request-rejected`. O multipart volta **só na leitura da rota** (resolução tardia), para que corpo
  quebrado em rota pública não volte a dar 500.
- **Testes:** `AnexosE2E`, `MultipartIT` atualizado, bytes falsos, nome com `../`, `Accept: image/png` no download, disco cheio,
  `LgpdExpurgoIT` com o arquivo no disco, `ComposeEstaticoTest`.
- **Pronto quando:** `task smoke` envia e baixa um arquivo com o contêiner não-root.
- **Depende de:** M-0053 (pela ordem do `V`), D2 e D6. **Paralelo:** M-0054 ou M-0055. Entra na `main` antes da M-0056.
- **Riscos:** o volume precisa nascer com o dono certo na imagem distroless; disco e banco não têm transação comum: o expurgo
  apaga as linhas e depois os arquivos, e repetir não falha; `storageKey` cai na varredura de segredos do
  `PedidosSemSegredoNoTextoTest`, por ter «key» no nome.
- **Tamanho:** M.

### M-0058 — Documentação e fecho da fase

- **Objetivo:** `docs/security.md` e `README.md` explicam dinheiro, saldo, anexos e o alcance da LGPD; o `smoke` percorre o
  fluxo novo.
- **Executor:** `docs-writer`. **`arquivos:`** `README.md`, `docs/security.md`. O `smoke.sh` e o `security-secoes.sh` são do
  `qa-tester`, na expectativa.
- **Pronto quando:** `bash tests/docs/security-secoes.sh` passa dentro do `task test`, com os limites novos na tabela, e
  `task smoke` confere o saldo.
- **Depende de:** todas. **Tamanho:** P.

Ao fechar, o loop principal roda a suíte inteira, mostra a cobertura, lista o pendente e propõe a Fase 3. Isso não é ficha.

## 4. Ordem e paralelo

```mermaid
flowchart TD
  N["Notas em ADR (D1 a D3)"] --> M46["M-0046 Money e preparo"]
  M46 --> M47["M-0047 contas (V10)"]
  M46 --> M48["M-0048 categorias (V11)"]
  M47 --> M49["M-0049 lançamento e saldo (V12)"]
  M48 --> M49
  M48 --> M51["M-0051 regras e motor (V13)"]
  M49 --> M50["M-0050 busca"]
  M49 --> M52["M-0052 aprendizado"]
  M51 --> M52
  M50 --> M53["M-0053 tags (V14)"]
  M52 --> M54["M-0054 transferências"]
  M53 --> M54
  M54 --> M55["M-0055 parcelas"]
  M55 --> M56["M-0056 recorrências (V16)"]
  M53 --> M57["M-0057 comprovantes (V15)"]
  M56 --> M58["M-0058 docs"]
  M57 --> M58
```

### 4.1 Janelas

| Janela | Juntas | Por que não disputam código |
|---|---|---|
| J1 | M-0047 ∥ M-0048 | módulos diferentes |
| J2 | M-0051 ∥ M-0049, depois M-0051 ∥ M-0050 | a M-0051 só toca `categories`; as outras, `transactions`, `accounts` e a leitura do fuso em `users`. A M-0051 (V13) entra na `main` depois da M-0049 (V12) |
| J3 | M-0057 ∥ M-0054 ou M-0055 | subpacote `attachments`, com configuração própria. Com a M-0055, `application*.yml` se reconcilia no merge |

**Em série, sempre:** M-0049, M-0050, M-0052, M-0053, M-0054, M-0055 e M-0056 mexem nas mesmas classes de
transação. No máximo duas fichas por vez, cada uma em worktree próprio.

### 4.2 Pontos de disputa certos

| Arquivo | Como reconciliar |
|---|---|
| `docs/artifacts/api.yml` | nunca à mão: quem entra depois roda `task api:export` |
| `messages.properties` e `messages_pt_BR.properties` | cada ficha põe as chaves num bloco próprio (`openapi.contas.*`, `openapi.categorias.*`) |
| Número de migration | a tabela da seção 3; o merge segue a ordem do `V` |
| `MatrizDeAutorizacao` e `MatrizDeAutorizacaoE2E` | conflito textual; a M-0046 separa o preparo por linha para ele ser de uma linha só |
| `docs/security.md` | o `task test` compara a tabela com a matriz: **cada ficha com rota edita a tabela**; o texto corrido espera a M-0058 |
| `README.md` | o teste confere alvos, variáveis e caminhos; só a M-0057 e a M-0058 o tocam |
| `AcceptNaoAtendidoWebTest`, `ContratoPublicadoTest`, `LgpdColetaIT`, `LgpdExpurgoIT`, `IndicesERestricoesIT` | listas fechadas de rota, campo ou tabela: toda ficha acrescenta as suas |
| `docs/artifacts/schema.yml`, `docs/artifacts/README.md` | à mão; blocos por tabela |

### 4.3 Limites da máquina

- Uma suíte pesada por vez: `test:it`, `test:e2e`, `cover`, `mutation` e `smoke` esperam a da outra ficha.
- `task api:export` usa a porta fixa 18080: um worktree por vez.
- `task secrets` num worktree não examina nada e sai verde (dívida no `TODO.md`): varrer num clone antes do push.
- `task test` levou 68 e 77 s em 2026-12-29, contra o teto de 90 s. A fase acrescenta propriedades: medir a cada ficha.

### 4.4 Lições da Fase 1 que já moldam as fichas

| Lição | Caso concreto | O que muda aqui |
|---|---|---|
| Teste que varre todas as rotas reprova a rota nova | A M-0035 avisou: o `ExemplosDeErroReaisE2E` supõe que uma conta nova basta, e rota com pré-condição o reprova | A M-0046 cria o preparo por linha antes da primeira rota com `{id}` de recurso |
| Contrato promete com `required` | `Pagina` e `correlationId` saíam sem `required`; a M-0035 fechou a lista `OMITIVEIS` | Cada ficha diz, campo a campo, o que a resposta omite |
| Texto de entrada chega ao banco | U+0000 no nome dava 500, e surrogate virava `?` (M-0033). A regra cobre só o corpo JSON | `q`, `tag` e nome de arquivo não passam por ela: conferem por conta própria, como o `q` da M-0016 |
| Consulta malformada escapa do MVC | `?q=x%zz` dava 500 com o texto no log (M-0016) | O caso entra na M-0050 desde a expectativa |
| `Accept` se recusa antes do efeito | Com `application/xml`, o cadastro criava a conta e respondia 406 (M-0044) | Rota que grava entra na tabela do `AcceptNaoAtendidoWebTest`; o download declara `produces` com os tipos dele |
| Corrida se resolve no banco | Refresh, consentimento e exclusão só fecharam com trava de linha ou de transação (M-0008, M-0013, M-0015) | Seção 4.5 |
| Falha de um não trava a fila | Um `Error` parava todas as exportações (M-0014) | Jobs das M-0055 e M-0056: uma transação por item |
| FK sem índice custa caro | O expurgo levava 26 s por lote sem o índice em `parent_id` (M-0009) | Toda FK nova nasce com índice, porque o expurgo LGPD apaga o pai |

### 4.5 Concorrência e saldo

O saldo é o primeiro número que dois pedidos mudam ao mesmo tempo. Ler, somar em Java e gravar perde lançamento. A regra:

1. `UPDATE accounts SET balance = balance + ? WHERE id = ? AND user_id = ? AND deleted_at IS NULL`. Zero linhas: a conta não
   existe mais, e nada é gravado.
2. Ordem de trava única: primeiro as linhas de `transactions`, por `id`; depois as de `accounts`, por `id`. Vale para edição que
   troca de conta, para transferência e para o job.
3. Lançamento que não mexe no saldo também trava a conta, para não nascer numa conta que está sendo excluída.
4. Invariante, conferida por propriedade e sob corrida: `balance = opening_balance + créditos − débitos` das efetivadas vivas.

Casos do `SaldoConcorrenteIT`: 20 lançamentos na mesma conta; dois `PATCH` com a mesma versão; `PATCH` contra `DELETE`;
lançamento contra exclusão da conta; troca de conta cruzada. Cada um com 20 threads e 5 repetições (B9).

## 5. Decisões do Arthur

### 5.1 Pedem nota em ADR (o `tech-lead` escreve depois do aceite)

| # | Decisão | Recomendada | Alternativa | Trava |
|---|---|---|---|---|
| D1 | Persistência | Seguir com `JdbcTemplate` e mapeamento à mão, como toda a Fase 1. **Nota no ADR-0001**, seções 1 e 3: o pedido e o ADR dizem JPA e MapStruct, e o código nunca os usou | JPA e MapStruct nos módulos novos, como o pedido escreve: dois estilos no mesmo projeto; filtro de exclusão e versão automáticos | M-0047 em diante |
| D2 | Diferenças do DER | **Nota no ADR-0001**, seção 3: `user_id` em `transaction_tags` e `attachments`; `accounts.opening_balance`; em `recurrences`, direção, descrição, estabelecimento, categoria e fim; em `transactions`, a data da ocorrência. As colunas de conexão bancária, `external_id` e `fingerprint` chegam na Fase 3, com o uso delas | DER ao pé da letra: a LGPD exige consulta especial para as duas tabelas, a recorrência não tem o que lançar e a V10 cria colunas sem tabela de destino | M-0047, M-0049, M-0053, M-0056, M-0057 |
| D3 | Como medir os módulos novos | **Nota no ADR-0002**: o PIT alcança `accounts`, `categories` e `transactions` inteiros, fora `*Jdbc*` e `*Config`, como na M-0037; o B18 conta comandos SQL no `DataSource` do teste, sem Hibernate | PIT só em `transactions.domain`: casos de uso de saldo sem mutação. O B18 pelo Hibernate só existe se a D1 for JPA | M-0046, M-0050 |

### 5.2 Não pedem ADR

| # | Decisão | Recomendada | Alternativa | Trava |
|---|---|---|---|---|
| D4 | **(Q11)** Multi-moeda | Guardar a moeda e não converter. Toda transação usa a moeda da conta; compra no exterior entra em reais com `international`; transferência só entre contas da mesma moeda. Relatório consolida só BRL (Fase 4) | Valor original e convertido em cada transação: mais colunas e uma fonte de câmbio | M-0046, M-0047, M-0049, M-0054 |
| D5 | **(Q14)** Fuso | `America/Sao_Paulo` é o padrão, e vale o fuso do perfil: filtros por dia, parcelas e recorrências o usam. Mudar o perfil não move o que já foi gravado | Fuso fixo de São Paulo para todos | M-0050, M-0055, M-0056 |
| D6 | **(Q8)** Anexos | Porta `AttachmentStorage` com volume local, 10 MiB por arquivo e 5 por transação. A exportação leva a lista de anexos, não os bytes | MinIO: mais um serviço no compose, com ADR novo. Ou `bytea` no Postgres: sem volume, mas o banco e o backup crescem | M-0057 |
| D7 | Saldo | Mantido pelo sistema: abertura mais as efetivadas, mudado junto com o lançamento. Corrigir é editar a abertura. Dívida de cartão é saldo negativo | Saldo digitado, sem ligação com as transações: mais simples, e as duas telas divergem | M-0047, M-0049 |
| D8 | Data futura | O estado sai da data: futura fica pendente e fora do saldo até o dia. A parcela entra no saldo mês a mês | Tudo conta na hora: o cartão mostra a dívida inteira, e a conta-corrente mostra um saldo que ainda não existe | M-0049, M-0055 |
| D9 | Excluir o que está em uso | Conta com transação ou recorrência viva: 409. Categoria em uso: exclui, e as transações ficam sem categoria. Quem encerrou uma conta a mantém na lista até existir arquivamento | Excluir a conta com todas as transações: apaga histórico num clique. Ou recusar também a categoria: obriga a recategorizar uma a uma | M-0047, M-0048, M-0049 |
| D10 | Aprendizado | A primeira correção já cria a regra, por estabelecimento ou, sem ele, pela descrição inteira. Vale só para as próximas, e regra escrita pela pessoa vence a aprendida | Aprender só depois de repetir a correção, ou recategorizar também o passado | M-0051, M-0052 |
| D11 | Listas iniciais | **Categorias de gasto:** Alimentação, Mercado, Moradia, Transporte, Saúde, Educação, Lazer, Compras, Assinaturas, Impostos e taxas, Viagem, Outros gastos. **De receita:** Salário, Rendimentos, Reembolsos, Outras receitas. **De transferência:** Transferência. **Instituições:** Nubank, C6 Bank, Banco do Brasil, Itaú, Bradesco, Santander, Caixa, Inter | Outra lista. Instituição fora dela: a conta fica sem instituição, com o nome livre | M-0047, M-0048 |

**Decidido aqui, com veto do Arthur:** `version` vem em cada item de lista; id alheio no corpo é 400 e no caminho é 404;
transferência se apaga inteira e parcela, uma a uma; categoria do sistema não se edita; não há regra de categoria do sistema
nesta fase; a trilha registra criar, editar e excluir sem valores; um PR por ficha contra a `main`, como na Fase 1.

## 6. O que fica fora

| Item | Destino |
|---|---|
| Telas de contas, transações, categorias, recorrências e anexos; `fast-check` de dinheiro (F2) | Front da Fase 2, em decomposição própria, depois da M-0018 à M-0022. As telas de conta e lançamento manual podem partir da M-0050 |
| Playwright 4 (criar transação e vê-la no dashboard) | Fase 4, quando há dashboard |
| Conexão bancária, webhook, importação OFX e CSV, `external_id`, `fingerprint`, duplicata entre origens | Fase 3 |
| `TransactionCreated` no `outbox_events` | Fase 3, com o relay. Sem ele, a tabela só cresce |
| Orçamento, metas, alertas, relatórios, exportação CSV e PDF | Fase 4 |
| Carga da listagem com 100 mil linhas | Fase 5 |
| Conversão de moeda, arquivar conta, chave de idempotência, edição em massa, busca sem acento, antivírus em anexo | Sem fase: entram por pedido |
| Backup do volume de anexos | Q2 do ADR-0001 (hospedagem) |

Se o front já tiver o client gerado quando uma ficha daqui mudar o `api.yml`, ela também regenera o client e o lista em
`arquivos:`.

## 7. As três primeiras, prontas para `/expectativa`

Com as decisões da tabela aprovadas e as notas de D1 a D3 escritas, estas fichas não têm pergunta aberta. O comportamento está
na seção 3.

| Ordem | Ficha | Decisões que precisa | Primeiro vermelho |
|---|---|---|---|
| 1 | M-0046 | D3, D4 | `MoneyTest`: `100.00` BRL em 3 dá `33.34`, `33.33`, `33.33` |
| 2 | M-0047 | D1, D2, D4, D7, D9, D11 | `ContasE2E`: criar conta responde 201 com o saldo de abertura; hoje a rota é 404 |
| 2 (∥) | M-0048 | D1, D9, D11 | `CategoriasE2E`: conta nova lista as categorias do sistema; hoje a rota é 404 |

A M-0047 entra na `main` antes da M-0048, por causa do número da migration.
