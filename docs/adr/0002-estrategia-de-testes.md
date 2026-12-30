# ADR-0002 — A estratégia de testes do FinTrack é uma pirâmide com gates determinísticos no PR e sinais ruidosos no noturno

- **Status:** aceito (Arthur, 2026-12-12), com as mudanças M1–M13 ao ADR-0001 absorvidas
- **Data:** 2026-12-12
- **Origem:** pedido do Arthur em 2026-12-12 («gostaria de colocar todos os tipos de testes que o tech-lead achar pertinente»); complementa o [ADR-0001](0001-fintrack-stack-e-arquitetura.md) e as seções «ESTRATÉGIA DE TESTES» e «Testes do frontend» de [`pedido-fintrack.md`](../references/pedido-fintrack.md)
- **Depende de resposta do Arthur:** não — as perguntas da seção 12 foram respondidas em 2026-12-12.

## Contexto

O pedido lista as ferramentas (JUnit 5, Mockito, AssertJ, Testcontainers, RestAssured, WireMock, JaCoCo,
PIT, ArchUnit, ZAP opcional, k6, Vitest + RTL + MSW, Playwright, axe, visual opcional), os 7 fluxos E2E do
backend, os 8 do frontend e os limiares de cobertura. O ADR-0001 fixou a stack (Java 21, Spring Boot 4,
React 19), os alvos `task test`, `test:it`, `test:e2e`, `cover`, `mutation`, `load`, `scan` e as regras
ArchUnit R1–R8. Falta decidir:

- **onde cada teste mora e quando roda** — sufixo e `@Tag` definem surefire/failsafe, os alvos do
  `Taskfile.yml`, o `auto-test-runner` e o campo `testes:` de cada ficha; mudar depois é renomear a suíte;
- **quais tipos além do pedido** valem o custo num sistema com dinheiro, autenticação, webhooks,
  mensageria at-least-once e dados pessoais (LGPD), com um desenvolvedor e um validador (o Arthur);
- **o que bloqueia o merge e o que só avisa** — teste instável ou métrica ruidosa no gate corrói a
  confiança no confronto (`/confrontar`), que é o mecanismo central do loop;
- **o que a Fase 0 precisa trazer** para que as fichas das fases 1–5 escrevam testes sem montar
  infraestrutura.

Erros caros e silenciosos neste domínio: arredondamento e soma de parcelas, mês de orçamento na virada de
fuso, usuário A lendo dados de B, refresh token reaproveitado, webhook duplicado ou forjado, mensagem
perdida entre commit e publish, dado pessoal em log, exclusão LGPD incompleta.

## Decisão

### 1. Princípios (cada um é verificável)

| # | Princípio | Como se verifica |
|---|---|---|
| P1 | Toda regra que o ADR-0001 e este ADR prometem tem um teste com nome | O confronto rejeita regra de `## Pronto quando` sem teste em `testes:` |
| P2 | Prefira **teste de completude** («toda X tem Y») a casos soltos: matriz de autorização, tabelas da LGPD, chaves de i18n, exemplos do OpenAPI, imagens sincronizadas | Endpoint, tabela ou chave nova sem entrada quebra o build sem ninguém lembrar de escrever teste |
| P3 | Real onde é barato ser real: Postgres, Redis e RabbitMQ via Testcontainers; provedor externo simulado (WireMock); nunca H2, nunca repositório mockado em `*IT` | ADR-0001 já proíbe H2; Mockito só aparece em `*Test` |
| P4 | Tempo, aleatoriedade, ordem, fuso e locale são controlados | ArchUnit R9/R10 (seção 7), argLine hostil, ordem aleatória com semente impressa |
| P5 | Gate de PR só sobre sinal determinístico; métrica ruidosa (Lighthouse, k6, ZAP, visual) roda no noturno e abre item, não bloqueia PR | Tabela da seção 9 |
| P6 | A regra é testada no **nível mais baixo que a prova**; E2E só para o que atravessa HTTP, cookie, fila ou ≥ 2 módulos | Regra de domínio coberta só por E2E é DIVERGE `E` no confronto |

### 2. Planos de execução e endereço dos testes

| Plano | Sufixo / marcador | Runner | Contêiner? | Alvo |
|---|---|---|---|---|
| Unidade (inclui propriedade e arquitetura) | `backend/src/test/java/**/*Test.java` | surefire | não | `task test` |
| Integração | `**/*IT.java` | failsafe | Testcontainers | `task test:it` |
| E2E backend | `**/*E2E.java` (`@SpringBootTest(RANDOM_PORT)` + RestAssured) | failsafe | Testcontainers | `task test:e2e` |
| Unidade/componente front | `frontend/src/**/*.test.ts(x)` | Vitest | não | `task test:web` |
| E2E front | `frontend/e2e/**/*.spec.ts` | Playwright | compose completo | `task test:web:e2e` |
| Sistema (fora de projeto) | `tests/smoke/`, `tests/load/`, `tests/zap/`, `tests/backup/` (raiz) | script/k6/ZAP | compose completo | ver seção 11 |

**Tags JUnit** (ASCII, minúsculas), cumulativas ao sufixo: `propriedade`, `seguranca`, `concorrencia`,
`resiliencia`, `mensageria`, `migracao`, `contrato`, `lgpd`, `observabilidade`, `desempenho`, `quarentena`.
Seleção por `task test:tag -- <tag>`. Pacote do teste = pacote da classe testada
(`com.fintrack.<módulo>.<camada>`); infraestrutura comum em `com.fintrack.testsupport`; regras de
arquitetura em `com.fintrack.architecture`; matriz de segurança em `com.fintrack.security`.

### 3. Tipos aceitos

**Dono:** o `qa-tester` escreve todos os testes, fixtures, stubs, scripts de `tests/` e a configuração dos
runners; o `implementador` faz passar e mantém o workflow de CI e o compose; o `docs-writer` documenta os
alvos no `README.md`. «PR» = estágio do CI da seção 9; «check» = `task check` local; «hook» =
`auto-test-runner` ao editar.

#### 3.1 Backend

| # | Tipo | Objetivo | Ferramenta | Onde mora | Quando | `task` | Gate | Fase |
|---|---|---|---|---|---|---|---|---|
| B1 | Unidade de domínio e casos de uso | Regras de `Money`, parcelas, orçamento, categorização, estados de conexão, rotação de token | JUnit 5 + AssertJ + Mockito (só portas de saída) | `*Test` no pacote da classe | hook, check, PR | `task test` | 100% verde; cobertura na seção 5 | 0 |
| B2 | Propriedade | Invariantes sobre entradas geradas (lista em 4.1) | jqwik | `*Test` + `@Tag("propriedade")` | check, PR (200 tentativas); noturno (10 000) | `task test`; `task test:noturno` | Contraexemplo = vermelho; semente no relatório | 0 (infra), 2 (`Money`) |
| B3 | Arquitetura | R1–R8 (ADR-0001) + R9–R12 (seção 7) | ArchUnit | `com/fintrack/architecture/*Test` | hook, check, PR | `task test` | 0 violação | 0 |
| B4 | Persistência | Repositórios, consultas com filtro/paginação/ordenação, `@SQLRestriction` do soft delete (sem JPA: ver nota de 2026-12-29, D1 da Fase 2, no ADR-0001), lock otimista | Testcontainers Postgres 16 | `*IT` em `<módulo>.infrastructure` | PR | `task test:it` | 100% verde | 1 |
| B5 | Migrations | Aplicar do zero; aplicar sobre dados da versão anterior; `ddl-auto=validate` sobe; cada índice/restrição da tabela do ADR-0001 §3 existe; migration aplicada não muda | Flyway + Testcontainers; `git diff` | `com/fintrack/migration/*IT` + `src/test/resources/db/dados/V<n>__*.sql`; checagem em `task db:check` | PR | `task test:it`, `task db:check` | Arquivo `V*` existente alterado ou removido = falha | 0 |
| B6 | Contrato externo | `PluggyConnector` (hoje `simulado`: ver nota de 2026-12-30, D1 da Fase 3, no ADR-0001, seção 5) contra o contrato simulado: sucesso, timeout, 429, 500, payload inválido, consentimento expirado/revogado, paginação por cursor | WireMock (contêiner do módulo Testcontainers ou `wiremock-standalone`, decidido na ficha da Fase 0) | `*IT` + `@Tag("contrato")`; stubs em `src/test/resources/wiremock/aggregator/` | PR | `task test:it` | Cada erro tipado da porta (ADR-0001 §5) tem caso | 3 |
| B7 | Contrato da API | OpenAPI gerado = versionado; nenhuma quebra não autorizada; toda resposta de E2E obedece ao esquema; toda operação tem exemplo e respostas de erro documentadas | springdoc + snapshot em `docs/artifacts/api.yml` + `oasdiff` (contêiner) + `swagger-request-validator-restassured` como filtro global do E2E | `com/fintrack/contract/OpenApiSnapshotIT`, `OpenApiCompletudeIT` | PR | `task api:check` | Diff do snapshot = falha; quebra detectada pelo `oasdiff` contra a `main` = falha, salvo rótulo `api-breaking` posto pelo Arthur | 0 |
| B8 | Mensageria | Topologia (exchange, filas, DLX/DLQ) declarada; retry conta 5 tentativas e manda à DLQ; replay republica e audita; consumidor idempotente; `correlationId` no header; payload compatível | Testcontainers RabbitMQ + Awaitility | `*IT` + `@Tag("mensageria")`; payloads de referência em `src/test/resources/contracts/mensagens/*.json` | PR | `task test:it` | Mensagem nunca some: entrada = processada + DLQ | 3 |
| B9 | Concorrência e idempotência | Invariantes sob corrida (lista em 4.3) | `ExecutorService` + `CountDownLatch` de largada + Awaitility, contra Testcontainers | `*IT` + `@Tag("concorrencia")` | PR | `task test:it` | Invariante vale em 20 threads × 5 repetições | 1, 2, 3, 4 |
| B10 | Resiliência | Comportamento com Postgres, Redis, RabbitMQ e provedor fora ou lentos (lista em 4.4) | Toxiproxy (módulo Testcontainers) + falhas do WireMock | `*IT` + `@Tag("resiliencia")` | PR | `task test:it` | Comportamento esperado da 4.4; suíte da tag ≤ 2 min | 3 (1 para Redis) |
| B11 | Jobs agendados e tempo | Polling (seleção por `next_sync_at`, lotes), recorrências, virada de mês no fuso do usuário, horário de verão histórico, 29/02, dia 31; ShedLock executa uma vez | `Clock` injetado + `TestClock`; ShedLock JDBC real | `*Test` (cálculo) e `*IT` (ShedLock) | PR | `task test`, `task test:it` | Job nunca chamado por `@Scheduled` em teste: chamada direta com `TestClock` | 2, 3, 4 |
| B12 | Segurança da API | Matriz de autorização completa, IDOR, JWT adversarial, cookies, rate limit, headers, CORS, mass assignment, entrada hostil, injeção de fórmula no CSV, enumeração (lista em 4.2) | RestAssured + Testcontainers; geração de JWT adulterado no `testsupport` | `com/fintrack/security/*E2E` + `@Tag("seguranca")` | PR | `task test:e2e` | Endpoint fora da matriz = falha; qualquer caso = falha | 0 (matriz vazia), 1 em diante |
| B13 | Criptografia em repouso | AES-256-GCM: ida e volta, bit trocado no cifrado/nonce/tag → exceção, nonce nunca repete em 10 000 cifragens, leitura com `kid` antigo, `kid` desconhecido → exceção, revogação apaga o cifrado | JUnit + jqwik | `*Test` em `integrations.infrastructure.crypto` | PR | `task test` | 100% verde; PIT ≥ 70% | 3 |
| B14 | E2E backend | Os 7 fluxos do pedido + filtro global: toda resposta ≥ 400 é `ProblemDetail` com `type`, `status` e `correlationId` | RestAssured + Testcontainers | `com/fintrack/e2e/*E2E` | PR | `task test:e2e` | 7 fluxos verdes | 1 (1, 2, 6), 3 (3, 4, 7), 4 (5); o alerta do 3 fica para a 4 (ver nota de 2026-12-30, D3 da Fase 3, na seção 5) |
| B15 | Observabilidade | `X-Correlation-Id` atravessa HTTP → MDC → `ProblemDetail` → header AMQP → log do worker → `audit_log`; mascaramento de e-mail, CPF, conta/cartão, tokens, `Authorization`, inclusive em mensagem de exceção; actuator só na porta de gestão; métricas de negócio presentes | `OutputCaptureExtension` + log JSON parseado; Actuator | `*IT` + `@Tag("observabilidade")` | PR | `task test:it` | Valor sensível nunca aparece na saída capturada | 0 (correlation-id, mascaramento, actuator), 5 (métricas) |
| B16 | LGPD | Exportação contém **toda** tabela com coluna `user_id` (enumerada de `information_schema`); exclusão, após a carência no `TestClock`, deixa 0 linhas do usuário nessas tabelas, apaga anexos do storage e chaves do Redis, preserva `audit_log` sem dado pessoal; consentimento `BANK_SHARING` revogado para o polling | Testcontainers | `com/fintrack/users/**/Lgpd*IT` + `@Tag("lgpd")` | PR | `task test:it` | Tabela nova com `user_id` sem tratamento = falha | 1 |
| B17 | Mutação | Provar que os testes dos módulos críticos mordem | PIT + `pitest-junit5-plugin` | config no `pom.xml` | PR: só classes alteradas; noturno: completo | `task mutation:diff`; `task mutation` | ≥ 70% nos pacotes da seção 5 | 1 |
| B18 | Desempenho de consulta | Sem N+1 nas listagens: página de 50 transações com categoria e tags | Hibernate `Statistics` (trocado: ver nota de 2026-12-29, D3 da Fase 2, na seção 5) | `*IT` + `@Tag("desempenho")` | PR | `task test:it` | ≤ 3 comandos SQL por requisição de listagem (só os da listagem, sem os da autenticação: ver nota de 2026-12-29, teto do B18, na seção 5) | 2 |
| B19 | Relatórios e exportação | Valores do dashboard e relatórios contra dados semeados; CSV com separador, escape, UTF-8 e injeção de fórmula neutralizada; PDF com texto extraído conferido | Testcontainers; leitor de texto do OpenPDF | `reports/**/*IT` | PR | `task test:it` | 100% verde | 4 |
| B20 | i18n do backend | Toda chave de `messages.properties` existe em `messages_pt_BR` (e em `messages_en`, se houver) e vice-versa; nenhuma mensagem ao usuário sem chave | JUnit | `com/fintrack/shared/I18nCompletudeTest` | PR | `task test` | Chave órfã = falha | 1 |

#### 3.2 Frontend

| # | Tipo | Objetivo | Ferramenta | Onde mora | Quando | `task` | Gate | Fase |
|---|---|---|---|---|---|---|---|---|
| F1 | Unidade/componente | Comportamento visível de componentes, hooks e interceptor (401 → uma única chamada de refresh com fila; refresh falho → `/login`) | Vitest + RTL + MSW com handlers tipados pelos `paths` gerados do OpenAPI | `frontend/src/**/*.test.ts(x)`; setup e handlers em `frontend/src/tests/` | hook, check, PR | `task test:web` | Cobertura na seção 5 | fim da 1 |
| F2 | Propriedade | `parse(format(x)) = x` em BRL; soma de centavos sem erro de ponto flutuante; limite de mês no fuso | fast-check | `frontend/src/shared/lib/**/*.test.ts` | PR | `task test:web` | Contraexemplo = vermelho | 2 |
| F3 | Tipos e lint | `strict`, fronteiras entre features, a11y estática, sem `.only`, sem espera fixa | `tsc --noEmit`, ESLint (typescript-eslint, `eslint-plugin-boundaries`, `jsx-a11y`, `eslint-plugin-playwright`, regra `no-only-tests`) | config do front | hook (lint-staged), check, PR | `task lint` | 0 erro | fim da 1 |
| F4 | Contrato do client | Tipos gerados batem com o OpenAPI versionado | `openapi-typescript` | `frontend/src/shared/api/` (gerado) | PR | `task api:check` | `git diff --exit-code` no arquivo gerado | fim da 1 |
| F5 | E2E | Os 8 cenários do pedido; cenários 1 e 4 também em viewport móvel | Playwright (Chromium, Firefox, WebKit + `Pixel 7`) contra `docker compose` com override `docker-compose.e2e.yml` | `frontend/e2e/*.spec.ts`; fixtures em `frontend/e2e/fixtures/` | PR | `task test:web:e2e` | 8 cenários verdes nos 3 navegadores | 1 a 5 (ADR-0001 §7) |
| F6 | Acessibilidade | Toda rota sem violação WCAG 2.1 A/AA; login e criação de transação completáveis só com teclado | `@axe-core/playwright` | `frontend/e2e/a11y.spec.ts` | PR | `task test:web:e2e` | 0 violação nas tags `wcag2a`, `wcag2aa`, `wcag21a`, `wcag21aa` | fim da 1 |
| F7 | Segurança no navegador | Depois do login, nenhum token em `localStorage`/`sessionStorage`; cookie `fintrack_rt` com `HttpOnly`, `Secure`, `SameSite=Strict`; evento `securitypolicyviolation` ou erro de console falha o teste; logout propaga entre abas; refresh de duas abas não derruba a sessão | Playwright | `frontend/e2e/seguranca.spec.ts` | PR | `task test:web:e2e` | 100% verde | fim da 1, 5 (CSP) |
| F8 | i18n e BRL | `formatMoney` e datas com string exata (inclui o U+00A0 do `Intl`), negativo, zero, `-0`, valor grande; toda chave de `pt-BR` existe em `en` e vice-versa | Vitest | `frontend/src/shared/lib/*.test.ts`, `frontend/src/tests/i18n.test.ts` | PR | `task test:web` | 100% verde | fim da 1 |
| F9 | Regressão visual (opcional no pedido) | 5 telas principais × claro/escuro, dados semeados, `page.clock` fixo, regiões dinâmicas mascaradas | Playwright `toHaveScreenshot`, só Chromium, dentro da imagem oficial do Playwright fixada | `frontend/e2e/visual/` | noturno | `task test:web:visual` | Diferença > 0,1% dos pixels = item aberto | 5 |
| F10 | Desempenho do front | Lighthouse ≥ 90 (pedido) no noturno; orçamento de bundle determinístico no PR | `@lhci/cli` (mediana de 3); verificação de tamanho no `task build` | `frontend/lighthouserc.json` | PR (bundle), noturno (Lighthouse) | `task lighthouse`; `task build` | JS da rota inicial ≤ 200 KiB gzip (provisório) | 5 |

#### 3.3 Sistema e cadeia de entrega

| # | Tipo | Objetivo | Ferramenta | Onde mora | Quando | `task` | Gate | Fase |
|---|---|---|---|---|---|---|---|---|
| S1 | Smoke do compose | `docker compose up --wait` sem passo manual; `/actuator/health` = UP; Flyway aplicado; alvo `app` UP no Prometheus; Grafana e e-mail de dev respondem; a partir da Fase 1, cadastro → login | script | `tests/smoke/smoke.sh` | PR, tag | `task smoke` | Qualquer passo falho = vermelho | 0 |
| S2 | Imagem | Usuário não-root (`Config.User` ≠ vazio/`root`/`0`); `HEALTHCHECK` definido e funcional sem shell (imagem distroless); sem `.env`, chave ou `src/test` dentro da imagem | `docker inspect` + `docker run` | `tests/smoke/imagem.sh` | PR | `task image:test` | Qualquer verificação falha = vermelho | 0 |
| S3 | Segredo no repositório | Definição de pronto «nenhum segredo no repositório» | gitleaks (contêiner) | `.gitleaks.toml` | PR | `task secrets` | 0 achado (prefixos `test`/`fake`/`dummy` liberados) | 0 |
| S4 | Dependências e licenças | CVE em Maven, pnpm e imagem; licença AGPL/GPL acusada | Trivy `fs` + `image` + `--scanners license` | `.trivyignore` com justificativa e validade | PR e noturno (CVE nova aparece sem commit) | `task scan` | 0 HIGH/CRITICAL com correção disponível; licença só avisa | 0 |
| S5 | Análise estática | Checkstyle + SpotBugs + find-sec-bugs (ADR-0001) + regras desta ADR (seção 7) | Maven | config no `backend/` | check, PR | `task lint` | 0 violação | 0 |
| S6 | DAST | Headers e CSP da SPA (baseline) e varredura da `/api/v1` autenticada a partir do OpenAPI (API scan) | OWASP ZAP (contêiner) | `tests/zap/regras.tsv` | noturno | `task zap` | 0 regra em `FAIL` | 5 |
| S7 | Carga, estresse e resistência | Listagem de transações e webhook sob carga; ponto de ruptura; vazamento de conexão/memória | k6 (contêiner) | `tests/load/*.js` | carga: noturno; estresse: manual; resistência: semanal | `task load`, `task load:stress`, `task load:soak` | Seção 5 | 5 |
| S8 | Backup e restore | Backup sem restore testado não é backup: dump, restauração em Postgres vazio, `flyway validate`, contagens e um login | script + `pg_dump`/`pg_restore` em contêiner | `tests/backup/` | semanal e antes de tag | `task backup:test` | Contagens iguais e login ok | 5 (forma depende de Q2 do ADR-0001) |
| S9 | Imagens sincronizadas | A tag de Postgres/Redis/RabbitMQ do Testcontainers é a mesma do `docker-compose.yml` | JUnit lendo o compose | `com/fintrack/testsupport/ImagensSincronizadasTest` | PR | `task test` | Divergência = falha | 0 |

### 4. Regras que viram casos

#### 4.1 Propriedades (jqwik / fast-check)

- `Money`: soma comutativa e associativa na mesma moeda; moedas diferentes → exceção; `a + b − b = a`;
  serialização JSON ida e volta preserva valor e moeda; arredondamento `HALF_EVEN`.
- Parcelas: para todo total `> 0` e `n ∈ [1, 48]`: soma = total; parcelas 2..n iguais; primeira − demais
  ∈ [0, n − 1] unidades mínimas; nenhuma parcela com mais casas que a moeda (ver mudança M2 na seção 13).
- Orçamento: percentual consumido é monótono no gasto; cruzar 80% e 100% gera no máximo um alerta de cada.
- Normalização de texto (regras de categoria, `fingerprint`): idempotente (`n(n(x)) = n(x)`), independente
  de locale (roda com `tr`), ignora caixa, acento e espaços repetidos; valores diferentes → `fingerprint`
  diferente.
- Recorrência: próxima ocorrência sempre posterior à anterior; dia 31 cai no último dia do mês.
- **Fuzzing leve de parsers** (substitui Jazzer, ver alternativas): para bytes arbitrários e para arquivos
  OFX/CSV/payloads de webhook válidos com mutação, o parser devolve resultado ou `InvalidPayloadException`,
  nunca outra exceção, termina em < 1 s e respeita o limite de tamanho.

#### 4.2 Segurança (B12, F7)

- **Matriz de autorização** (`com/fintrack/security/MatrizDeAutorizacao`): uma linha por (método, rota) →
  `PUBLICO | USER | ADMIN` + fixture que cria o recurso de outro usuário. `MatrizDeAutorizacaoE2E` prova:
  (a) as rotas do `RequestMappingHandlerMapping` são exatamente as linhas da matriz; (b) sem token → 401
  `unauthenticated`, exceto `PUBLICO`; (c) `USER` em rota `ADMIN` → 403 `forbidden`; (d) usuário B em
  recurso de A → 404 em GET/PATCH/PUT/DELETE, e o recurso de A não mudou; (e) listagens de B não contêm id de A.
- **JWT adulterado**: `alg: none`; troca para HS256 usando a chave pública como segredo; um byte da
  assinatura trocado; `exp` vencido (via `TestClock`); `iat`/`nbf` no futuro; `kid` desconhecido; sem
  `sub`/`jti`; usuário `LOCKED` ou excluído; access token após logout. Todos → 401.
- **Refresh**: reuso revoga a família; vencido → 401; cookie com atributos e `Path` exatos do ADR-0001 §4.
- **Rate limit**: login N+1 → 429 com `Retry-After`; bloqueio progressivo; por e-mail e por IP; `/sync`
  1 a cada 5 min. O teste por IP roda em contexto próprio com limites de produção e Redis limpo antes;
  os demais usam um e-mail único por teste.
- **Headers e CORS**: `X-Content-Type-Options: nosniff`, `frame-ancestors 'none'`/`X-Frame-Options: DENY`,
  `Referrer-Policy`, `Cache-Control: no-store` em resposta autenticada (mudança M6), HSTS no perfil `prod`;
  origem fora da lista → sem `Access-Control-Allow-Origin`.
- **Mass assignment**: corpo com `id`, `userId`, `roles`, `status`, `version`, `createdAt`,
  `categorySource` não altera o estado (e → 400 `validation`, se a mudança M5 for aceita).
- **Entrada hostil**: `sort` fora da lista branca → 400; `size` > 100 → comportamento do ADR-0001; `q`
  com `%`, `_`, `'` tratado como literal; anexo com `Content-Type` falso (bytes mágicos), acima do limite
  → 413, nome com `../`; webhook sem header, assinatura errada, fora da janela de 5 min, corpo > 256 KiB → 413.
- **CSV**: célula que começa com `=`, `+`, `-`, `@`, TAB ou CR sai prefixada com `'` (mudança M8).
- **Enumeração**: login com e-mail inexistente e com senha errada → mesmo status e corpo; teste de unidade
  prova que o `PasswordEncoder` roda também quando o usuário não existe. Tempo de resposta **não** é medido.
- **Actuator**: `/actuator/env`, `/heapdump`, `/threaddump` → 404 nas duas portas no perfil `prod`.

#### 4.3 Concorrência (B9) — invariantes

| Cenário | Invariante |
|---|---|
| 20 webhooks iguais em paralelo | 1 linha em `webhook_events`, 1 em `outbox_events`, 1 transação; toda resposta 200/202 |
| 2 refresh com o mesmo token em paralelo | Nunca dois 200; o perdedor recebe 401 `token-reused` e a família é revogada (mudança M4) |
| 2 PATCH na mesma transação com a mesma `version` | Um 200, um 409 `conflict` |
| 2 transações que cruzam 80% do orçamento ao mesmo tempo | 1 notificação (`UNIQUE (user_id, dedupe_key)`) |
| Mesma mensagem AMQP entregue 2 vezes | 1 transação |
| Job de polling disparado por 2 threads com ShedLock real | 1 execução |
| Mesmo arquivo OFX importado 2 vezes em paralelo | Transações novas uma vez; o resto marcado duplicado |

#### 4.4 Resiliência (B10) — comportamento esperado

| Falha (Toxiproxy/WireMock) | Esperado |
|---|---|
| RabbitMQ fora durante webhook | 202 (outbox grava); depois de voltar, o relay publica e a transação aparece |
| Postgres fora durante webhook | 503 com `ProblemDetail` (código fixado na ficha da Fase 3); nada é dado como recebido (o provedor reenvia) |
| Postgres lento (latência > timeout do pool) | 503 em ≤ timeout configurado; sem thread presa |
| Provedor com timeout/500 seguidos | Retry com backoff; circuit breaker abre; mensagem na DLQ após 5 tentativas; replay a recupera |
| Payload inválido do provedor | DLQ na primeira tentativa, sem retry |
| Redis fora | Mudança M3: rate limit cai para balde em memória por instância e incrementa métrica; a verificação de revogação consulta `revoked_access_tokens` no Postgres: token revogado → 401, token válido → atendido; token revogado com o Redis fora durante o logout continua revogado depois que ele volta |

Em perfil `test`, backoff inicial 10 ms (multiplicador e número de tentativas de produção): o teste conta
tentativas, não espera segundos.

#### 4.5 Migrations (B5)

1. `MigrationsDoZeroIT`: Postgres vazio → todas as `V*` → contexto sobe com `ddl-auto=validate`.
2. `IndicesERestricoesIT`: uma asserção por linha da tabela «Índices e restrições» do ADR-0001 §3, lida de
   `pg_indexes`/`pg_constraint`; papel da aplicação sem `UPDATE`/`DELETE` em `audit_log`.
3. `MigracaoSobreDadosIT`: para toda migration que altera tabela existente, Flyway com `target = V<n−1>`,
   carga de `db/dados/V<n−1>__*.sql`, migração até a última, asserções sobre os dados preservados.
4. `task db:check`: em PR, arquivo em `backend/src/main/resources/db/migration/` só pode ter status `A` no
   `git diff --name-status origin/main`.
5. `flyway clean` desligado é verificado por teste (a chamada lança exceção).

### 5. Limiares

| Medida | Limiar | Escopo |
|---|---|---|
| JaCoCo, geral | ≥ 85% linhas, ≥ 75% ramos | `exec` de unidade + IT + E2E mesclados (`jacoco:merge`) |
| JaCoCo, críticos | ≥ 95% linhas, ≥ 85% ramos (ramos: proposta deste ADR) | `com.fintrack.auth..`, `com.fintrack.shared.money..`, `com.fintrack.transactions.domain..`, `com.fintrack.budgets.domain..` |
| JaCoCo, exclusões | Só `FintrackApplication`, implementações geradas pelo MapStruct e `record`s de configuração; nunca classe de `domain` | lista explícita no `pom.xml` |
| Vitest v8 | ≥ 80% linhas, ≥ 70% ramos; ≥ 90% em `features/auth` e `shared/lib` (dinheiro e data) | front |
| PIT | ≥ 70% de mutantes mortos | os 4 pacotes críticos + `com.fintrack.integrations.domain..` e o verificador de assinatura do webhook (mudança M9); ampliado nas notas de 2026-12-29 e na de 2026-12-30, abaixo da tabela |
| ArchUnit, Checkstyle, SpotBugs, ESLint, `tsc` | 0 | — |
| Trivy | 0 HIGH/CRITICAL com correção disponível; exceção em `.trivyignore` com justificativa e validade ≤ 90 dias | — |
| axe | 0 violação WCAG 2.1 A/AA | toda rota |
| k6, listagem (provisório) | `GET /api/v1/transactions?size=50`, 100 000 transações de um usuário, 50 VUs, 5 min: p95 < 300 ms, erros < 0,5% | confirmado na ficha da Fase 5 (ADR-0001 §7) |
| k6, webhook (provisório) | 100 req/s por 2 min: p95 < 200 ms, 0 transação duplicada, fila drenada em < 60 s | idem |
| k6, resistência | 30 min a 30% da carga: conexões do pool e heap pós-GC sem tendência de alta | semanal |
| Lighthouse | ≥ 90 em desempenho, acessibilidade e boas práticas, mediana de 3 execuções | noturno |
| Tempo da suíte | `task test` ≤ 90 s; `task test:it` + `task test:e2e` ≤ 10 min; teste de unidade isolado > 500 ms é investigado | local e CI |

**Nota de 2026-12-29 (Arthur; origem: [M-0037](../mudancas/M-0037-reforco-dos-testes-e-alcance-do-pit.md)).** O PIT passa a
alcançar também `com.fintrack.users..`, `com.fintrack.shared.paging..`, `com.fintrack.shared.problem..` e
`com.fintrack.shared.audit..`, com o mesmo limiar de 70%, no PR (só classes alteradas) e no noturno (completo). Ficam fora só
os adaptadores `*Jdbc*` e a fiação desses pacotes (`UsersConfig` e `*Config` de `shared.audit`). Fica registrado também
`com.fintrack.shared.logging..`, medido desde a Fase 0 sem constar aqui. A lista do JaCoCo crítico não muda.

- **Por quê:** o gate não via esses pacotes, e `users` sozinho tinha 52% de mutantes mortos (149 de 288, 132 sem cobertura).
  Os adaptadores são provados pelos `*IT`, que o PIT não roda.
- **Medido:** com a exclusão e os reforços da M-0037, sem contar ainda os da listagem de contas, o alvo inteiro deu 84%
  (616 de 737) e `users`, 85% (172 de 203).
- **Alternativas recusadas:** medir tudo, sem exclusão (70,17% no total antes dos reforços: um adaptador novo deixaria o
  noturno vermelho, e mudar um adaptador reprovaria o PR); pôr os quatro pacotes só no noturno.

**Nota de 2026-12-29 (Arthur; origem: [Fase 2](../fases/fase-2.md), D3).** Duas mudanças na forma de medir a Fase 2. Os limiares
não mudam.

- **PIT:** passa a alcançar também `com.fintrack.accounts..`, `com.fintrack.categories..` e `com.fintrack.transactions..` inteiros,
  com os mesmos 70%, no PR (só classes alteradas) e no noturno (completo). Ficam fora só os adaptadores `*Jdbc*` e a fiação
  `*Config` desses módulos, provados pelos `*IT`, que o PIT não roda. É o critério da nota da M-0037. A lista do JaCoCo crítico
  não muda: segue só com `transactions.domain` entre os três.
- **B18:** o número de comandos SQL da listagem é contado no `DataSource` do teste, e não pelo `Statistics` do Hibernate. A
  persistência é `JdbcTemplate` (nota D1 da Fase 2, no [ADR-0001](0001-fintrack-stack-e-arquitetura.md), seção 1), e o Hibernate
  não vê esses comandos: contaria zero, e o teste passaria sempre. O contador existe só em `src/test`. O teto segue em 3.
- **Alternativas recusadas:** PIT só em `transactions.domain`, que deixaria sem mutação os casos de uso que mexem no saldo; manter
  o `Statistics`, que só mediria algo com JPA.

**Nota de 2026-12-29 (Arthur; origem: [Fase 2](../fases/fase-2.md), M-0050): teto do B18.** O teto de 3 comandos SQL conta só os
da listagem, sem os da autenticação.

- **Conta:** a página, a contagem do total e tudo o mais que a listagem consultar, inclusive o fuso do usuário e as tags, em
  qualquer camada, do controller ao adaptador.
- **Não conta:** as duas consultas da autenticação, que são a revogação do token (`revoked_access_tokens`) e a carga do usuário ativo.
- **Por quê:** a autenticação faz essas consultas em todo pedido autenticado, com 1 ou com 50 itens na página. Contadas, elas mais a
  página e a contagem já dariam 4, sem N+1 nenhum.
- **Como o teste separa:** pelo momento, e não pelo texto do SQL. A autenticação consulta o banco no `FiltroDoBearer`, na cadeia de
  segurança, antes do `DispatcherServlet`. O teste faz o pedido por HTTP, e um `HandlerInterceptor` de `src/test` liga a contagem no
  `preHandle`, só na thread do pedido, e a desliga no `afterCompletion`. O que o controller e a listagem consultarem entra na conta.
- **Como o N+1 não escapa:** o teste pede 1 e depois 50 itens dos mesmos dados: mais de 50 transações, cada uma com categoria e tags
  próprias (tags, a partir da M-0053). O número de comandos tem de ser igual nos dois pedidos, no máximo
  3 e no mínimo 1: zero quer dizer contador desligado.
- **Alternativa recusada:** contar o pedido inteiro, com teto maior. O número passaria a depender da autenticação, e uma mudança nela
  esconderia uma consulta a mais na listagem ou reprovaria uma listagem que não mudou.

**Nota de 2026-12-30 (Arthur; origem: [Fase 3](../fases/fase-3.md), D3).** O que a Fase 3 prova. Os limiares não mudam.

- **PIT:** passa a alcançar `com.fintrack.integrations..` inteiro, no lugar de só `integrations.domain` e o verificador de assinatura
  (M9), com os mesmos 70%, no PR (só classes alteradas) e no noturno (completo). Ficam fora só os adaptadores `*Jdbc*` e a fiação
  `*Config`, provados pelos `*IT`, que o PIT não roda. É o critério das notas anteriores. A lista do JaCoCo crítico não muda.
- **PIT em `shared` (emenda de 2026-12-30, Arthur):** entram também `com.fintrack.shared.outbox..`, `com.fintrack.shared.messaging..` e
  `com.fintrack.shared.text..`, com os mesmos 70% e a mesma exclusão de `*Jdbc*` e `*Config*`. Os dois primeiros garantem que nenhuma
  mensagem se perca; o `TextNormalizer`, hoje medido em `categories`, deixaria de ser ao mudar para `shared.text`. Alternativa
  recusada: deixá-los fora, só com os testes de integração, que o PIT não roda.
- **E2E 3 (B14):** na Fase 3 vai de conectar ao webhook, à transação visível e ao `TransactionCreated` publicado, que o teste confere
  por uma fila própria ligada à exchange `fintrack.events`. O alerta, último passo do fluxo, entra na Fase 4, que completa o mesmo E2E.
- **`fingerprint` (4.1):** a coluna não existe (nota da D2 da Fase 3, no [ADR-0001](0001-fintrack-stack-e-arquitetura.md), seção 3). A
  propriedade passa a valer para o id externo derivado do CSV: a mesma linha, na mesma posição entre as iguais, dá o mesmo id, e
  valores diferentes dão ids diferentes.
- **Alternativas recusadas:** antecipar um alerta mínimo, que traria `notifications` para esta fase; manter o alcance da
  M9, que deixaria sem mutação a sincronização, a cifra e a tradução do provedor.

### 6. Pirâmide

| Camada | Proporção esperada (contagem de testes) | Tempo-alvo |
|---|---|---|
| Backend: unidade + propriedade + arquitetura | ~70% | suíte ≤ 90 s, sem Docker |
| Backend: integração (`*IT`) | ~22% | ≤ 5 s por teste em média |
| Backend: E2E (`*E2E`), incluindo a matriz de segurança | ~8% | ≤ 15 s por fluxo |
| Front: Vitest | ~85% dos testes do front | suíte ≤ 60 s |
| Front: Playwright | ~15% | ≤ 10 min nos 3 navegadores em paralelo |
| Sistema (`tests/`) | poucos scripts, sem proporção | ver seção 9 |

A proporção é alarme, não meta: se `*E2E` passar de 15% do backend, a ficha seguinte revisa o nível dos testes.

### 7. Convenções

- **Idioma**: classe de teste em inglês, espelhando a classe testada (`MoneyTest`, `RefreshTokenRotationIT`,
  `AuthFlowE2E`), como o domínio (pedido, «PADRÕES DE CÓDIGO»). **Método em pt-BR**, ASCII, `snake_case`:
  `deve_<resultado>_quando_<condicao>()`, sem `@DisplayName` (um nome só, que a ficha cita). No front,
  `describe('<unidade>')` e `it('<comportamento em pt-BR, com acento>')`; Playwright `test('cenário N: …')`.
  Motivo: a ficha, o confronto e a validação são em pt-BR; o nome do teste é a frase que o Arthur lê.
- **Forma**: comentários `// dado`, `// quando`, `// então`; um `quando` por teste; tabela de casos vira
  `@ParameterizedTest`/`it.each`; asserção de comportamento, não de chamada interna.
- **Fixtures**: `com.fintrack.testsupport` (contêineres singleton com `@ServiceConnection`, `TestClock`,
  `ApiClient` RestAssured autenticado, `TestUsers`, `JwtForge` para tokens adulterados, `Awaits`,
  meta-anotações `@IntegrationTest` e `@E2ETest`); builders por módulo em `<módulo>/fixtures/` com padrão
  válido (`aTransaction().withAmount("10.00", BRL).build()`). Front: `frontend/src/tests/` (setup, handlers
  MSW, fábricas) e `frontend/e2e/fixtures/` (`usuarioLogado` cria usuário pela API).
- **Isolamento**: cada teste cria o próprio usuário (`test+<uuid>@exemplo.test`); tabelas globais usam ids
  únicos; não há limpeza de tabela entre testes; contêineres sobem uma vez por JVM; `@Transactional` em
  `*IT`/`*E2E` é proibido (esconde o commit real); `@DirtiesContext` só com justificativa no código.
- **Sem espera fixa**: `Thread.sleep` proibido em `src/test` (R10); assíncrono com Awaitility
  (`Awaits.PADRAO` = até 10 s, sondagem a cada 50 ms); no Playwright, `waitForTimeout` proibido por
  `eslint-plugin-playwright`, usar auto-wait e `expect.poll`.
- **Tempo**: todo código de produção recebe `java.time.Clock` (bean único); `TestClock` começa em
  `2026-01-15T12:00:00Z` e avança por chamada; front com `vi.useFakeTimers({ now })` e `page.clock`.
  Expiração real do access token no Playwright usa TTL curto no `docker-compose.e2e.yml`; nenhum endpoint
  de teste no código de produção.
- **Fuso e locale hostis**: surefire e failsafe com `-Duser.timezone=Asia/Kathmandu -Duser.language=tr
  -Duser.country=TR`; Vitest com `TZ=Asia/Kathmandu`. Código que depende do padrão da máquina quebra no CI.
- **Aleatoriedade**: só via jqwik/fast-check, com semente impressa e reproduzível; ordem de classes e
  métodos aleatória (`MethodOrderer.Random`, `ClassOrderer.Random`) com semente no log; UUID nunca comparado
  a literal.
- **Dinheiro em teste**: `new BigDecimal("10.00")` ou `Money.of("10.00", "BRL")`; comparação com
  `isEqualByComparingTo`; Checkstyle proíbe `new BigDecimal(<literal numérico>)` e
  `BigDecimal.valueOf(double)` em `src/main` e `src/test`.
- **Mocks**: Mockito só em `*Test`, só para portas de saída; `@MockitoBean` (Boot 4) só em teste de fatia
  (`@WebMvcTest`); nunca mock de classe de domínio.
- **Segredos de teste**: chaves JWT e AES geradas em memória no setup; literais começam com
  `test`/`fake`/`dummy`/`exemplo` (hook de segredos).
- **Desligar teste**: `@Disabled` exige motivo e é barrado pelo Checkstyle sem texto; `.only` barrado por
  ESLint e por `forbidOnly` do Playwright no CI.

**Regras ArchUnit acrescentadas por este ADR** (em `com/fintrack/architecture/`):

| # | Regra |
|---|---|
| R9 | Nenhuma classe de `com.fintrack..` (exceto o `@Configuration` que cria o bean `Clock`) chama `Instant.now()`, `LocalDate.now()`, `LocalDateTime.now()`, `ZonedDateTime.now()`, `OffsetDateTime.now()`, `System.currentTimeMillis()` ou `Clock.system*()` |
| R10 | Nenhuma classe de teste chama `Thread.sleep` (import com classes de teste) |
| R11 | Todo método `@Scheduled` tem `@SchedulerLock` |
| R12 | Nenhuma classe de `src/main` depende de `com.fintrack.testsupport..` nem de `org.junit..`/`org.mockito..` |

No começo da Fase 0, `archunit.properties` usa `archRule.failOnEmptyShould=false` (pacotes ainda vazios);
a ficha da Fase 2 volta para `true`.

### 8. Testes instáveis (flaky)

1. **Definição**: resultado diferente no mesmo commit, sem mudança de ambiente declarada.
2. **Sem repetição automática** em unidade, IT e E2E do backend (`rerunFailingTestsCount=0`). No Playwright,
   `retries: 1` só no CI; teste que passa na segunda vez aparece como `flaky` no relatório e abre item.
3. **Quarentena**: `@Tag("quarentena")` (back) ou anotação `@quarentena` no título (Playwright); sai do gate
   do PR e roda no noturno. Exige item aberto com dono e data; prazo de 14 dias para corrigir ou remover por
   ficha própria (remoção é do `qa-tester`, com aprovação do Arthur); no máximo 3 testes em quarentena ao
   mesmo tempo.
4. **Nunca em quarentena**: testes de `auth`, `shared.money`, matriz de autorização, LGPD e webhook. Se
   ficarem instáveis, bloqueiam o merge até a causa ser corrigida.
5. **Causa antes de remendo**: a correção registra a causa (tempo, ordem, porta, fuso, recurso
   compartilhado, espera fixa); se a causa era previsível e nada barrou, vira causa `R` e regra nova
   (ArchUnit, ESLint, hook).
6. **Detecção ativa**: semanalmente o noturno roda `task test:it` com ordem aleatória e o Playwright com
   `--repeat-each=3`.

### 9. CI em estágios (GitHub Actions)

| Estágio | Jobs (paralelos dentro do estágio) | Depende de | Tempo-alvo (relógio) | Quando |
|---|---|---|---|---|
| E0 Rápido | `task lint` (back e front, `tsc`); `task secrets`; `task db:check` | — | ≤ 4 min | todo PR e push |
| E1 Unidade | `task test` (inclui arquitetura e propriedade); `task test:web` | E0 | ≤ 5 min | todo PR |
| E2 Integração | `task test:it`; `task test:e2e`; `task api:check`; `task cover` (gate JaCoCo mesclado); `task mutation:diff` | E1 | ≤ 12 min | todo PR |
| E3 Entrega | `task image`; `task image:test`; `task scan`; `task smoke` | E1 | ≤ 8 min (em paralelo com E2) | todo PR |
| E4 Navegador | `task test:web:e2e` em matriz de 3 navegadores (inclui axe e segurança do navegador) | E3 | ≤ 10 min | PR a partir do fim da Fase 1 |
| N Noturno | `task mutation`; `task test:noturno` (propriedade com 10 000 tentativas + quarentena); `task scan`; `task zap`; `task load`; `task lighthouse`; `task test:web:visual` | — | ≤ 60 min | agendado (pergunta P2) |
| W Semanal | `task load:soak`; `task backup:test`; detecção ativa de instabilidade (seção 8.6) | — | ≤ 90 min | agendado |
| T Tag `v*` | E0–E4 + `task backup:test` + publicação da imagem | — | — | tag |

Caminho crítico do PR: E0 → E1 → E3 → E4 ≈ 27 min a partir do fim da Fase 1; ≤ 21 min antes dela.
Caches de Maven, pnpm e navegadores do Playwright; Testcontainers usa o Docker do `ubuntu-latest`. Falha no
noturno abre item; não bloqueia o PR seguinte, salvo `task scan` com CVE CRITICAL, que passa a falhar o E3.

**Local**: o `auto-test-runner` roda `task test:filtro` ao editar `*.java` de `backend/src/main` ou `*Test.java`
e `task test:web:filtro` no front (`*IT`/`*E2E` não disparam: são lentos); `task check` antes do commit;
lint-staged no front.

### 10. O que entra na Fase 0

A ficha da Fase 0 traz a infraestrutura; nenhum teste de produto. Cada item tem critério que se roda:

| Item | Pronto quando |
|---|---|
| surefire (`*Test`), failsafe (`*IT`, `*E2E`), tags, argLine hostil, ordem aleatória | `task test`, `task test:it`, `task test:e2e` rodam e listam testes de exemplo da própria infraestrutura |
| JaCoCo com merge de unidade + IT + E2E e gates da seção 5 | `task cover` falha se um teste de infraestrutura for desligado de propósito (verificação manual na ficha) |
| PIT + `pitest-junit5-plugin`, `task mutation` e `task mutation:diff` | `task mutation` gera relatório HTML |
| jqwik e Awaitility no `pom.xml` | um teste de propriedade e um com Awaitility rodam em `task test` |
| `com.fintrack.testsupport` (contêineres singleton, `TestClock`, `ApiClient`, `JwtForge`, `Awaits`, `@IntegrationTest`, `@E2ETest`) | usados pelos testes desta tabela |
| ArchUnit R1–R12 com `failOnEmptyShould=false` | `task test` verde; uma violação plantada em rascunho local o deixa vermelho |
| Checkstyle com as regras de `BigDecimal` e `@Disabled` | `task lint` verde |
| `MigrationsDoZeroIT`, `IndicesERestricoesIT` (só `shedlock`/`outbox_events`), `task db:check` | `task test:it` e `task db:check` verdes |
| `OpenApiSnapshotIT` + `docs/artifacts/api.yml` + `oasdiff` + filtro de validação no `@E2ETest` | `task api:check` verde |
| `MatrizDeAutorizacaoE2E` com a matriz contendo só as rotas de infraestrutura | `task test:e2e` verde; rota nova sem linha falha |
| Observabilidade: correlation-id, log JSON, conversor de mascaramento, actuator só na porta de gestão | `task test:it` verde (mudança M7) |
| `ImagensSincronizadasTest` | `task test` verde |
| `tests/smoke/smoke.sh`, `tests/smoke/imagem.sh`, `.gitleaks.toml`, `.trivyignore` vazio | `task smoke`, `task image:test`, `task secrets`, `task scan` verdes |
| Workflow do PR (E0–E3) e esqueleto do noturno (se P2 = sim) | CI verde no PR da Fase 0 |

**Verificações de compatibilidade com o Spring Boot 4** (registrar o resultado na ficha da Fase 0, antes do
código): jqwik e `pitest-junit5-plugin` na versão da JUnit Platform gerenciada pelo Boot 4; RestAssured e
`swagger-request-validator` com o Jackson do Boot 4; WireMock sem conflito de Jetty no classpath; módulos
Toxiproxy e RabbitMQ da linha de Testcontainers compatível. Se jqwik não rodar: `@ParameterizedTest` com
gerador semeado próprio em `testsupport`, e este ADR ganha nota na ficha (não muda a decisão de testar por
propriedade).

### 11. Alvos `task` propostos (além dos do ADR-0001 §6)

| `task` | O que roda |
|---|---|
| `task test:tag -- <tag>` | `*Test`/`*IT`/`*E2E` filtrados por `@Tag` |
| `task test:noturno` | jqwik com 10 000 tentativas + testes em `quarentena` |
| `task db:check` | migrations existentes imutáveis em relação à `origin/main` |
| `task api:check` | snapshot do OpenAPI, `oasdiff` contra a `main`, regeneração do client do front sem diff |
| `task mutation:diff` | PIT só nas classes alteradas (`scmMutationCoverage`) |
| `task image:test` | `tests/smoke/imagem.sh` |
| `task smoke` | `docker compose up -d --wait` + `tests/smoke/smoke.sh` (não derruba volumes) |
| `task secrets` | gitleaks |
| `task zap` | ZAP baseline + API scan contra o compose local |
| `task load:stress`, `task load:soak` | k6 com os perfis de estresse e resistência |
| `task lighthouse` | `@lhci/cli` contra o build servido pelo compose |
| `task test:web:visual` | Playwright `visual/` em Chromium dentro da imagem do Playwright |
| `task backup:test` | `tests/backup/` contra Postgres descartável (nunca o volume do compose do Arthur) |

`task check` passa a rodar `hooks:test` + `lint` + `test` + `db:check` (+ `test:web` após a Fase 1).

## Consequências

- **Passa a ser verdade**: todo teste tem endereço previsível (sufixo, pacote, tag); toda rota tem linha na
  matriz de autorização; toda tabela com `user_id` é tratada pela LGPD; o OpenAPI versionado é o contrato do
  front e do E2E; o CI roda em estágios com gates determinísticos; o noturno é onde vivem os sinais ruidosos.
- **Passa a ser proibido**: `Thread.sleep` em teste; `now()` sem `Clock`; `@Transactional` em `*IT`/`*E2E`;
  repetição automática fora do Playwright; `.only`; `@Disabled` sem motivo; `new BigDecimal(<número>)`;
  migration existente alterada; quebra de API sem o rótulo do Arthur; teste de `auth`/dinheiro/LGPD/webhook
  em quarentena.
- **Fica mais caro**: cada rota nova pede linha na matriz e fixture; cada migration que altera tabela pede
  dados da versão anterior; o PR leva ~20–27 min; Docker é obrigatório para `test:it`/`test:e2e`.
- **`qa-tester`**: as tabelas 3.x e as listas 4.x são a fonte dos casos de cada ficha; nome de método em pt-BR;
  quarentena e remoção de teste só por ficha.
- **`implementador`**: injeta `Clock`; mantém o workflow do CI e o `docker-compose.e2e.yml`; roda
  `task api:export` e commita `docs/artifacts/api.yml` junto com a mudança de controller.
- **`docs-writer`**: seção «Testes» do `README.md` com os alvos da seção 11 e como reproduzir uma semente do
  jqwik; `docs/security.md` cita a matriz de autorização e a política com Redis fora.

### Mudanças ao ADR-0001 (absorvidas por este ADR no aceite de 2026-12-12; onde divergirem, vale este ADR)

| # | Mudança | Por quê |
|---|---|---|
| M1 | Valor monetário no JSON como string decimal: `{"amount": "10.00", "currency": "BRL"}` | `number` em JavaScript perde precisão e induz conta em ponto flutuante no front; o ADR-0001 não fixa o formato |
| M2 | Parcelas calculadas na escala da moeda (unidades mínimas da ISO 4217; BRL = 2 casas), embora gravadas em escala 4 | Sem isso, «resto na primeira parcela» é ambíguo (33,33 ou 33,3333) e a propriedade não tem resposta |
| M3 | Política com Redis fora: rate limit cai para Bucket4j em memória por instância + métrica; a revogação de access token tem **reserva no Postgres**: o logout grava o `jti` no Redis e na tabela `revoked_access_tokens` (`jti` PK, `expires_at`, limpa por job com ShedLock); com o Redis fora, a verificação consulta o Postgres; só com os dois fora a requisição falha (503) | Comportamento não definido; o teste de resiliência precisa de um esperado (P3, opção C escolhida pelo Arthur: o Redis não derruba o sistema e a revogação continua valendo) |
| M4 | Refresh concorrente estrito (segundo uso = reuso, família revogada) e o front serializa o refresh entre abas com a Web Locks API (`navigator.locks`) além do `BroadcastChannel` | Duas abas renovando ao mesmo tempo derrubariam a sessão; o pedido manda detectar reuso |
| M5 | Campo desconhecido no corpo → 400 `validation` | Torna mass assignment explícito em vez de ignorado em silêncio |
| M6 | `Cache-Control: no-store` em toda resposta autenticada de `/api/v1` | Dado financeiro não fica em cache de navegador ou proxy |
| M7 | Correlation-id, log JSON e conversor de mascaramento entram na Fase 0 (não só como convenção) | Dado pessoal chega na Fase 1; o mascaramento precisa existir antes |
| M8 | Exportação CSV neutraliza injeção de fórmula (prefixo `'`) | Relatório financeiro aberto em planilha é vetor conhecido |
| M9 | `task mutation` inclui `integrations.domain` e o verificador de assinatura do webhook | Deduplicação e HMAC são críticos e baratos de mutar |
| M10 | MailHog → Mailpit no compose e nos testes de e-mail | MailHog está sem manutenção; Mailpit é compatível em SMTP e tem API HTTP para asserção |
| M11 | Critério de pronto da Fase 0 inclui a tabela da seção 10 | Para as fases 1–5 não montarem infraestrutura de teste |
| M12 | `docker-compose.e2e.yml` (override) com TTL curto de access token e limites de IP altos para o Playwright | Cenário 2 do front sem endpoint de teste e sem colisão de rate limit entre testes paralelos |
| M13 | `Taskfile.yml`: alvos da seção 11 | Porta única de comando |

### Ajustes em `.claude/**` pedidos (aplica o loop principal, na ficha da Fase 0, com `causa: M-NNNN D`)

- `agents/qa-tester.md`: escopo passa a incluir `backend/src/test/**`, `frontend/src/**/*.test.*`,
  `frontend/src/tests/**`, `frontend/e2e/**`, `tests/**` (raiz), `.gitleaks.toml`, `.trivyignore` e a
  configuração de runners no `pom.xml`/`vitest.config.ts`/`playwright.config.ts`; preencher o `AJUSTE` do
  contrato (`docs/artifacts/api.yml`) e do erro (`ProblemDetail` do ADR-0001 §2); citar este ADR como fonte
  de convenções.
- `hooks/config.json`: `sufixos_sinteticos` + `Test.java`, `IT.java`, `E2E.java`; `caminhos_sinteticos` +
  `backend/src/test/`, `frontend/src/tests/`, `frontend/e2e/` (já pedido no ADR-0001) — necessário porque
  F7 lê `localStorage`/`sessionStorage` para provar que estão vazios e o hook de storage barraria;
  `artefatos` com controller ↔ `docs/artifacts/api.yml`.
- `hooks/auto-test-runner.sh`: `*Test.java` e `backend/src/main/**/*.java` → `task test:filtro`; `*IT.java` e
  `*E2E.java` não disparam.
- `agents/implementador.md`: injetar `Clock`; nunca editar `src/test/**`, `frontend/e2e/**`, `tests/**`.

## Alternativas rejeitadas

- **Pact (consumer-driven) entre front e back** — mesmo repositório e mesmo PR; tipos gerados do OpenAPI +
  `tsc` + snapshot + `oasdiff` dão a mesma garantia sem broker.
- **Spring Cloud Contract** — mesma razão; acrescenta DSL e plugin.
- **Jazzer (fuzzing guiado por cobertura)** — custo de configuração e de CI alto para parsers pequenos;
  geradores do jqwik (4.1) cobrem o que importa; reavaliar se surgir parser de PDF.
- **Chaos Monkey for Spring Boot** — Toxiproxy com cenário escrito é determinístico; caos aleatório não cabe em gate.
- **Stryker no front** — lógica crítica do front é pequena (dinheiro e data) e já tem fast-check e 90% de cobertura.
- **Rollback de migration (Flyway undo)** — recurso pago e prática de migração só para frente; teste sobre dados (4.5) cobre o risco real.
- **Medir tempo de resposta para provar anti-enumeração** — instável em CI; o teste prova que o hash roda nos dois caminhos.
- **Verificar uso de índice com `EXPLAIN`** — com pouco dado o planejador escolhe varredura sequencial; k6 com 100 000 linhas mede o que importa.
- **`@Transactional` com rollback em IT** — esconde commit, constraint adiada e a thread do servidor no `RANDOM_PORT`.
- **Limpeza de tabelas entre testes** — usuário único por teste isola e ainda exercita o multiusuário.
- **Faker/Instancio para dados** — aleatoriedade fora do controle de semente; builders com padrão válido bastam.
- **GreenMail em memória** — o contêiner igual ao do compose testa o mesmo SMTP do ambiente de dev.
- **Snapshot de DOM (`toMatchSnapshot`)** e **Storybook** — testam implementação e acrescentam ferramenta; RTL testa comportamento.
- **Selenium** — Playwright já é exigido.
- **Lighthouse, ZAP e visual como gate de PR** — sinais ruidosos (P5); vão ao noturno.
- **Regressão visual nos 3 navegadores** — renderização de fonte difere entre motores e multiplica a manutenção da linha de base.
- **CodeQL** — exige repositório público ou GitHub Advanced Security; SpotBugs + find-sec-bugs + ESLint cobrem; reavaliar se o repositório for público (Q9 do ADR-0001).
- **Repetição automática de teste falho no backend** — mascara instabilidade que, em dinheiro e auth, costuma ser condição de corrida real.
- **`testcontainers.reuse.enable` no CI** — reuso entre execuções só faz sentido local; no CI, singleton por JVM.

## 12. Perguntas ao Arthur — respondidas em 2026-12-12

| # | Pergunta | Resposta |
|---|---|---|
| P1 | O repositório é privado (orçamento de minutos do Actions)? | **Público** (portfólio): Actions sem limite de minutos; Playwright nos 3 navegadores já no PR (E4); gitleaks (S3) é gate desde a Fase 0 |
| P2 | Aceita workflow agendado (noturno 03:00 BRT, semanal no domingo)? | Sim; noturno só roda se houve commit na `main` desde o anterior |
| P3 | Política com Redis fora? | **Opção C**: rate limit em memória + revogação com reserva no Postgres (ver M3 e 4.4) |
| P4 | Proteção da `main` com os checks E0–E3 (e E4 depois da Fase 1) obrigatórios? | Sim (configuração do Arthur no GitHub) |
| P5 | O rótulo `api-breaking`, aplicado pelo Arthur, autoriza quebra da `/api/v1`? | Sim |
| P6 | Regressão visual na Fase 5? | Sim, só noturno, só Chromium |
| P7 | Backup/restore semanal contra Postgres descartável antes da Q2? | Sim; a forma de backup de produção vem com a Q2 do ADR-0001 |
