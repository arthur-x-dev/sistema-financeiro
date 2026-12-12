# Pedido original do FinTrack

Prompt enviado pelo Arthur em 2026-12-10, junto com o `/expectativa`. Ele é a fonte do ADR-0001 e das fichas das fases 0 a 5.

Decisões tomadas depois, em 2026-12-10:

- primeiro o ADR, depois a ficha da Fase 0;
- `PluggyConnector` contra um contrato simulado em WireMock, sem citar API real;
- só `Taskfile`, sem `Makefile` (o pedido cita `make up`, `make test` etc.; viram tasks);
- frontend em `/frontend` neste repositório, a partir do fim da Fase 1.

Decisão de 2026-12-12: **Spring Boot 4 com Java 21** (o pedido abaixo diz 3.x; ver ADR-0001, Q5).

---

# PAPEL
Você é um Engenheiro de Software Sênior (Java/Spring), com experiência em
sistemas financeiros, segurança de aplicações e arquitetura de integrações.
Trabalhe de forma incremental, justifique decisões de arquitetura em ADRs
curtos e nunca pule testes.

# OBJETIVO
Construir "FinTrack": um sistema de gerenciamento financeiro pessoal que
consolida contas e cartões de vários bancos (Nubank, C6, Banco do Brasil e
afins), monitora transações em quase tempo real, categoriza gastos e gera
relatórios, alertas e orçamentos.

# STACK (obrigatória)
- Java 21 (LTS), Spring Boot 3.x, Maven
- Spring Web, Spring Data JPA, Spring Security, Spring Validation
- PostgreSQL 16 + Flyway (migrations versionadas, nunca `ddl-auto=update`)
- Docker + Docker Compose (app, postgres, redis, rabbitmq, observabilidade)
- JWT (access token curto + refresh token com rotação)
- Redis (cache, rate limiting, blacklist de tokens)
- RabbitMQ (processamento assíncrono de eventos de transação)
- MapStruct (DTOs), Lombok (uso moderado), OpenAPI/Swagger (springdoc)
- Observabilidade: Actuator, Micrometer, Prometheus, Grafana, logs JSON
  com correlation-id
- Testes: JUnit 5, Mockito, AssertJ, Testcontainers, RestAssured, WireMock,
  JaCoCo, ArchUnit, PIT (mutation testing)
- CI: GitHub Actions

# ARQUITETURA
- Monólito modular (hexagonal / ports & adapters), com módulos:
  `auth`, `users`, `accounts`, `transactions`, `categories`, `budgets`,
  `integrations`, `notifications`, `reports`
- Módulos só se comunicam por interfaces públicas ou eventos de domínio;
  imponha isso com ArchUnit
- Camadas: `api` (controllers/DTOs) → `application` (casos de uso) →
  `domain` (entidades, regras) → `infrastructure` (JPA, clientes externos)
- Dinheiro: `BigDecimal` + `NUMERIC(19,4)` no banco, moeda explícita
  (ISO 4217). Nunca `double`/`float`
- Datas em UTC (`Instant`/`timestamptz`), convertidas no cliente
- Soft delete e auditoria (`created_at`, `updated_at`, `created_by`)
- Paginação, filtros e ordenação em todas as listagens
- Versionamento de API: `/api/v1`
- Erros padronizados com RFC 7807 (`ProblemDetail`)

# AUTENTICAÇÃO E SEGURANÇA
- Cadastro, login, logout, refresh e "esqueci minha senha"
- Senhas com Argon2id ou BCrypt (cost >= 12)
- Access token JWT (10–15 min, RS256 ou ES256) + refresh token opaco
  (7–30 dias), armazenado com hash, com rotação a cada uso e detecção de
  reuso (revoga toda a família de tokens)
- Claims mínimas (sub, roles, jti, iat, exp); sem dados sensíveis no JWT
- Roles: `USER`, `ADMIN`; autorização por recurso (um usuário nunca acessa
  dados de outro; teste isso explicitamente)
- Rate limiting no login e nos endpoints sensíveis; bloqueio progressivo
  após tentativas falhas
- 2FA (TOTP) como requisito opcional na v1.1
- CORS restrito, headers de segurança, validação de entrada, proteção
  contra mass assignment
- Segredos via variáveis de ambiente/Docker secrets; nada hardcoded
- Tokens de acesso dos bancos criptografados em repouso (AES-GCM, chave
  fora do banco)
- LGPD: consentimento explícito, exportação e exclusão de dados do
  usuário, política de retenção, mascaramento de dados sensíveis em logs
- Checagem de dependências (OWASP Dependency-Check ou Trivy) no CI

# INTEGRAÇÃO COM BANCOS (ponto crítico)
Atenção à realidade técnica: Nubank, C6 e BB não oferecem APIs públicas
abertas para pessoa física. As opções viáveis são:
1. **Open Finance Brasil** (preferencial): via agregador (ex.: Pluggy,
   Belvo) ou como instituição participante, com consentimento do usuário,
   OAuth2/FAPI, renovação de consentimento e revogação
2. **Importação de arquivos** (OFX/CSV/PDF de fatura) como fallback
3. **Entrada manual** de transações

Requisitos:
- Definir a porta `BankConnector` (domínio) com adapters por provedor
  (`PluggyConnector`, `OfxImportConnector`, `ManualConnector`), de modo
  que trocar de provedor não afete o domínio
- Receber atualizações por **webhook** (endpoint com validação de
  assinatura HMAC, idempotência por `externalId` e proteção contra replay)
  e por **polling agendado** (Spring Scheduler + ShedLock) como reforço
- Pipeline assíncrono: webhook → RabbitMQ → worker → normalização →
  deduplicação → categorização → persistência → evento `TransactionCreated`
- Retry com backoff exponencial, circuit breaker (Resilience4j), DLQ para
  mensagens com falha e reprocessamento manual
- Normalizar para um modelo único de `Transaction` (valor, moeda, data,
  descrição, merchant, tipo, status pendente/efetivada, origem)
- Tratar consentimento expirado, conexão revogada e erro do banco com
  estados explícitos (`ACTIVE`, `EXPIRED`, `REVOKED`, `ERROR`) e
  notificação ao usuário
- Notificações de gasto (e-mail e push/webhook), com regras configuráveis:
  gasto acima de X, categoria estourada, compra internacional, transação
  duplicada ou suspeita

# FUNCIONALIDADES
- Contas, cartões e saldos por instituição
- Transações: CRUD manual, importação, edição de categoria, tags, notas,
  anexos de comprovante, transações recorrentes e parceladas
- Categorização automática por regras (merchant/descrição) com aprendizado
  a partir das correções do usuário
- Orçamentos mensais por categoria, com alertas em 80% e 100%
- Metas financeiras e reserva de emergência
- Dashboard e relatórios: gasto por categoria, evolução mensal, fluxo de
  caixa, comparativo mês a mês, exportação CSV/PDF
- Transferências entre contas próprias sem contar como gasto
- Multi-moeda básico (opcional)

# MODELO DE DADOS (comece por aqui)
Proponha e documente o DER com, no mínimo: `users`, `refresh_tokens`,
`institutions`, `bank_connections`, `accounts`, `transactions`,
`categories`, `category_rules`, `budgets`, `goals`, `notifications`,
`webhook_events`, `audit_log`. Índices em `(user_id, booked_at)`,
`external_id` único por conexão e chaves estrangeiras com integridade.

# ESTRATÉGIA DE TESTES
**Unitários:** regras de domínio, casos de uso, categorização, cálculos
financeiros (arredondamento, parcelas, orçamentos).

**Integração:** repositórios e migrations com Testcontainers (Postgres,
Redis, RabbitMQ reais); nada de H2.

**Contrato/Integração externa:** WireMock simulando o agregador/bancos
(sucesso, timeout, 429, 500, payload inválido, consentimento revogado).

**E2E:** `@SpringBootTest(webEnvironment = RANDOM_PORT)` + RestAssured +
Testcontainers, cobrindo fluxos completos:
1. cadastro → login → refresh → logout
2. reuso de refresh token revogado
3. conectar banco → receber webhook → transação aparece → alerta disparado
4. webhook duplicado (idempotência) e com assinatura inválida
5. orçamento estourado gera notificação
6. usuário A não acessa dados do usuário B (403/404)
7. importação OFX com transações duplicadas

**Cobertura:** JaCoCo com gate no build:
- >= 85% de linhas e >= 75% de branches no geral
- >= 95% no módulo `auth` e nas regras financeiras do domínio
- Relatório HTML + XML publicado no CI; build falha se abaixo do mínimo

**Qualidade extra:** PIT (mutation score >= 70% nos módulos críticos),
ArchUnit para dependências entre módulos, testes de segurança básicos
(OWASP ZAP baseline opcional), testes de carga simples (k6 ou Gatling)
nos endpoints de listagem e no webhook.

# DOCKER E INFRAESTRUTURA
- `Dockerfile` multi-stage (build com Maven, runtime com JRE slim/
  distroless), usuário não-root, healthcheck
- `docker-compose.yml` com: app, postgres, redis, rabbitmq, prometheus,
  grafana, mailhog (e-mail em dev)
- Perfis Spring: `dev`, `test`, `prod`
- `.env.example` documentado; volumes persistentes para o Postgres
- Makefile com atalhos: `make up`, `make test`, `make e2e`, `make cover`

# CI/CD (GitHub Actions)
Pipeline: build → testes unitários → integração/E2E → JaCoCo gate →
análise estática (Checkstyle/SpotBugs ou Sonar) → scan de dependências e
imagem → build da imagem Docker → publicação (em tag).

# PADRÕES DE CÓDIGO
- Clean Code, SOLID, nomes de domínio em inglês, mensagens ao usuário
  i18n (pt-BR padrão)
- Commits no padrão Conventional Commits
- Sem lógica de negócio em controllers; sem entidades JPA vazando na API
- Records para DTOs; validação com Bean Validation
- Todo endpoint documentado no OpenAPI com exemplos

# FORMA DE TRABALHO (siga nesta ordem)
1. Antes de codar, apresente: arquitetura, DER, lista de endpoints,
   decisões de integração bancária e riscos. Aguarde minha aprovação.
2. Implemente por fases, uma por vez, cada uma com testes e critérios de
   aceite atendidos:
   - Fase 0: esqueleto, Docker Compose, Flyway, CI, JaCoCo
   - Fase 1: auth/JWT + usuários + testes E2E
   - Fase 2: contas, transações, categorias
   - Fase 3: integrações bancárias + webhooks + mensageria
   - Fase 4: orçamentos, alertas, relatórios
   - Fase 5: observabilidade, hardening, testes de carga
3. Ao fim de cada fase: rode a suíte completa, mostre o relatório de
   cobertura, liste o que ficou pendente e proponha a próxima fase.
4. Se algo for ambíguo ou depender de decisão minha (ex.: qual agregador
   usar), pergunte antes de assumir.
5. Nunca invente endpoints de bancos ou do agregador; se não tiver
   certeza da API real, diga e use um adapter com contrato simulado.

# ENTREGÁVEIS
Código-fonte, migrations, testes, `README.md` (setup em 5 minutos),
`docs/adr/`, coleção OpenAPI, diagrama de arquitetura (Mermaid),
`docs/security.md` e `docs/integrations.md`.

# DEFINIÇÃO DE PRONTO
- `docker compose up` sobe tudo sem passos manuais
- `mvn verify` passa com todos os testes e os gates de cobertura
- Nenhum segredo no repositório
- Fluxos E2E listados acima passando
- Documentação atualizada

# FRONTEND (TypeScript + React)
Construir a SPA do FinTrack em `/frontend`, consumindo a API `/api/v1`.

## Stack
- React 19 + TypeScript em modo `strict` (sem `any`; `noUncheckedIndexedAccess`)
- Vite (build e dev server), pnpm
- React Router (rotas protegidas e lazy loading por página)
- TanStack Query (cache, paginação, invalidação, retry) para dados do servidor
- Zustand só para estado de UI global (tema, sidebar); nada de duplicar
  dados do servidor em store
- React Hook Form + Zod (validação de formulários; schemas compartilham
  tipos com a API)
- Tailwind CSS + shadcn/ui (componentes acessíveis)
- Recharts para gráficos
- Tipos e client da API gerados a partir do OpenAPI do backend
  (`openapi-typescript` + `openapi-fetch`); nunca digitar DTOs à mão
- react-i18next (pt-BR padrão, en opcional); `Intl.NumberFormat` e
  `Intl.DateTimeFormat` para moeda e datas
- ESLint (typescript-eslint, jsx-a11y, react-hooks), Prettier, Husky +
  lint-staged

## Estrutura (feature-based)
```
src/
  app/            providers, router, query client
  features/
    auth/ accounts/ transactions/ budgets/ goals/
    integrations/ reports/ notifications/
      api/  components/  hooks/  schemas/  pages/
  shared/         ui/, lib/, hooks/, types/, config/
  tests/          setup, mocks (MSW), utilitários
```
Cada feature exporta apenas sua interface pública (`index.ts`);
imponha com `eslint-plugin-boundaries`.

## Autenticação no frontend
- Access token JWT **somente em memória** (nunca localStorage/sessionStorage)
- Refresh token em cookie `HttpOnly; Secure; SameSite=Strict`, definido
  pelo backend
- Interceptor: ao receber 401, faz uma única chamada de refresh (com fila
  para requisições concorrentes) e repete a original; se falhar, logout
  e redireciona para `/login`
- Sincronizar logout entre abas (`BroadcastChannel`)
- Rotas protegidas por `ProtectedRoute` e controle de UI por role
  (a autorização real continua no backend)
- Sem `dangerouslySetInnerHTML`; CSP restritiva no servidor web

## Telas
1. Login, cadastro, recuperação de senha
2. Dashboard: saldo consolidado, gastos do mês, gráfico por categoria,
   evolução mensal, últimas transações, alertas
3. Transações: tabela com filtros (período, conta, categoria, valor, texto),
   ordenação, paginação, edição inline de categoria, criação manual,
   importação de OFX/CSV (drag and drop com progresso e relatório de erros)
4. Contas e conexões bancárias: conectar via fluxo do agregador, status
   (`ACTIVE`/`EXPIRED`/`REVOKED`/`ERROR`), reconectar, revogar consentimento
5. Orçamentos e metas: barras de progresso, alertas em 80% e 100%
6. Relatórios: comparativo mensal, fluxo de caixa, exportação CSV/PDF
7. Notificações: central de alertas e preferências
8. Configurações: perfil, segurança (alterar senha, 2FA), exportar/excluir
   dados (LGPD)

## Qualidade de UX
- Estados de loading (skeleton), vazio e erro em toda tela
- Atualizações otimistas na recategorização, com rollback em erro
- Atualização de transações quase em tempo real (polling com TanStack
  Query ou SSE/WebSocket)
- Valores sempre formatados em BRL, com `tabular-nums` nas tabelas
- Mobile-first e responsivo; modo claro/escuro
- Acessibilidade WCAG 2.1 AA: foco visível, navegação por teclado, labels,
  contraste, `aria-live` nos alertas
- Performance: code splitting por rota, virtualização de listas longas
  (TanStack Virtual), meta de Lighthouse >= 90

## Testes do frontend
- **Unitários/componentes:** Vitest + React Testing Library + MSW
  (mock da API); testar comportamento, não implementação
- **Cobertura:** Vitest com v8 e gate no CI: >= 80% linhas e >= 70%
  branches; >= 90% em `features/auth` e nos utilitários de dinheiro/data
- **E2E:** Playwright (Chromium, Firefox, WebKit) contra o
  `docker compose` completo, cobrindo:
  1. cadastro → login → logout
  2. expiração do access token com refresh transparente
  3. refresh inválido leva ao login
  4. criar transação manual e vê-la no dashboard
  5. importar OFX com duplicatas
  6. estourar orçamento e ver o alerta
  7. conexão bancária expirada exibe o fluxo de reconexão
  8. usuário sem sessão não acessa rotas protegidas
- Testes de acessibilidade automatizados (`axe-core` no Playwright)
- Testes visuais (screenshots) opcionais nas telas principais
- `tsc --noEmit`, ESLint e testes devem passar antes de qualquer merge
