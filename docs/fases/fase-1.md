# Fase 1 — decomposição em fichas candidatas

- **Status:** proposta do `tech-lead` (2026-12-20), **aprovada pelo Arthur em 2026-12-20**: a decomposição e as
  decisões D1 a D13 como recomendadas (seção 4), sem veto às quatro decisões dentro do ADR-0001. Nenhuma ficha foi criada em
  `docs/mudancas/`; os ids M-0004 em diante são provisórios (o `qa-tester` numera ao criar cada ficha).
- **Fontes:** [ADR-0001](../adr/0001-fintrack-stack-e-arquitetura.md) (seções 2, 3, 4 e 7; perguntas Q6, Q7, Q10),
  [ADR-0002](../adr/0002-estrategia-de-testes.md) (tabelas 3.1 e 3.2, listas 4.2 a 4.4, seção 5, mudanças M3 a M6 e M12),
  [pedido original](../references/pedido-fintrack.md) e as fichas fechadas M-0001, M-0002 e M-0003.
- **Por que este arquivo mora aqui:** o repositório não tinha lugar definido para a decomposição de fases (o
  `tech-lead.md` diz «`docs/*.md` de decisão e de decomposição», sem pasta). Este é o primeiro arquivo de `docs/fases/`.

## 1. Objetivo e critério de pronto da Fase 1

**Objetivo (ADR-0001, seção 7, linha «1»):** `auth` + `users` — cadastro, login, refresh com rotação e detecção de
reuso, logout, reset de senha, rate limit, LGPD (consentimento, exportação, exclusão); ao fim, o esqueleto do
`/frontend` com as telas de login, cadastro e recuperação.

**Critério de pronto da fase** (cada linha é um comando que se roda na raiz, com o Docker de pé):

| # | Comando | Passa quando | Fonte |
|---|---|---|---|
| C1 | `task test:e2e` | os fluxos E2E 1 (cadastro → login → refresh → logout), 2 (reuso de refresh revogado) e 6 (A não acessa B) estão verdes, junto com a `MatrizDeAutorizacaoE2E` completa (itens a–e da lista 4.2) | ADR-0001 §7; ADR-0002 B12, B14 |
| C2 | `task cover` | ≥ 95% de linhas e ≥ 85% de ramos em cada pacote `com.fintrack.auth*` (o gate PACKAGE, hoje vazio, passa a morder) e o geral ≥ 85%/75% | ADR-0001 §7; ADR-0002 §5 |
| C3 | `task mutation` | ≥ 70% de mutantes mortos em `com.fintrack.auth` | ADR-0001 §7; ADR-0002 B17 |
| C4 | `task test:it` | `Lgpd*IT` (B16), concorrência do refresh (B9), Redis fora (B10, só a parte de Redis), persistência (B4) e migrations (B5) verdes | ADR-0002 3.1 |
| C5 | `task test` | `I18nCompletudeTest` (B20) e ArchUnit R1–R12 verdes com os pacotes de `auth` e `users` povoados | ADR-0002 B3, B20 |
| C6 | `task smoke` | o `smoke.sh` faz cadastro → login contra o compose | ADR-0002 S1 («a partir da Fase 1») |
| C7 | `task test:web` | Vitest verde, cobertura ≥ 80%/70% no front e ≥ 90% em `features/auth` e `shared/lib` | ADR-0001 §7; ADR-0002 F1, F8 |
| C8 | `task lint` | Checkstyle, SpotBugs, `tsc --noEmit` e ESLint (com `eslint-plugin-boundaries`) com 0 erro | ADR-0002 F3, S5 |
| C9 | `task api:check` | snapshot do OpenAPI igual, `oasdiff` sem quebra e client do front regenerado sem diff | ADR-0002 B7, F4 |
| C10 | `task test:web:e2e` | cenários Playwright 1, 2, 3 e 8 nos 3 navegadores, axe sem violação AA e `seguranca.spec.ts` (F7, sem a parte de CSP) | ADR-0002 F5–F7, E4 — **depende da decisão D11** |
| C11 | CI | E0–E3 verdes no PR (e E4 se D11 = sim) | ADR-0002 §9 |

Ao fechar a fase, o loop principal roda a suíte inteira, mostra o relatório de cobertura, lista o pendente e propõe a
Fase 2 (pedido, «FORMA DE TRABALHO», item 3). Isso não é ficha.

### Regras que todo prompt desta fase leva

Todo prompt de `/expectativa`, implementação e `/confrontar` da Fase 1 leva **o bloco inteiro** de
[`docs/references/subagent-checklist.md`](../references/subagent-checklist.md) e, acima dele, estas regras da fase
(ADR-0001 §7, coluna «Regras»), porque o hook pega padrão, não escopo de dono nem intenção:

1. Checklist 5 (teste é do `qa-tester`) e 7 (segredo nunca em literal; sessão em cookie httpOnly).
2. Recurso de outro usuário responde **404**, nunca 403; 403 só para papel insuficiente.
3. Nenhum token em `localStorage`/`sessionStorage`; access token só no corpo da resposta e na memória do front;
   refresh só no cookie `fintrack_rt` (`HttpOnly; Secure; SameSite=Strict; Path=/api/v1/auth`).
4. `auth` → `users` só por `users.application.port.in` e `users.domain.event`; `users` nunca depende de `auth` (R4, R5).
   `com.fintrack.security` (fora dos 9 módulos) só monta a cadeia de filtros e consome `auth.application.port.in`.
5. O tempo vem do `Clock` (R9); todo `@Scheduled` tem `@SchedulerLock` (R11) e é testado por chamada direta com `TestClock`.
6. Migration nova recebe o número reservado na tabela da seção 2; migration aplicada não se edita (`task db:check`).
7. Rota nova = linha na `MatrizDeAutorizacao` + fixture (do `qa-tester`) + `task api:export` no mesmo commit
   (`docs/artifacts/api.yml`); tabela nova = `docs/artifacts/schema.yml` no mesmo commit.
8. Mensagem ao usuário só por chave de `messages*.properties` (B20); nada de texto solto em controller.
9. Testes de `auth`, matriz e LGPD **nunca** vão para quarentena (ADR-0002 §8.4).

## 2. Fichas candidatas, em ordem

**Tamanho:** P ≈ até 6 arquivos de produção e 8 de teste; M ≈ até 15 e 15; G passa disso e deve ser cortada antes do
gate (lição da M-0001: 45 de produção e 56 de expectativa não cabem numa sessão). Todas as fichas abaixo são P ou M.

**Dono, em toda ficha:** `qa-tester` escreve a ficha e os testes vermelhos; `implementador` escreve o código dentro
de `arquivos:`; `qa-tester` confronta. A M-0017 tem o `docs-writer` como executor. As fichas do front (M-0018 a
M-0022) têm como executor o agente que a decisão D10 (Q10) definir.

**Migrations reservadas** (evita duas fichas disputando o mesmo `V<n>`):

| `V` | Ficha | Tabelas |
|---|---|---|
| V2 | M-0005 | `audit_log` |
| V3 | M-0006 | `users` (com `citext`), `consents` |
| V4 | M-0007 | `refresh_tokens` |
| V5 | M-0011 | `password_reset_tokens` |
| V6 | M-0009 | `revoked_access_tokens` (M3), configuração do ShedLock já existe na V1 |
| V7 | M-0009 | índice em `refresh_tokens.parent_id` (o expurgo depende dele) |
| V8 | M-0013 | `consents`: índice único do consentimento vigente |
| V9 | M-0014 | `data_exports` (tabela fora do DER; ver D9) |

Nenhuma migration da Fase 1 altera tabela existente; se alguma passar a alterar, nasce o `MigracaoSobreDadosIT` (4.5).

---

### M-0004 — Fundação HTTP do kernel: erro, validação, cabeçalhos, i18n e paginação

- **Objetivo:** dar a toda rota da Fase 1 o contrato transversal do ADR-0001 §2 antes do primeiro controller:
  `ProblemDetail` global (`validation` 400 com `errors[]`, `not-found`, `conflict` 409 de lock otimista, `forbidden`,
  `rate-limited` com `Retry-After`), campo desconhecido → 400 (M5), `Cache-Control: no-store` em `/api/v1` (M6),
  cabeçalhos de segurança, CORS por env (lista vazia por padrão), `messages*.properties` com `I18nCompletudeTest` (B20),
  `UserId` e a resposta paginada com `sort` em lista branca. Corrige de passagem a dívida do `task api:export` sem
  `pipefail` (usado por toda ficha seguinte).
- **`arquivos:`** `backend/src/main/java/com/fintrack/shared/{web,problem,paging,i18n}/**`,
  `backend/src/main/java/com/fintrack/shared/UserId.java`, `backend/src/main/java/com/fintrack/security/**`,
  `backend/src/main/resources/messages*.properties`, `backend/src/main/resources/application*.yml`, `Taskfile.yml`.
- **Testes previstos:** fatia `@WebMvcTest` com controller de teste (não entra no `HandlerMapping` da aplicação nem na
  matriz), `I18nCompletudeTest`, cabeçalhos e CORS em `*IT`.
- **Depende de:** nenhuma.
- **Paralelo:** com M-0005, só em worktree separado; as duas tocam `Taskfile.yml` e `application*.yml` (conflito textual
  previsível). Recomendo série: as duas são pequenas.
- **Riscos / em aberto:** testar o contrato sem controller de produto exige controller de teste fora de `com.fintrack`
  (como `exemplo.plantadas`); CORS em dev depende de D12 (ADR-0003).
- **Tamanho:** M.

### M-0005 — Trilha de auditoria (`audit_log`) com papel sem UPDATE/DELETE

- **Objetivo:** criar `audit_log` (V2) e a porta `shared.audit` que grava ação, entidade, `correlationId`, IP como
  HMAC e `details` mascarado; o papel da aplicação não tem `UPDATE`/`DELETE` nessa tabela (ADR-0001 §3). A M-0015 depende
  dela para provar que a exclusão LGPD preserva a trilha sem dado pessoal (B16).
- **`arquivos:`** `backend/src/main/resources/db/migration/V2__*.sql`, `backend/src/main/java/com/fintrack/shared/audit/**`,
  `backend/src/main/resources/application*.yml`, `docker-compose.yml`, `docker/postgres/**` (script de criação do papel),
  `.env.example`, `Taskfile.yml` (o `task up` gera a senha nova), `docs/artifacts/schema.yml`.
- **Depende de:** nenhuma (usa o correlation-id da Fase 0). **Decisão D5 antes da expectativa.**
- **Paralelo:** ver M-0004.
- **Riscos / em aberto:** dois papéis no Postgres mudam o compose, o `Containers` do `testsupport` e o CI; nome da
  variável nova entra em `segredos.sem_literal_em_lugar_nenhum` do `hooks/config.json` (loop principal, `causa: M-0005 D`).
- **Tamanho:** M.

### M-0024 — Catálogo de códigos de erro: 405, 406, 413, 415 e o resto dos 4xx *(aprovada pelo Arthur em 2026-12-20, ADR-0004 aceito)*

> **Proposta do `tech-lead`, ainda não aprovada.** Nasce da causa `M-0004 D` e depende do
> [ADR-0004](../adr/0004-catalogo-de-codigos-de-erro-do-problemdetail.md) aceito. O id é o próximo livre (M-0005 a
> M-0022 estão reservados nesta decomposição; a M-0023 foi o cache do Maven). Se o Arthur preferir embutir na M-0006
> (pergunta P4 do ADR), esta seção sai e o escopo abaixo entra lá.

- **Objetivo:** aplicar o catálogo do ADR-0004 ao advice da M-0004: 405 `method-not-allowed` com `Allow`, 406
  `not-acceptable` com corpo `problem+json`, 413 `content-too-large`, 415 `unsupported-media-type` com `Accept`, cabeçalho,
  cookie ou parte de multipart ausentes como 400 `validation` com `errors[].field`, todo outro 4xx como `request-rejected` e
  todo 5xx como `internal`, sempre com o status original; `validation` nunca sem `errors[]`.
- **Dono:** `qa-tester` escreve a ficha e os testes vermelhos; `implementador` escreve o código dentro de `arquivos:`;
  `qa-tester` confronta.
- **`arquivos:`** `backend/src/main/java/com/fintrack/shared/problem/**`, `backend/src/main/resources/messages*.properties`.
  Nada em `security/**`, `application*.yml` ou `docs/artifacts/api.yml` (sem rota de produto, o snapshot não muda).
- **Testes que mudam (do `qa-tester`, no commit da expectativa):**
  - `backend/src/test/java/com/fintrack/shared/I18nCompletude.java`: `CODIGOS` passa de 9 para os 14 do ADR-0004 §2.
  - `backend/src/test/java/com/fintrack/shared/I18nCompletudeMordeTest.java`: confere se algum caso depende da contagem
    de nove; o laço sobre `CODIGOS` acompanha sozinho.
  - `backend/src/test/java/com/fintrack/shared/web/ContratoDeErroWebTest.java`: os casos de 405 e 415 passam do prefixo
    `urn:fintrack:problem:` para `problema(405, "method-not-allowed", …)` + `Allow` e `problema(415,
    "unsupported-media-type", …)` + `Accept`; casos novos para 406 (`Accept: application/xml`), 413, cabeçalho ausente,
    `request-rejected` (por exemplo, `ResponseStatusException` 410 lançada pelo controller de teste) e 5xx diferente de
    500 mantendo o status.
  - `backend/src/test/java/exemplo/fundacaohttp/ControladorDeContrato.java`: rotas de teste para os casos novos
    (cabeçalho obrigatório, `ResponseStatusException`, `MaxUploadSizeExceededException`).
  - `backend/src/test/java/com/fintrack/testsupport/ProblemaMatchers.java` (opcional, decisão do `qa-tester`): `validation`
    exige `errors[]` não vazio (regra C3) em todo uso do matcher.
- **Regras que o prompt de cada fase desta ficha leva**, além do bloco inteiro de
  [`docs/references/subagent-checklist.md`](../references/subagent-checklist.md) (em especial os itens 3, 5 e 9):
  1. Código de erro só do catálogo do ADR-0004 §2; nenhum `[a-z-]+` livre em `ManipuladorDeProblemas`.
  2. Texto ao usuário só por chave de `messages*.properties`, as mesmas chaves nos dois bundles (regra 8 desta fase).
  3. Os cabeçalhos que o Spring já põe em `ex.getHeaders()` (`Allow`, `Accept`, `Accept-Patch`) não se perdem.
  4. Os testes da M-0004 que já passam continuam passando sem alteração, salvo os casos de 405 e 415 que esta ficha
     endurece de propósito (alteração do `qa-tester`, no commit da expectativa, nunca do `implementador`).
  5. O `/error` (conector do Tomcat, exceção em filtro) fica fora: a ficha mede o que ele devolve hoje e registra em
     «Buraco declarado» (pergunta P3 do ADR-0004).
- **Pronto quando** (cada linha é comando que se roda na raiz):
  1. `task test` verde, com os casos novos e endurecidos de `ContratoDeErroWebTest` e o `I18nCompletudeTest` com 14
     códigos, todos vermelhos no commit da expectativa.
  2. `task api:check` verde, com `docs/artifacts/api.yml` inalterado.
  3. `task lint` verde.
  4. `task confrontar -- M-0024` sem arquivo fora de `arquivos:`, e `git diff <expectativa_commit> -- backend/src/test`
     vazio no diff da implementação.
- **Depende de:** M-0004 (fechada) e ADR-0004 aceito.
- **Paralelo:** com a M-0005, no mesmo diretório ou em worktree: os escopos são disjuntos (a M-0005 não toca
  `shared/problem/**` nem `messages*.properties`). Precisa fechar antes da M-0006, que acrescenta chaves aos mesmos bundles.
- **Riscos / em aberto:** se o Spring Boot 4.2 não escrever `ProblemDetail` em `problem+json` quando o `Accept` pede só
  `application/xml`, o caso do 406 fica vermelho por motivo de framework: a ficha para e relata (regra C7 do ADR-0004),
  em vez de afrouxar o teste.
- **Tamanho:** P (2 a 3 arquivos de produção, 4 a 5 de teste).

### M-0006 — Cadastro de usuário com consentimento

- **Objetivo:** `POST /api/v1/auth/register` (público) cria o usuário (V3: `users`, `consents`) com senha Argon2id
  (m=19 MiB, t=2, p=1), grava os consentimentos `TERMS` e `DATA_PROCESSING` com a versão da política, publica
  `UserRegistered` e audita. O primeiro controller de produto: nascem `OpenApiCompletudeIT` e as primeiras linhas
  `PUBLICO` da matriz. O gate PACKAGE do JaCoCo em `auth` passa a morder aqui (dívida do `TODO.md`).
- **Desenho dentro do ADR-0001 (decidido aqui, o Arthur pode vetar):** a tabela `users`, inclusive `password_hash`, é do
  módulo `users`; o hash fica atrás de uma porta de saída de `users` com adaptador Argon2 em `users.infrastructure`.
  `auth.api` expõe a rota e chama `users.application.port.in`. Isso mantém `users` sem dependência de `auth`.
- **`arquivos:`** `backend/src/main/java/com/fintrack/{auth,users}/**`, `backend/src/main/resources/db/migration/V3__*.sql`,
  `backend/src/main/resources/messages*.properties`, `backend/pom.xml` (BouncyCastle, exigido pelo
  `Argon2PasswordEncoder` que o ADR-0001 já nomeia), `backend/src/main/java/com/fintrack/security/**`,
  `docs/artifacts/{api,schema}.yml`.
- **Depende de:** M-0004, M-0005 e M-0024. **Decisões D1, D2 e D3 antes da expectativa.**
  O esquema de erro do OpenAPI que nasce aqui segue o ADR-0004 §4 (`type` com `pattern`, sem `enum`; cada operação
  documenta só os erros da lógica dela).
- **Paralelo:** não (todas as seguintes dependem dela).
- **Riscos / em aberto:** `CREATE EXTENSION citext` exige privilégio de dono do banco (confirmar com o papel da D5);
  calibrar o Argon2 para ~250 ms não pode deixar `task test` acima de 90 s (perfil `test` com parâmetros mínimos
  permitidos pelo OWASP, decidido na ficha); concorrência de dois cadastros iguais (UK parcial) entra como B9.
- **Tamanho:** M.

### M-0007 — Login, access token ES256 e a primeira rota protegida

> **Cortada no gate (Arthur, 2026-12-22):** a M-0007 fica com o login e a emissão do token (V4, chave no `task up`,
> smoke cadastro → login). A validação do bearer e `GET /users/me` vão para a **M-0029**, abaixo. O texto original segue
> como registro.

- **Objetivo:** `POST /auth/login` devolve o access token JWT ES256 (`kid`, claims `sub`, `roles`, `jti`, `iat`,
  `exp`) no corpo e o refresh opaco (hash SHA-256 em `refresh_tokens`, V4) no cookie `fintrack_rt`; a cadeia de
  segurança valida o bearer; `GET /api/v1/users/me` é a primeira rota `USER`. Prova os casos de JWT adulterado da 4.2
  (com o `JwtForge`), usuário `LOCKED`/excluído → 401 e a anti-enumeração (o hash roda quando o e-mail não existe).
  O `task up` passa a gerar a chave EC no `.env`; o `smoke.sh` ganha cadastro → login (S1).
- **`arquivos:`** `backend/src/main/java/com/fintrack/{auth,users,security}/**`, `backend/src/main/resources/db/migration/V4__*.sql`,
  `backend/src/main/resources/{application*.yml,messages*.properties}`, `backend/pom.xml`
  (`spring-boot-starter-oauth2-resource-server`), `Taskfile.yml`, `.env.example`, `docker-compose.yml`,
  `docs/artifacts/{api,schema}.yml`.
- **Depende de:** M-0006. **Decisão D7 (TTLs) antes da expectativa.**
- **Paralelo:** não.
- **Riscos / em aberto:** checar «usuário `LOCKED` ou excluído» por requisição custa uma leitura por PK (recomendo
  aceitar e medir na Fase 5); formato da chave no env (PEM PKCS#8 em base64) fixado na ficha; rotação de `kid` fica fora
  (uma chave ativa na Fase 1). É a ficha mais próxima de G: se a expectativa passar de 15 arquivos de produção, cortar
  `GET /users/me` + smoke para uma ficha própria.
- **Tamanho:** M (limite).

### M-0029 — Validação do bearer e a primeira rota `USER` *(corte da M-0007, aprovado pelo Arthur em 2026-12-22)*

- **Objetivo:** a cadeia de segurança valida o JWT ES256 (mesma chave, `Clock`) por porta em `auth.application.port.in`;
  `GET /api/v1/users/me` é a primeira rota `USER`; usuário bloqueado ou excluído → 401, com uma leitura por requisição; os
  casos de JWT adulterado da 4.2 (`JwtForge`); linha `USER` na matriz, itens (a) e (b); regra ArchUnit de
  `com.fintrack.security`; passo `/users/me` no smoke.
- **Depende de:** M-0007. **Dependem dela:** M-0009, M-0012, M-0013 e M-0016 (precisam de rota autenticada).
- **Tamanho:** M.

### M-0008 — Refresh com rotação e detecção de reuso

- **Objetivo:** `POST /auth/refresh` lê o cookie, marca o token usado, emite o próximo da mesma família; reuso revoga a
  família inteira e responde 401 `token-reused`. Dois refresh concorrentes com o mesmo token: nunca dois 200 (M4, B9).
  E2E 2 verde.
- **`arquivos:`** `backend/src/main/java/com/fintrack/auth/**`, `backend/src/main/resources/messages*.properties`,
  `docs/artifacts/api.yml`.
- **Depende de:** M-0007.
- **Paralelo:** sim, com **M-0010**, **M-0013** e **M-0016** (nenhuma migration, nenhum arquivo de produção em comum;
  só `api.yml`, que é gerado e se regenera no merge, e a matriz/`messages`, com conflito textual).
- **Riscos / em aberto:** a corrida tem de ser resolvida no banco (`UPDATE … WHERE used_at IS NULL` ou lock de linha),
  não em memória.
- **Tamanho:** P.

### M-0009 — Logout e revogação do access token com reserva no Postgres

- **Objetivo:** `POST /auth/logout` revoga a família do refresh, apaga o cookie e grava o `jti` no Redis **e** em
  `revoked_access_tokens` (V6); com o Redis fora a verificação consulta o Postgres, com os dois fora 503 (M3, B10 com
  Toxiproxy). Liga o ShedLock de verdade (`@EnableSchedulerLock`, `LockProvider` JDBC) com o job de limpeza dos `jti`
  vencidos. E2E 1 verde.
- **`arquivos:`** `backend/src/main/java/com/fintrack/{auth,security}/**`, `backend/src/main/java/com/fintrack/shared/scheduling/**`,
  `backend/src/main/resources/db/migration/V6__*.sql`, `backend/src/main/resources/application*.yml`,
  `docs/artifacts/{api,schema}.yml`.
- **Depende de:** M-0008 e M-0029.
- **Paralelo:** com **M-0010** (se ela não estiver no mesmo trecho de `application*.yml`), **M-0013** e **M-0016**.
- **Riscos / em aberto:** primeiro `@Scheduled` do produto (R11 deixa de passar no vácuo); o Toxiproxy do Redis exige
  `Containers` novo no `testsupport` (lado do `qa-tester`).
- **Tamanho:** M.

### M-0010 — Rate limit e bloqueio progressivo

- **Objetivo:** Bucket4j com Redis (Lettuce) no login (por IP e por e-mail) e no cadastro; 429 `rate-limited` com
  `Retry-After`; bloqueio progressivo por e-mail; com o Redis fora, balde em memória por instância + métrica (M3).
  Repete a verificação de compatibilidade do `bucket4j_jdk17-lettuce` com o Boot 4.2 (a M-0001 só resolveu metadados).
- **`arquivos:`** `backend/src/main/java/com/fintrack/auth/{infrastructure/ratelimit,application}/**`,
  `backend/src/main/resources/application*.yml`, `backend/pom.xml`, `backend/src/main/resources/messages*.properties`.
- **Depende de:** M-0007. **Decisão D6 (números do bloqueio) antes da expectativa.** Entra **antes da M-0008** (gate da
  M-0007, 2026-12-22): até ela, o login não tem limite de tentativas.
- **Paralelo:** com **M-0008**, **M-0009** (atenção a `application*.yml`), **M-0013**, **M-0016**.
- **Riscos / em aberto:** o teste por IP roda em contexto próprio com limites de produção (4.2); IP atrás de proxy
  depende de Q2 (só `remoteAddr` até lá).
- **Tamanho:** M.

### M-0011 — Esqueci minha senha e reset

- **Objetivo:** `POST /auth/password/forgot` sempre 202 com corpo igual (existindo ou não o e-mail), com rate limit;
  token de uso único com 30 min (V5, hash); e-mail pelo Mailpit; `POST /auth/password/reset` troca a senha e revoga
  todas as famílias de refresh. **Fecha o fluxo de auth** (marco da A4 para o front começar).
- **Desenho (decidido aqui, o Arthur pode vetar):** o e-mail sai pela porta `notifications.application.port.in.NotificationSender`
  num `notifications` mínimo (só e-mail SMTP, sem tabela, sem regra), que a Fase 4 amplia. Alternativa rejeitada:
  adaptador SMTP dentro de `auth`, que a Fase 4 teria de mover.
- **`arquivos:`** `backend/src/main/java/com/fintrack/{auth,users,notifications}/**`, `backend/src/main/resources/db/migration/V6__*.sql`,
  `backend/src/main/resources/{application*.yml,messages*.properties,templates/email/**}`, `docs/artifacts/{api,schema}.yml`.
- **Depende de:** M-0008 (revogação de família), M-0010 (limite no `forgot`). **Decisão D8.**
- **Paralelo:** não dentro do backend; ela é o portão do front.
- **Riscos / em aberto:** o Mailpit no Testcontainers entra em `Imagens`/`Containers` e no `ImagensSincronizadasTest`
  (lado do `qa-tester`); texto do e-mail em pt-BR por chave.
- **Tamanho:** M.

### M-0012 — Perfil e troca de senha

- **Objetivo:** `PATCH /users/me` (nome, `locale`, `timezone` IANA válido) com lock otimista (409) e mass assignment
  barrado (M5: `roles`, `status`, `id`, `version` → 400); `PUT /users/me/password` confere a senha atual e revoga as
  outras sessões.
- **`arquivos:`** `backend/src/main/java/com/fintrack/users/**`, `backend/src/main/java/com/fintrack/auth/application/**`
  (consumo do evento de troca de senha), `backend/src/main/resources/messages*.properties`, `docs/artifacts/api.yml`.
- **Depende de:** M-0008 e M-0029. **Decisão D8.**
- **Paralelo:** com **M-0013**, **M-0014**, **M-0016** e com a trilha do front (M-0018 em diante).
- **Tamanho:** P.

### M-0013 — Consentimentos LGPD

- **Objetivo:** `GET`/`POST /users/me/consents` e `DELETE /users/me/consents/{purpose}`; revogação grava `revoked_at`
  e publica evento (o `BANK_SHARING` só terá consumidor na Fase 3).
- **`arquivos:`** `backend/src/main/java/com/fintrack/users/{api,application,domain}/consent*/**` (ou o subpacote que a
  ficha fixar), `backend/src/main/resources/messages*.properties`, `docs/artifacts/api.yml`.
- **Depende de:** M-0029.
- **Paralelo:** com **M-0008**, **M-0009**, **M-0010**, **M-0012**, **M-0016**.
- **Tamanho:** P.

### M-0014 — Exportação dos dados do usuário (LGPD)

- **Objetivo:** `POST /users/me/data-exports` (202) e `GET /users/me/data-exports/{id}`; um job com ShedLock monta o
  JSON com **toda** tabela que tem `user_id`, enumerada de `information_schema` (B16). Primeiro recurso com id: os
  itens (d) e (e) da matriz e o E2E 6 ganham o primeiro caso real (B em export de A → 404).
- **`arquivos:`** `backend/src/main/java/com/fintrack/users/**`, `backend/src/main/resources/db/migration/V9__*.sql`,
  `backend/src/main/resources/messages*.properties`, `docs/artifacts/{api,schema}.yml`.
- **Depende de:** M-0009 (ShedLock ligado). **Decisão D9.**
- **Paralelo:** com **M-0012**, **M-0013**, **M-0016** e a trilha do front.
- **Riscos / em aberto:** `data_exports` não está no DER do ADR-0001 (ver D9); o export não pode levar `password_hash`
  nem hashes de token.
- **Tamanho:** M.

### M-0015 — Exclusão da conta (LGPD)

- **Objetivo:** `DELETE /users/me` (202) põe o usuário em `PENDING_DELETION` com `deleted_at`, revoga todas as sessões;
  depois da carência (D4), um job com ShedLock apaga em ordem explícita todas as tabelas com `user_id` e as chaves do
  Redis, e deixa o `audit_log` sem dado pessoal (B16, com `TestClock`).
- **`arquivos:`** `backend/src/main/java/com/fintrack/{users,auth}/**`, `backend/src/main/java/com/fintrack/shared/audit/**`,
  `backend/src/main/resources/messages*.properties`, `docs/artifacts/api.yml`.
- **Depende de:** M-0005, M-0009, M-0014 (reusa a enumeração de tabelas). **Decisão D4.**
- **Paralelo:** com **M-0012**, **M-0016** e a trilha do front.
- **Riscos / em aberto:** a UK parcial de e-mail (`WHERE deleted_at IS NULL`) deixa a pessoa se recadastrar durante a
  carência; a ficha diz se isso é desejado.
- **Tamanho:** M.

### M-0016 — Listagem administrativa de usuários

- **Objetivo:** `GET /api/v1/admin/users` (`ADMIN`), paginado, com filtro e `sort` em lista branca; `USER` → 403
  `forbidden` (item (c) da matriz).
- **`arquivos:`** `backend/src/main/java/com/fintrack/users/{api,application}/admin/**` (subpacote fixado na ficha),
  `docs/artifacts/api.yml`.
- **Depende de:** M-0029 (e a atribuição de `ADMIN` da M-0006, D1).
- **Paralelo:** com **M-0008** a **M-0015** e a trilha do front.
- **Tamanho:** P.

### M-0017 — Documentação do backend da Fase 1

- **Objetivo:** `README.md` (cadastro e login em 5 minutos via `task up`, alvos novos) e `docs/security.md` (tokens,
  cookie, rotação e reuso, rate limit, política com Redis fora, matriz de autorização, LGPD e retenção).
- **Executor:** `docs-writer`. **`arquivos:`** `README.md`, `docs/security.md`.
- **Testes previstos:** `tests/docs/security-secoes.sh` (do `qa-tester`): as seções obrigatórias existem e todo alvo
  `task` citado existe no `Taskfile.yml`.
- **Depende de:** M-0015, M-0016.
- **Paralelo:** com a trilha do front.
- **Tamanho:** P.

### M-0018 — Esqueleto do frontend

- **Objetivo:** `frontend/` com React 19, TypeScript `strict` + `noUncheckedIndexedAccess`, Vite, pnpm, React Router,
  TanStack Query, Tailwind + shadcn/ui, react-i18next, ESLint (typescript-eslint, `jsx-a11y`, `react-hooks`,
  `eslint-plugin-boundaries`, `no-only-tests`), Prettier, Husky + lint-staged, Vitest + RTL + MSW (com `TZ=Asia/Kathmandu`),
  client gerado de `docs/artifacts/api.yml` (`openapi-typescript` + `openapi-fetch`). Nascem `task test:web`,
  `task test:web:filtro` e `task web:api`; `lint`, `build`, `check` e `api:check` passam a cobrir o front; CI E0/E1.
  Inclui `formatMoney`/datas em `shared/lib` com F8 (o ADR-0002 os põe no «fim da 1»).
- **`arquivos:`** `frontend/**` (menos os testes), `Taskfile.yml`, `.github/workflows/ci.yml`, `.gitignore`.
  Ajustes de `.claude/**` pelo loop principal (`causa: M-0018 D`): `fronteira.ativa: true`, ramo `frontend/src/*` do
  `auto-test-runner.sh`, escopo do agente do front (D10).
- **Depende de:** M-0011 (fluxo de auth fechado, decisão A4). **Decisões D10 e D12.**
- **Paralelo:** com **M-0012** a **M-0017** (pastas disjuntas). **Efeito colateral:** depois que ela entrar, toda ficha
  de backend que mudar `api.yml` também regenera `frontend/src/shared/api/**` (`task web:api`) e precisa listá-lo em
  `artefatos:`/`arquivos:`; senão o `api:check` quebra.
- **Tamanho:** M.

### M-0019 — Sessão no frontend

- **Objetivo:** access token só em memória; interceptor que, no 401, faz **uma** chamada de refresh com fila para as
  concorrentes e repete a original; refresh falho → logout e `/login`; refresh serializado entre abas com Web Locks e
  logout propagado por `BroadcastChannel` (M4); `ProtectedRoute` e controle de UI por papel.
- **`arquivos:`** `frontend/src/features/auth/{api,hooks}/**`, `frontend/src/app/**`, `frontend/src/shared/lib/**`.
- **Depende de:** M-0018.
- **Paralelo:** com o backend restante (M-0012 a M-0017).
- **Tamanho:** M.

### M-0020 — Telas de login, cadastro e recuperação de senha

- **Objetivo:** as 3 telas do pedido (mais a de reset pelo link do e-mail) com React Hook Form + Zod, i18n pt-BR,
  estados de loading/erro, foco visível e navegação por teclado; erros do `ProblemDetail` mapeados aos campos.
- **`arquivos:`** `frontend/src/features/auth/{components,pages,schemas}/**`, `frontend/src/shared/ui/**`,
  `frontend/src/locales/**`.
- **Depende de:** M-0019.
- **Paralelo:** com o backend restante.
- **Tamanho:** M.

### M-0021 — SPA no compose e Playwright: cenários 1 e 8 com axe

- **Objetivo:** a SPA servida no compose (forma decidida no ADR-0003, D12); `docker-compose.e2e.yml` com TTL curto e
  limites de IP altos (M12); Playwright nos 3 navegadores; cenário 1 (cadastro → login → logout, também em `Pixel 7`),
  cenário 8 (sem sessão não entra em rota protegida) e `a11y.spec.ts` (F6); `task test:web:e2e`; job E4 no CI.
- **`arquivos:`** `frontend/{Dockerfile,nginx/**}` (ou o que o ADR-0003 fixar), `docker-compose.yml`,
  `docker-compose.e2e.yml`, `Taskfile.yml`, `.github/workflows/ci.yml`,
  `backend/src/main/resources/application*.yml` (regra 20 do ADR-0003: `X-Forwarded-For` só do proxy interno).
- **Depende de:** M-0020, M-0009, M-0010; **ADR-0003 aceito** (em 2026-12-20); **D11 = sim**.
- **Paralelo:** com M-0017, se ainda aberta.
- **Riscos / em aberto:** imagem nova entra no `task scan`/`image:test`; o E4 obrigatório na proteção da `main` é
  configuração do Arthur no GitHub (P4).
- **Tamanho:** M.

### M-0022 — Playwright: refresh transparente, refresh inválido e segurança no navegador

- **Objetivo:** cenário 2 (access token expira e o refresh é transparente), cenário 3 (refresh inválido leva ao
  login) e `seguranca.spec.ts` (F7): nenhum token em storage, atributos do `fintrack_rt`, logout entre abas, duas abas
  renovando sem derrubar a sessão. A CSP fica para a Fase 5.
- **`arquivos:`** nenhum arquivo de produção previsto (é cobertura); se um teste ficar vermelho por defeito do front,
  a ficha lista `frontend/src/features/auth/**`.
- **Depende de:** M-0021.
- **Paralelo:** não há outra ficha aberta nesse ponto.
- **Tamanho:** P.

## 3. Grafo de dependência

```mermaid
flowchart TD
  M04["M-0004 fundação HTTP"] --> M06
  M05["M-0005 audit_log (V2)"] --> M06
  M04 --> M24["M-0024 catálogo de erros (ADR-0004)"]
  M24 --> M06
  M06["M-0006 cadastro (V3)"] --> M07["M-0007 login + JWT (V4)"]
  M07 --> M29["M-0029 bearer + /users/me"]
  M07 --> M10["M-0010 rate limit"]
  M10 --> M08["M-0008 refresh + reuso"]
  M29 --> M09
  M29 --> M12
  M29 --> M13["M-0013 consentimentos"]
  M29 --> M16["M-0016 admin"]
  M08 --> M09["M-0009 logout + revogação (V6)"]
  M08 --> M11["M-0011 forgot/reset (V5)"]
  M10 --> M11
  M08 --> M12["M-0012 perfil + senha"]
  M09 --> M14["M-0014 exportação (V9)"]
  M14 --> M15["M-0015 exclusão"]
  M05 --> M15
  M15 --> M17["M-0017 docs"]
  M16 --> M17
  M11 -->|"A4: fluxo de auth fechado"| M18["M-0018 esqueleto front"]
  M18 --> M19["M-0019 sessão no front"] --> M20["M-0020 telas de auth"] --> M21["M-0021 compose + Playwright 1, 8"]
  M09 --> M21
  M10 --> M21
  M21 --> M22["M-0022 Playwright 2, 3 + F7"]
```

**Janelas de paralelismo** (pastas e migrations disjuntas; conflito só em arquivo gerado ou textual):

| Janela | Abre depois de | Fichas que podem correr juntas | Conflito previsível |
|---|---|---|---|
| J1 | — | M-0004 ∥ M-0005 | `Taskfile.yml`, `application*.yml` (recomendo série) |
| J1b | M-0004 fechada e ADR-0004 aceito | M-0024 ∥ M-0005 | nenhum: escopos disjuntos (`shared/problem/**` e bundles × migration, `shared/audit/**`, compose) |
| J2 | M-0029 | M-0010 → M-0008 → M-0009 ∥ M-0013 ∥ M-0016 | `api.yml` (regenerar), `MatrizDeAutorizacao`, `messages*.properties`, `pom.xml` (M-0010) |
| J3 | M-0011 | trilha back (M-0012, M-0014 → M-0015, M-0016, M-0017) ∥ trilha front (M-0018 → M-0019 → M-0020) | `api.yml` + client gerado do front (ver M-0018) |

**Condição para qualquer par paralelo:** os globs da seção 2 são aproximados e vários se sobrepõem
(`auth/**` na M-0008 e na M-0010; `users/**` na M-0012 e na M-0014). Para duas fichas correrem juntas, cada uma fixa
na expectativa **subpacotes disjuntos** (por exemplo, `auth.*.refresh` × `auth.*.ratelimit`, `users.*.profile` ×
`users.*.dataexport`), e os `arquivos:` delas não podem ter um caminho de produção em comum. Arquivos gerados
(`api.yml`, client do front) e listas de teste (`MatrizDeAutorizacao`, `messages*.properties`) se reconciliam no merge.
Se um par não conseguir separar os subpacotes, ele roda em série.

**Recomendação:** o paralelismo que compensa é a **J3, um implementador no backend e outro no front**, que é também a
resposta da Q10 (D10). Na J2 o ganho é pequeno (fichas P) e o custo de reconciliar `api.yml`, matriz e `messages` em cada
merge é certo; sigo em série ali, salvo se o Arthur quiser medir o paralelismo numa janela barata antes da J3 (nesse caso,
M-0013 ∥ M-0016, as duas P e sem migration).

**Como o paralelismo funciona com o loop de hoje** (achados ao ler `.claude/hooks/check_escopo_lib.py` e o `TODO.md`):

- Com duas fichas `em-execucao` no **mesmo** diretório, o hook de escopo libera a **união** dos `arquivos:` das duas: o
  implementador de uma pode escrever no escopo da outra sem ser barrado. E, como o backend é um módulo Maven só, código
  pela metade de uma ficha quebra a compilação do `task test` da outra.
- Por isso, paralelo só em **`git worktree` com branch própria por ficha**: em cada worktree só a própria ficha está
  `em-execucao` (o hook volta a ser exato), a janela `expectativa_commit..HEAD` do `task confrontar` não recebe commit
  alheio (nem `--desde` é preciso) e o caso ainda aberto no kit («engole a expectativa da ficha seguinte») não aparece.
- `task api:export` sobe a aplicação na porta fixa 18080: dois worktrees não podem rodá-lo ao mesmo tempo.
- Em série no mesmo diretório, se o `qa-tester` adiantar a expectativa da ficha seguinte, o confronto da atual usa
  `--ate <sha>` (dívida do kit registrada no `TODO.md`).

## 4. Decisões que precisam do Arthur antes das fichas

**Aprovadas em 2026-12-20 pelo Arthur, todas como recomendadas.** A D12 vira o ADR-0003.

| # | Pergunta | Bloqueia | Recomendação | ADR novo? |
|---|---|---|---|---|
| D1 | (Q6) Cadastro aberto, por convite ou desligado? E como nasce o primeiro `ADMIN`? | M-0006 | `FINTRACK_SIGNUP_MODE` = `OPEN` (dev/test) ou `FIRST_USER_ONLY` (padrão em `prod`): o primeiro cadastro vira `ADMIN` e o cadastro se fecha sozinho. Dois cadastros simultâneos com o banco vazio não podem gerar dois `ADMIN` (caso B9). Sem convite na v1 | não (responde Q6 dentro do ADR-0001) |
| D2 | Cadastro com e-mail já usado: 409 `conflict` (revela que o e-mail existe) ou 202 uniforme? | M-0006 | 409, com rate limit no cadastro e o risco declarado em `docs/security.md`. O 202 uniforme exige verificação de e-mail antes do login, fluxo que o pedido não pede | não |
| D3 | O cadastro exige consentimento explícito de `TERMS` e `DATA_PROCESSING`, com a versão da política vinda de configuração? | M-0006 | Sim; sem os dois, 400 `validation` | não |
| D4 | (Q7) Carência da exclusão e retenção | M-0015 | 30 dias de carência; `audit_log` 5 anos (o expurgo da trilha fica fora da Fase 1); sem endpoint de «desistir da exclusão» na v1 | não |
| D5 | «Papel da aplicação sem `UPDATE`/`DELETE` em `audit_log`» (ADR-0001 §3): dois papéis no Postgres (dono para o Flyway, papel restrito para a aplicação) ou um *trigger* que recusa a alteração? | M-0005 | Dois papéis, como o ADR escreve: `spring.flyway.user` separado, script de criação do papel no compose, uma senha nova gerada pelo `task up` | só se escolher o *trigger* (diverge do texto do ADR-0001: ADR novo que supera aquela linha) |
| D6 | Números do rate limit e do bloqueio progressivo | M-0010 | Login: 5 falhas por e-mail → 1 min de bloqueio, dobrando até 15 min, zera no login certo; 30/min por IP. Cadastro: 10/h por IP. `forgot`: 3/h por e-mail e 10/h por IP. O bloqueio vive no Redis com TTL; `users.status = LOCKED` fica para bloqueio administrativo | não |
| D7 | TTL do access token e do refresh | M-0007 | Access 15 min; refresh 14 dias renovado a cada rotação, com teto absoluto de 30 dias por família | não |
| D8 | Reset de senha e troca de senha revogam sessões? | M-0011, M-0012 | Reset revoga todas as famílias de refresh; troca de senha revoga todas menos a atual. Access tokens já emitidos expiram sozinhos (≤ 15 min) | não |
| D9 | Exportação LGPD: tabela `data_exports` (fora do DER) com o JSON no Postgres (`jsonb`), expiração de 7 dias e gerada por job com ShedLock, sem RabbitMQ? | M-0014 | Sim. Volume de um usuário é pequeno; o storage de arquivos só se decide na Q8 (Fase 2). A tabela entra em `schema.yml` | não (o DER é «no mínimo»; a `revoked_access_tokens` entrou do mesmo jeito) |
| D10 | (Q10) Um implementador para back e front, ou dois agentes? | M-0018 | Dois: `implementador` (backend) e um agente do front com escopo `frontend/**` menos os testes. É o que torna a J3 paralela | não (meta-trabalho de `.claude/**`, do loop principal) |
| D11 | Playwright (E4, cenários 1, 2, 3 e 8, axe, F7) entra no fim da Fase 1 ou no começo da Fase 2? O ADR-0001 §7 só pede `task test:web`; o ADR-0002 (que prevalece) põe F6, F7 e o E4 «a partir do fim da Fase 1» | M-0021, M-0022 | Na Fase 1: as telas de auth são onde o F7 (nada em storage, cookie certo) importa, e adiar empurra a montagem do Playwright para dentro das telas de transação | só se adiar (diverge do ADR-0002: ADR novo que supera aquela linha) |
| D12 | Como a SPA é servida no compose e em produção, e de onde o browser chama a API? | M-0018 (proxy de dev), M-0021 | **ADR-0003** (proposta do `tech-lead` depois desta aprovação): contêiner `nginx-unprivileged` serve o build e faz proxy de `/api` para o `app`, mesma origem (o `SameSite=Strict` funciona e o CORS continua fechado); em dev, proxy do Vite; a CSP mora no nginx (Fase 5) | **sim, ADR-0003**: o ADR-0001 fixa os 7 serviços do compose e não diz como a SPA é servida |
| D13 | Modelo de branch da Fase 1: um PR por ficha contra a `main`, ou uma branch `fase-1` com PR único no fim (como a Fase 0)? | todas | Um PR por ficha contra a `main`: PRs pequenos, CI por ficha, e é o que permite worktrees paralelos na J3. As verificações 5 e 6 da M-0002 já estão cumpridas (PR #1 verde; noturno verde por `workflow_dispatch` e a execução agendada de 2026-12-20 pulou os jobs) | não |

Decidido aqui, dentro do ADR-0001, com veto do Arthur: `users` é dono de `password_hash` e `auth` só usa a porta
pública de `users` (M-0006); o e-mail do reset sai por um `notifications` mínimo (M-0011); a checagem de usuário
bloqueado ou excluído é uma leitura por requisição (M-0007); `com.fintrack.security` só consome
`auth.application.port.in` (regra 4 da seção 1; o `qa-tester` pode transformá-la em regra ArchUnit na M-0007).

## 5. Onde nasce o frontend

O frontend nasce na **M-0018**, logo depois da **M-0011**, e não no fim de tudo. Motivos:

1. A decisão A4 diz «Fases 0 e 1 são só backend **até o fluxo de auth fechar**». O fluxo fecha na M-0011
   (cadastro, login, refresh, logout e reset no ar, com rate limit). Daí em diante, o que resta do backend da Fase 1
   (perfil, consentimentos, LGPD, admin, docs) não tem tela na Fase 1, e as telas de login, cadastro e recuperação já
   têm contrato estável em `docs/artifacts/api.yml`.
2. É o ponto em que o paralelismo compensa (J3): pastas disjuntas, um agente por stack (D10).
3. Começar antes faria cada ficha de auth regenerar o client do front a cada mudança de contrato ainda instável;
   começar depois de toda a Fase 1 deixaria o front inteiro, com Playwright, no caminho crítico do fim da fase.

O front é dividido em quatro fichas (esqueleto, sessão, telas, Playwright) mais a M-0022, porque a soma num pacote só
repetiria o tamanho da M-0001 original.
