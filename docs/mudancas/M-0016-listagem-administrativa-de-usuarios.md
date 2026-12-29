---
id: M-0016
titulo: Listar os usuários para o administrador, com filtro, ordem e páginas
origem: docs/fases/fase-1.md, seção «M-0016»; ADR-0001 (seções 2 e 4); ADR-0002 (item (c) da lista 4.2); ADR-0004
status: expectativa
expectativa_commit:
arquivos:
  - backend/src/main/java/com/fintrack/users/api/admin/**
  - backend/src/main/java/com/fintrack/users/application/admin/**
  - backend/src/main/java/com/fintrack/users/application/port/in/ListUsers*.java
  - backend/src/main/java/com/fintrack/users/application/port/out/UserDirectory.java
  - backend/src/main/java/com/fintrack/users/infrastructure/UserDirectoryJdbc.java
  - backend/src/main/java/com/fintrack/users/infrastructure/UsersConfig.java
  - backend/src/main/java/com/fintrack/security/SecurityConfig.java
  - backend/src/main/java/com/fintrack/shared/openapi/OpenApiConfig.java
  - backend/src/main/resources/messages*.properties
  - docs/artifacts/api.yml
fora_do_escopo:
  - "Detalhe de um usuário (`/admin/users/{id}`), bloquear, desbloquear, mudar papel ou excluir outra conta: não há rota para isso no ADR-0001 seção 4."
  - "Filtro por papel ou por data, ordem por `status` e busca sem acento."
  - "Rate limit da listagem."
  - "`shared/**` fora do `OpenApiConfig` (paginação, ordem, erros, auditoria): usado como está."
  - "`sort=` vazio e a regra geral de U+0000 (M-0033)."
  - "Migration e índice novo, `backend/config/spotbugs/exclude.xml`, `backend/pom.xml`, `Taskfile.yml`, `tests/smoke/**`, `frontend/**`, `docs/fases/fase-1.md`, `TODO.md`."
testes:
  - backend/src/test/java/com/fintrack/security/RotasDeAdminWebTest.java
  - backend/src/test/java/com/fintrack/users/AdminUsersE2E.java
  - backend/src/test/java/com/fintrack/security/MatrizDeAutorizacao.java
  - backend/src/test/java/com/fintrack/security/MatrizDeAutorizacaoTest.java
  - backend/src/test/java/com/fintrack/security/MatrizDeAutorizacaoE2E.java
  - backend/src/test/java/com/fintrack/contract/OpenApiCompletudeIT.java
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
- [ ] `RotasDeAdminWebTest` passa (`task test`; vermelho em `expectativa_commit`)
- [ ] `AdminUsersE2E` e `MatrizDeAutorizacaoE2E` passam (`task test:e2e`)
- [ ] `OpenApiCompletudeIT` passa (`task test:it`)
- [ ] `docs/artifacts/api.yml` gerado por `task api:export` no mesmo commit, e `task api:check` verde
- [ ] `task test`, `task lint` e `task cover` verdes, sem exclusão nova no SpotBugs

## Referência
Houve, num clone fora da árvore (descartada, não entra em commit): o vermelho é quase todo 404, e não mostra se a
semente, o gatilho da trilha e os valores esperados estão certos. Com ela, unidade (1149), IT (255), E2E (233) e `lint` ficaram verdes; o gate de cobertura não foi medido.
Ela achou o SpotBugs, o `SemMensagemSoltaTest` e o `produces` acima;
os mutantes «sem `id asc`» e «`displayName` sem `lower`» aplicados juntos nela derrubaram 4 e 2 casos.

## Confronto
_Preenchido pelo `qa-tester` depois do diff. Nunca por quem implementou._
