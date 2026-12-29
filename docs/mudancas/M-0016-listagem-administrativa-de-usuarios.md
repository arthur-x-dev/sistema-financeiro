---
id: M-0016
titulo: Listar os usuários para o administrador, com filtro, ordem e páginas
origem: docs/fases/fase-1.md, seção «M-0016»; ADR-0001 (seções 2 e 4); ADR-0002 (item (c) da lista 4.2); ADR-0004
status: fechada
expectativa_commit: 44f73b8
ultimo_commit: 8f189f9
arquivos:
  - backend/src/main/java/com/fintrack/users/api/admin/**
  - backend/src/main/java/com/fintrack/users/application/admin/**
  - backend/src/main/java/com/fintrack/users/application/port/in/ListUsers*.java
  - backend/src/main/java/com/fintrack/users/application/port/out/UserDirectory.java
  - backend/src/main/java/com/fintrack/users/infrastructure/UserDirectoryJdbc.java
  - backend/src/main/java/com/fintrack/users/infrastructure/UsersConfig.java
  - backend/src/main/java/com/fintrack/security/SecurityConfig.java
  - backend/src/main/java/com/fintrack/shared/openapi/OpenApiConfig.java
  - backend/src/main/java/com/fintrack/shared/problem/ManipuladorDeProblemas.java   # 1º confronto: q que o Tomcat não decodifica
  - backend/src/main/resources/messages*.properties
  - docs/artifacts/api.yml
fora_do_escopo:
  - "Detalhe de um usuário (`/admin/users/{id}`), bloquear, desbloquear, mudar papel ou excluir outra conta: não há rota para isso no ADR-0001 seção 4."
  - "Filtro por papel ou por data, ordem por `status` e busca sem acento."
  - "Rate limit da listagem."
  - "`shared/**` fora do `OpenApiConfig` e do `ManipuladorDeProblemas` (paginação, ordem, erros, auditoria): usado como está."
  - "`sort=` vazio e a regra geral de U+0000 (M-0033)."
  - "Migration e índice novo, `backend/config/spotbugs/exclude.xml`, `backend/pom.xml`, `Taskfile.yml`, `tests/smoke/**`, `frontend/**`, `docs/fases/fase-1.md`, `TODO.md`."
testes:
  - backend/src/test/java/com/fintrack/security/RotasDeAdminWebTest.java
  - backend/src/test/java/com/fintrack/users/AdminUsersE2E.java
  - backend/src/test/java/com/fintrack/security/MatrizDeAutorizacao.java
  - backend/src/test/java/com/fintrack/security/MatrizDeAutorizacaoTest.java
  - backend/src/test/java/com/fintrack/security/MatrizDeAutorizacaoE2E.java
  - backend/src/test/java/com/fintrack/contract/OpenApiCompletudeIT.java
  - backend/src/test/java/com/fintrack/users/api/admin/ContaSemDadoPessoalNoTextoTest.java
artefatos:
  - docs/artifacts/api.yml
regras: [3, 5, 7]
---

## O quê
`GET /api/v1/admin/users` devolve, só a quem tem `ADMIN` no banco, a página de todas as contas (`id`, `email`,
`displayName`, `roles`, `status`, `createdAt`), com filtro por texto e por status e ordem em lista branca; `USER` recebe
403 `forbidden`, sem bearer é 401, e cada consulta atendida deixa uma linha na trilha sem dado pessoal.

## Por quê
O ADR-0001 (seção 4) e a fase 1 preveem a rota. É a primeira de administração: a cadeia de segurança termina em
`anyRequest().authenticated()` (`security/SecurityConfig.java`), então **hoje um `USER` passaria** em qualquer rota nova
sob `/api/v1/admin`, e a matriz nunca provou o item (c) do ADR-0002. A M-0004 entregou `Pagina` e `PedidoDePagina` sem
nenhum consumidor de produto.

## Como

### Segurança
Em `SecurityConfig`, antes do `anyRequest()`: `.requestMatchers("/api/v1/admin/**").hasRole("ADMIN")`, sem método HTTP.
Nada de `@PreAuthorize` nem `@EnableMethodSecurity`. O papel já é o do banco (M-0029): nada muda no filtro. O 403 sai do
`AcessoNegadoHandler` que já existe.

### Pedido
Parâmetros de consulta, todos opcionais:

| Parâmetro | Valores | Vazio |
|---|---|---|
| `page`, `size` | os de `PedidoDePagina` (0; 20, de 1 a 100) | padrão |
| `sort` | `createdAt`, `email`, `displayName`, com `asc` ou `desc`; sem pedido, `createdAt,asc` | o que `PedidoDePagina` já faz (padrão) |
| `q` | até 254 caracteres, sem U+0000; trecho do e-mail **ou** do nome, sem olhar a caixa | vazio ou só espaços: sem filtro |
| `status` | `ACTIVE`, `LOCKED`, `PENDING_DELETION` | sem filtro |

`q` e `status` juntos somam (E). `q` é texto, nunca padrão: `strpos(lower(campo), lower(?)) > 0` (com `email::text`), que
dispensa escape; a caixa é a do banco, como no `citext`, nunca `toLowerCase` em Java. Valor fora do contrato é 400
`validation` com `errors[].field` igual ao nome do parâmetro, sem eco do valor. O `q` não é aparado.

### Ordem
`ORDER BY` sai de constantes escolhidas pelo campo e pela direção, nunca do texto recebido; `email` e `displayName` por
`lower(...)`; **sempre** com `id asc` como desempate, nas duas direções. Total por `count(*)` próprio, com o mesmo filtro
(não `count(*) over()`); o `offset` é `long` (`PedidoDePagina.offset()`).

### Camadas
`users/api/admin` (controller e `AdminUserResponse`, com `toString()` só com o `id`) → `ListUsers` (porta de entrada) →
`users/application/admin/ListUsersService` → `UserDirectory` (porta de saída) → `UserDirectoryJdbc`. Porta nova, e não um
método em `UserStore`, que tem dublê escrito à mão em teste. A fiação vai no `UsersConfig`, com o stub do perfil
`openapi`. O controller não lê o banco nem a trilha.

### Trilha
Depois de ler e antes de responder, uma linha: `actor` = o administrador, `action` = `ADMIN_USERS_LISTED`,
`entityType` = `user`, `entityId` nulo, IP, `details` = `page`, `size`, `sort` (o efetivo, `campo,direção`), `status` (a
chave **só** se filtrou), `search` (booleano: houve `q`) e `results` (quantos saíram na página). Nunca o `q`, e-mail, nome
ou id de quem foi listado. Se a trilha falha, a resposta é 500 e a lista não sai. Pedido recusado (401, 403, 400) não
audita. Sem transação em volta das leituras.

### Consulta que o contêiner não decodifica (emenda do 1º confronto)
`?q=x%zz`, `?q=x%FF` ou o mesmo em qualquer parâmetro fazem o Tomcat lançar `InvalidParameterException`, com o valor na mensagem. O
`ManipuladorDeProblemas` a trata com o status dela (400) e o código `request-rejected` (regra C4 do ADR-0004: 4xx sem linha própria),
**sem log**. Vale para toda rota. Não é `validation`: a recusa é do pedido inteiro, e o campo não é confiável.

### Contrato
O controller declara 200, 400, 401 e 403 e o `bearer`, com `produces = "application/json"` no `@GetMapping` (sem ele
o contrato sai com `*/*` e sem esquema). O exemplo automático de 400 do `OpenApiConfig` aponta `email`,
que aqui não é parâmetro: para esta rota ele passa a apontar `size` com `validation.paginacao` (como já faz a
redefinição de senha com `token`). Não dá para escrever o exemplo no controller: o `SemMensagemSoltaTest` recusa texto em
português no código. Exemplo de 200 com e-mail `@exemplo.com`. Chaves `openapi.*` nos dois bundles. Os comentários do
`SecurityConfig` que dizem que «a matriz USER/ADMIN ainda não entrou» são atualizados.

### SpotBugs
Um `Map` de SQL prontos é acusado como `SQL_INJECTION_SPRING_JDBC`; um `switch` que devolve concatenações de constantes
passa. O `count(*)` pede `Objects.requireNonNull`.

## Decisões (recomendada → alternativa)

| # | Decisão | Recomendada | Alternativa |
|---|---|---|---|
| 1 | Campos | `id`, `email` inteiro, `displayName`, `roles`, `status`, `createdAt`. O e-mail inteiro é o que identifica a conta | E-mail mascarado (o filtro por e-mail perde o sentido); mais `deletedAt`, `locale`, `timezone` |
| 2 | Filtros | `q` (e-mail ou nome) e `status` | Só `q`; ou também `role` |
| 3 | Ordem | `createdAt`, `email`, `displayName`; padrão `createdAt,asc` (conta nova vai para o fim e não empurra as páginas); desempate `id asc` | Padrão `createdAt,desc` (mais novas primeiro, com repetição entre páginas) |
| 4 | `q` vazio ou em branco | Sem filtro | 400 `validation` |
| 5 | Contas `PENDING_DELETION` | Aparecem, com o `status`; o dado ainda está guardado durante a carência | Escondidas por padrão, só com `status=PENDING_DELETION` |
| 6 | Auditar a consulta | Sim, como em «Trilha»: é o único acesso de uma pessoa ao dado de todas | Não auditar (a produção cairia para 7 arquivos Java, sem serviço nem porta de saída) |
| 7 | Onde mora a regra do `ADMIN` | Na cadeia, no prefixo `/api/v1/admin/**` (vale para as rotas da Fase 3) | `@PreAuthorize` no controller |
| 8 | Rebaixado, bloqueado ou excluído com token válido | Já decidido pela M-0029: rebaixado é 403 no pedido seguinte; bloqueado ou em exclusão é 401 | Confiar na claim até expirar (desfaz a M-0029) |
| 9 | Tamanho | 9 arquivos Java (3 são interface ou `record` de poucas linhas; no `OpenApiConfig`, poucas linhas), acima dos «uns 6» | Cortar a trilha (decisão 6) |

Nenhuma muda ADR.

**Gate de 2026-12-29:** seguiram as nove recomendadas, sob o aval geral do Arthur para os gates.

## O que a ficha não cobre, e por quê
- **Sem instantâneo entre páginas:** é paginação por `offset`. Conta expurgada, ou que muda de status ou de nome no meio do
  percurso, pode fazer uma linha ser pulada ou vista de novo. O `count` e a página são duas consultas: podem divergir por
  um cadastro no meio. Cursor seria outro contrato (ADR-0001 seção 2).
- **Parâmetro repetido** (`q=a&q=b`, `status` duas vezes): fica o que o Spring fizer; sem caso.
- **Sem índice** para `lower(email)`, `lower(display_name)` e o trecho: varredura; a escala de hoje não pede migration.
- **Acento:** `jose` não acha `José`.
- **Caixa de letras fora do ASCII** segue o locale do banco do contêiner.
- **Rate limit:** não há; quem chama é um `ADMIN` autenticado, e cada chamada fica na trilha. A trilha cresce uma linha
  por página.
- **Log de acesso de proxy** com o `q` na URL: o repositório não tem proxy ainda (M-0021); o caso só vê o log da aplicação.
- **Mutação:** `com.fintrack.users` não está nos pacotes do `Taskfile.yml` nem do `pom.xml`: **o gate de mutação não vê**
  esta mudança. O único `*Test` novo cobre a cadeia; o resto é provado em E2E.

## Pronto quando
- [x] `RotasDeAdminWebTest` passa (`task test`; vermelho em `expectativa_commit`)
- [x] `AdminUsersE2E` e `MatrizDeAutorizacaoE2E` passam (`task test:e2e`)
- [x] `OpenApiCompletudeIT` passa (`task test:it`)
- [x] `docs/artifacts/api.yml` gerado por `task api:export` no mesmo commit, e `task api:check` verde
- [x] `task test`, `task lint` e `task cover` verdes, sem exclusão nova no SpotBugs
- [x] Casos da emenda: consulta que não decodifica em `AdminUsersE2E` (`task test:e2e`) e
  `ContaSemDadoPessoalNoTextoTest` (`task test`)

## Referência
Houve, num clone fora da árvore (descartada, não entra em commit): o vermelho é quase todo 404, e não mostra se a
semente, o gatilho da trilha e os valores esperados estão certos. Com ela, unidade (1149), IT (255), E2E (233) e `lint` ficaram verdes; o gate de cobertura não foi medido.
Ela achou o SpotBugs, o `SemMensagemSoltaTest` e o `produces` acima;
os mutantes «sem `id asc`» e «`displayName` sem `lower`» aplicados juntos nela derrubaram 4 e 2 casos.

## Confronto
_Preenchido pelo `qa-tester` depois do diff. Nunca por quem implementou._

**Mecânico** (`task confrontar`, repetido no confronto): CONFORME, 12 arquivos no escopo. Nenhum teste mudou desde
`44f73b8`.

**Suíte.** Pelo implementador, nesta árvore: `task cover` (1149 de unidade, 488 de IT/E2E, 0 falhas, cobertura
atingida), `task lint` e `task api:check` verdes. No confronto, num clone: `AdminUsersE2E` 50/50 como linha de base.

**Diff contra a ficha.** Faz o pedido e só o pedido em segurança, parâmetros, SQL, ordem, camadas, trilha e contrato,
com a exceção abaixo. `api.yml`: 189 linhas acrescentadas, nenhuma removida; o exemplo de 400 das outras rotas não mudou.

**Ataques** (sonda descartável no clone, por socket cru)
- **Autorização: resistiu.** 28 variações de caminho em `GET`, `HEAD`, `OPTIONS`, `TRACE` e `POST`: `USER` e anônimo sem
  nenhum 2xx, 5xx ou lista, e nenhuma linha na trilha. O `ADMIN` só chega pela rota exata e por `%61dmin`/`%75sers`.
  `OPTIONS` de preflight responde 200 sem dado.
- **Vazamento: FUROU.** `?q=Segredo%20da%20Silva%zz`, `?q=segredo.marca%FF` e o mesmo em outro parâmetro respondem 500,
  e o `ManipuladorDeProblemas` grava em ERROR o `InvalidParameterException` do Tomcat com o valor inteiro:
  `Parameter [q] with value [segredo.marca...] has been ignored`. O mascaramento só cobre e-mail completo; nome ou
  e-mail parcial saem por extenso. `q=%ED%A0%80`, `q=%zz` e `q=...%` também são 500. O corpo não ecoa o valor, `USER`
  recebe 403 sem log, e `/users/me?x=%zz` responde 200: esta é a primeira rota com parâmetro de consulta.
- **Falha do banco na consulta** (coluna renomeada): 500, sem `q` nem e-mail no corpo ou no log. `toString()` de
  `Query`, `User` e `AdminUserResponse` sem dado pessoal.
- **SQL:** filtro nulo e com texto, `lower` com acento no banco e `ORDER BY` só de constantes, como pedido.
- **Escolhas não fixadas:** nenhuma contraria a ficha. `status=active` e `status` só com espaços são 400 (a coluna
  «Vazio» não diz «em branco», como diz para `q`); `validation.busca` é chave livre; `q=a&q=b` vira o texto `a,b`;
  `status` repetido é 400. O teto de `q` conta unidades UTF-16, não caracteres.
- **`required` ausente** em `PaginaAdminUserResponse` e `Metadados`: **dívida, não DIVERGE**. A ficha manda usar
  `shared/paging` como está. Falta a linha no `TODO.md`.

**Mutantes** (12, um por vez, no clone)

| # | Mutante | Resultado |
|---|---|---|
| 1 | regra de `ADMIN` só no `GET` | morto (`RotasDeAdminWebTest`, 3 falhas) |
| 2 | `q` em branco filtra | morto (1) |
| 3 | sem teto de 254 | morto (1) |
| 4 | `status` desconhecido vira «sem filtro» | morto (2) |
| 5 | `or` no lugar do `and` entre `status` e `q` | morto (25) |
| 6 | sem `lower` no parâmetro do e-mail | morto (1) |
| 7 | desempate segue a direção em `createdAt,desc` | morto (1) |
| 8 | padrão `createdAt,desc` | morto (5) |
| 9 | `q` gravado em `details` | morto (2) |
| 10 | falha da trilha engolida | morto (1) |
| 11 | `AdminUserResponse` sem o `toString()` redigido | **sobreviveu** |
| 12 | `count(*)` com filtro diferente do da página | morto (6) |

A restauração do mutante 9 juntou duas linhas do `ListUsersService` **no clone** (só espaço em branco). Os mutantes 10
a 12 rodaram assim; o desvio só foi visto depois do 12, e o arquivo voltou ao sha256 de antes. A árvore principal não
foi tocada.

**Riscos e dívidas**
- O `toString()` só com o `id`, que a ficha exige, não tem caso (mutante 11); o de `Query` e o de `User` também não.
  Buraco da expectativa (`E`), não defeito do código.
- O 500 por codificação inválida nasce no `shared/problem`: qualquer rota futura com parâmetro de consulta repete.
- `com.fintrack.users` fora do gate de mutação, como a ficha já diz.

**Veredito: DIVERGE** — (1) `q` com codificação inválida grava nome ou trecho de e-mail no log da aplicação; (2) o mesmo
pedido é 500, e a ficha manda 400 para valor fora do contrato. Causa proposta **`E`** (a ficha não previu a consulta que
o contêiner não decodifica, e o caso do log só usa texto bem formado), a confirmar pelo Arthur.

**Caso vermelho pedido** (`AdminUsersE2E`, por socket cru, porque o cliente HTTP recodifica): como `ADMIN`,
`?q=Teste%20Segredo%zz`, `?q=test%FF` e `?q=%ED%A0%80` respondem 400, o log não contém `Segredo` e a trilha não ganha
linha. A decidir: `validation` com `errors[].field = q` ou `request-rejected`; e a correção no controller (dentro de
`arquivos:`) ou no `ManipuladorDeProblemas` (vale para todas as rotas, pede ampliar `arquivos:` e rever o
`fora_do_escopo`).

**Emenda (2026-12-29):** os casos estão na árvore (`AdminUsersE2E`, 5 novos, e `ContaSemDadoPessoalNoTextoTest`, 3).
No clone: 5 vermelhos sem o handler (500 e o valor no log), 55/55 com ele; os três mutantes de `toString()` mortos.

### Segundo confronto (2026-12-29): só o `parametroIlegivel`

**Mecânico:** CONFORME, 13 arquivos no escopo. **Suíte**, rodada no confronto, nesta árvore: `task cover` com 1152 de
unidade e 493 de IT/E2E, 0 falhas, cobertura atingida; `task lint` e `task api:check` verdes.

**Ataques** (sonda descartável no clone, em INFO salvo onde dito)
- `errorCode`: o Tomcat 11.0.30 só usa 400 e 413; `HttpStatus.valueOf` aceita os dois. Nenhuma rota de hoje chega ao
  413 por este handler: o multipart grande demais, ou com 200 partes, sai `content-too-large` pelo caminho do Spring, e o
  formulário grande não é lido (415, 405 ou ignorado).
- Consulta malformada com 1500 parâmetros, nome de parâmetro ilegível ou sem nome: 400 `request-rejected`. `HEAD`: 400.
  `Accept: application/xml`: 406 `not-acceptable`. Anônimo: 401. Nada com o valor no corpo ou no log.
- Outras rotas, públicas e protegidas, com `?x=...%zz`: não leem parâmetro e respondem como sem ele.
- ADR-0004: C1, C3, C4 e C7 atendidas; C2 e C6 sem efeito no 400; C5 não se aplica (nenhum código novo).

**Mutantes do handler** (5, no clone, `AdminUsersE2E`)

| # | Mutante | Resultado |
|---|---|---|
| H1 | loga a exceção em WARN | morto (5) |
| H2 | código `validation` | morto (5) |
| H3 | status 500 | morto (5) |
| H4 | 400 fixo no lugar do `errorCode` | sobreviveu: o 413 não é alcançável hoje |
| H5 | loga a exceção em DEBUG | **sobreviveu**: a suíte roda em INFO, e o perfil `dev` liga `com.fintrack` em DEBUG |

A restauração do H1 juntou duas linhas no clone; o sha256 acusou e foi corrigida antes do H2. A primeira rodada do H5
ficou na fila da trava, compilou depois da restauração e foi descartada; vale a repetição.

**Riscos e dívidas** (nada disto reprova)
- Nenhum caso impede um `LOG.debug` no handler (H5): o código atual não loga, mas o «sem log» só está provado em INFO.
- Um 413 que chegue a este handler (rota futura de formulário) sairia `request-rejected`, e o catálogo dá
  `content-too-large` ao 413. Acertar quando houver essa rota.
- Com `org.springframework.web` em DEBUG, o `DispatcherServlet` lê os parâmetros antes do handler: a resposta deixa de ser
  `ProblemDetail` e o valor vai ao log. Nenhum perfil liga isso, e nesse nível o Spring já grava a URL com `q`.
- Anteriores a esta ficha, achados no ataque, sem o valor no log: `PUT`/`DELETE` de formulário com `%zz`, mesmo anônimo,
  dá 500 fora do catálogo (filtro do Spring; cabe no item «`/error` fora do catálogo» do `TODO.md`); multipart truncado dá
  500 `internal` em vez de 400, inclusive em rota pública.
- Só esta rota lê parâmetro: mover o handler para o controller passaria nos casos.

**Veredito: CONFORME** — os dois itens do primeiro confronto estão resolvidos.
