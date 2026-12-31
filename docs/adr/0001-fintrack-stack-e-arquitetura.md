# ADR-0001 — O FinTrack é um monólito modular hexagonal em Java 21/Spring Boot 4 com SPA React em `/frontend`

- **Status:** aceito (Arthur, 2026-12-12)
- **Complementado por:** [ADR-0002](0002-estrategia-de-testes.md), que absorve as mudanças M1–M13 (dinheiro como string no JSON, revogação com reserva no Postgres, Mailpit no lugar do MailHog, entre outras); onde divergirem, vale o ADR-0002
- **Data:** 2026-12-12
- **Origem:** pedido do Arthur em 2026-12-10 ([`docs/references/pedido-fintrack.md`](../references/pedido-fintrack.md)), com as decisões complementares do topo daquele arquivo
- **Depende de resposta do Arthur:** sim — as perguntas da seção 9 (agregador real, hospedagem, e-mail/push, cadastro aberto, retenção LGPD, entre outras). Nenhuma bloqueia a Fase 0: a Q5 foi respondida (Spring Boot 4 com Java 21).

## Contexto

O pedido (`pedido-fintrack.md`, seção «FORMA DE TRABALHO», item 1) exige, antes de qualquer código:
arquitetura, DER, lista de endpoints, decisões de integração bancária e riscos, aguardando aprovação.
Este ADR é essa entrega. Ele é caro de mudar depois porque fixa: o corte dos 9 módulos e as regras
de dependência (ArchUnit quebra o build), o esquema inicial do Flyway (migration aplicada não se
edita), o contrato `/api/v1` (o front gera tipos a partir dele) e a porta `BankConnector` (todo adapter
de banco depende dela).

Decisões do Arthur já tomadas (2026-12-10) e respeitadas aqui:

| # | Decisão | Efeito neste ADR |
|---|---|---|
| A1 | ADR antes da ficha da Fase 0 | Nenhuma ficha existe ainda; a Fase 0 nasce depois da aprovação deste ADR |
| A2 | `PluggyConnector` contra contrato **simulado** em WireMock | Nenhuma rota, payload ou formato de assinatura do Pluggy ou de banco é citado como real; o contrato é nosso, em `docs/integrations.md` |
| A3 | Só `Taskfile`, sem `Makefile` | `make up/test/e2e/cover` viram `task` (seção 6) |
| A4 | Frontend em `/frontend` neste repositório, a partir do fim da Fase 1 | Fases 0 e 1 são só backend até o fluxo de auth fechar |

O pedido deixa escolhas em aberto; a seção 1 recomenda uma para cada.

## Decisão

### 1. Stack

**Backend (obrigatória pelo pedido, fixada aqui):** Java 21 LTS, Spring Boot 4.x (decisão do Arthur em 2026-12-12, Q5; o pedido dizia 3.x),
Maven com wrapper (`./mvnw`), Spring Web/Data JPA/Security/Validation, PostgreSQL 16 + Flyway,
Redis 7, RabbitMQ 3.13+, MapStruct, Lombok (moderado), springdoc-openapi, Actuator + Micrometer +
Prometheus + Grafana, logs JSON (encoder Logback) com `correlationId`, Resilience4j, ShedLock.
Testes: JUnit 5, Mockito, AssertJ, Testcontainers, RestAssured, WireMock, JaCoCo, ArchUnit, PIT.
CI: GitHub Actions (`origin` já é GitHub).
(Data JPA e MapStruct: ver nota de 2026-12-29, D1 da Fase 2, no fim desta seção.)

**Frontend (obrigatória pelo pedido):** React 19 + TypeScript `strict` (+ `noUncheckedIndexedAccess`),
Vite, pnpm, React Router, TanStack Query/Virtual, Zustand (só UI), React Hook Form + Zod, Tailwind +
shadcn/ui, Recharts, `openapi-typescript` + `openapi-fetch`, react-i18next, ESLint
(typescript-eslint, jsx-a11y, react-hooks, `eslint-plugin-boundaries`), Prettier, Husky + lint-staged,
Vitest + RTL + MSW, Playwright + `axe-core`.

**Escolhas que o pedido deixou abertas:**

| Escolha | Recomendação | Porquê (uma linha) |
|---|---|---|
| Hash de senha | **Argon2id** (`Argon2PasswordEncoder`, m=19 MiB, t=2, p=1 — mínimo OWASP; calibrar para ~250 ms no host) | Memory-hard, primeira recomendação OWASP; BCrypt trunca em 72 bytes |
| Assinatura do JWT | **ES256** com `kid` no header | Chave e assinatura menores e verificação rápida; `kid` permite rotação sem derrubar sessões |
| Análise estática | **Checkstyle + SpotBugs + find-sec-bugs** no `mvn verify` | Roda local e no CI sem servidor nem conta externa; Sonar exige SonarQube/SonarCloud |
| Scan de dependências e imagem | **Trivy** (`fs` + `image`) | Uma ferramenta cobre as duas etapas do pipeline; Dependency-Check é lento e depende de chave da NVD |
| Teste de carga | **k6** (contêiner `grafana/k6`) | Script curto, roda via `docker`, sem build; exporta para o Prometheus que já existe |
| Tempo real no front | **Polling com TanStack Query** (`refetchInterval` 30 s na tela de transações, pausado com aba oculta) | `EventSource` não envia `Authorization`; polling funciona com o JWT em memória sem endpoint novo. SSE fica para ADR futuro se a latência incomodar |
| Rate limiting | **Bucket4j com Redis (Lettuce)** | Algoritmo testado, estado compartilhado entre instâncias, sem código próprio de token bucket |
| PDF de relatório | **OpenPDF** | Licença LGPL/MPL, API simples para tabela; evita licença AGPL do iText 7+ |
| Pseudo-IDs | **UUID** gerado na aplicação (v7 preferido, biblioteca fixada na ficha da Fase 0) | Não expõe contagem, permite gerar antes de persistir; v7 mantém localidade no índice |
| Layout do repositório | `backend/` (Maven, módulo único), `frontend/`, `docker-compose.yml` e `Taskfile.yml` na raiz | Separa o `case` de caminhos do `auto-test-runner` e as globs de ficha por stack |
| Pacote raiz | `com.fintrack` | Curto e neutro; trocar custa só antes da Fase 0 |
| Eventos entre módulos | Spring `ApplicationEvent` + **outbox próprio** (`outbox_events`) para o que precisa sobreviver a queda | Garantia de entrega sem framework novo além da stack obrigatória |
| Multi-moeda | Moeda gravada em todo valor; **sem conversão** na v1; relatórios agrupados por moeda | Cumpre «moeda explícita» sem depender de fonte de câmbio (confirmar em Q11) |

**Nota de 2026-12-29 (Arthur; origem: [Fase 2](../fases/fase-2.md), D1).** A persistência é `JdbcTemplate`, com SQL e mapeamento
escritos à mão, no lugar de Spring Data JPA e MapStruct. O pedido e este ADR dizem JPA e MapStruct, mas nenhum módulo os usou:
não há `@Entity`, repositório do Spring Data nem mapper gerado no código da Fase 1. Vale para todos os módulos.

- **Camadas:** R1 a R8 não mudam. O domínio segue sem Spring e sem `jakarta.persistence`, e os adaptadores `*Jdbc` ficam em
  `infrastructure`, atrás de porta de saída. A conversão entre linha, domínio e DTO é código comum. A parte de R3 sobre
  `@Entity` continua como barreira, embora hoje não haja o que ela pegue.
- **Lock otimista:** nada confere `version` sozinho. A escrita que depende dela traz `version = ?` no `WHERE` e
  `version = version + 1` no `SET`. Nenhuma linha alterada, com o registro ainda visível para quem pede, é 409 `conflict`.
- **Exclusão lógica:** não há `@SQLRestriction`. Todo SQL do produto sobre tabela «sd» filtra `deleted_at IS NULL` por extenso.
  As exceções alcançam de propósito o que foi excluído: a exclusão, a exportação e o expurgo da LGPD; a listagem
  administrativa de contas (M-0016); e a conferência de banco vazio do cadastro. Quem prova o filtro são os `*IT` e `*E2E`.
- **Colunas «aud»:** `created_at`, `updated_at` e `created_by` são gravadas pelo SQL do adaptador, com a hora do `Clock`.
- **`ddl-auto=validate`:** continua configurado e segue proibido `update`, mas sem `@Entity` ele não compara tabela nenhuma.
  Coluna errada aparece nos `*IT` do adaptador; índice e restrição, no `IndicesERestricoesIT`.
- **`spring-boot-starter-data-jpa`:** ainda está no `backend/pom.xml`, e esta nota não o retira.
- **Custo aceito:** esquecer o filtro ou a versão num SQL novo não dá erro de compilação.
- **Alternativa recusada:** JPA e MapStruct só nos módulos novos. Daria filtro e versão automáticos, ao preço de dois estilos de
  persistência no mesmo projeto.

### 2. Arquitetura

Monólito modular hexagonal, um processo Spring Boot, um banco. Pacotes `com.fintrack.<módulo>.<camada>`.

| Módulo | Responsabilidade | Publica (API pública / eventos) |
|---|---|---|
| `auth` | Login, tokens, refresh com rotação, reset de senha, rate limit, bloqueio progressivo | `AuthenticatedUser` (porta), `UserLoggedIn`, `RefreshTokenReuseDetected` |
| `users` | Perfil, roles, consentimentos LGPD, exportação e exclusão de dados | `UserQuery`, `UserRegistered`, `UserDeletionRequested` |
| `accounts` | Instituições, contas, cartões, saldos | `AccountQuery`, `AccountBalanceChanged` |
| `transactions` | Transações, tags, anexos, parcelas, recorrências, transferências, deduplicação | `TransactionQuery`, `TransactionCreated`, `TransactionRecategorized` |
| `categories` | Categorias, regras, categorização automática e aprendizado | `Categorizer` (porta), `CategoryRuleLearned` |
| `budgets` | Orçamentos mensais, metas, reserva de emergência | `BudgetThresholdReached` |
| `integrations` | `BankConnector`, conexões, webhooks, polling, pipeline RabbitMQ, importação OFX/CSV | `BankConnectionStatusChanged` |
| `notifications` | Regras de alerta, central de notificações, e-mail/webhook de saída | `NotificationSender` (porta) |
| `reports` | Dashboard, relatórios, exportação CSV/PDF (somente leitura) | — |
| `shared` | `Money`, `CurrencyCode`, `UserId`, paginação, `ProblemDetail`, correlation-id, auditoria | (kernel compartilhado, sem regra de negócio de módulo) |

Camadas de cada módulo: `api` (controllers, DTOs `record`, mappers MapStruct) → `application` (casos de
uso, portas de saída) → `domain` (entidades e regras em Java puro) ← `infrastructure` (JPA, Redis,
RabbitMQ, clientes HTTP, implementa as portas). (JPA e MapStruct: ver nota de 2026-12-29, D1 da Fase 2, na seção 1.)

**Regras ArchUnit (cada uma vira um teste em `backend/src/test/java/com/fintrack/architecture/`):**

| # | Regra |
|---|---|
| R1 | `..domain..` não depende de `org.springframework..`, `jakarta.persistence..`, `..api..`, `..application..`, `..infrastructure..` |
| R2 | `..application..` não depende de `..api..` nem de `..infrastructure..` |
| R3 | `..api..` não depende de `..infrastructure..`; nenhuma classe `@Entity` aparece em assinatura pública de `..api..` |
| R4 | Entre módulos, o acesso permitido é **somente** a `com.fintrack.<outro>.application.port.in..` (interfaces públicas) e `com.fintrack.<outro>.domain.event..` (eventos); qualquer outro pacote de outro módulo é proibido. `shared` é acessível a todos e não acessa nenhum módulo |
| R5 | Sem ciclo entre módulos (`slices().matching("com.fintrack.(*)..").should().beFreeOfCycles()`) |
| R6 | `reports` só lê (`*Query`); nenhum módulo depende de `reports` |
| R7 | Nenhum `double`/`float`/`Double`/`Float` em campo ou parâmetro de `..domain..` de `transactions`, `accounts`, `budgets`, `shared` |
| R8 | Controllers não injetam `Repository`; só casos de uso |

```mermaid
flowchart LR
  SPA["frontend (React SPA)"] -->|"/api/v1 + JWT"| API
  AGG["agregador (contrato simulado)"] -->|"webhook HMAC"| WH
  subgraph APP["backend (Spring Boot)"]
    API["api: controllers"] --> UC["application: casos de uso"]
    WH["integrations.api: webhook"] --> UC
    UC --> DOM["domain: regras, Money, eventos"]
    INFRA["infrastructure: JPA, Redis, AMQP, HTTP"] -.implementa portas.-> UC
    SCHED["poller (Scheduler + ShedLock)"] --> UC
    WK["workers AMQP"] --> UC
  end
  INFRA --> PG[("PostgreSQL 16")]
  INFRA --> RD[("Redis")]
  INFRA <--> MQ[("RabbitMQ")]
  INFRA -->|"BankConnector"| AGG
  INFRA -->|"SMTP"| MAIL["MailHog (dev)"]
  APP -->|"/actuator/prometheus"| PROM["Prometheus"] --> GRAF["Grafana"]
```

**Convenções transversais (testáveis):**

- Erro: `ProblemDetail` (RFC 7807) com `type = urn:fintrack:problem:<codigo>`, `title`, `status`,
  `detail`, `instance`, `correlationId` e, em validação, `errors[{field, message}]`. Códigos mínimos:
  `validation` 400, `unauthenticated` 401, `token-reused` 401, `forbidden` 403, `not-found` 404,
  `conflict` 409, `rate-limited` 429 (com `Retry-After`), `provider-unavailable` 503.
- Recurso de outro usuário responde **404** (não 403), para não revelar existência. 403 só para role insuficiente.
- Listagem: `page` (0-based), `size` (padrão 20, máx. 100), `sort=campo,asc|desc` com lista branca por
  recurso; resposta `{content: [...], page: {number, size, totalElements, totalPages}}`.
- Correlation-id: header `X-Correlation-Id` aceito (UUID) ou gerado, no MDC, no `ProblemDetail`, no
  header de mensagem AMQP e no `audit_log`.
- Logs: JSON; e-mail, CPF, número de conta/cartão, tokens e `Authorization` mascarados por conversor do
  Logback (teste: logar um DTO com esses campos não emite o valor).
- Dinheiro: `Money(BigDecimal amount, CurrencyCode currency)`; escala 4 no banco; operações com
  `RoundingMode.HALF_EVEN`; parcelamento distribui o resto na **primeira** parcela, e a soma das parcelas é
  sempre igual ao total; somar moedas diferentes lança exceção.
- Mês de orçamento e relatório: calculado no fuso do usuário (`users.timezone`, padrão
  `America/Sao_Paulo`), armazenado em UTC.
- Perfis Spring: `dev`, `test`, `prod`; `spring.jpa.hibernate.ddl-auto=validate` (o que ele confere hoje: nota de 2026-12-29, D1 da Fase 2, na seção 1); `spring.flyway.clean-disabled=true` em todos.
- Segredos só por variável de ambiente/Docker secret: `FINTRACK_JWT_PRIVATE_KEY`, `FINTRACK_JWT_KEY_ID`,
  `FINTRACK_CRYPTO_KEYS` (mapa `kid→chave AES-256`), `FINTRACK_CRYPTO_ACTIVE_KEY_ID`,
  `FINTRACK_WEBHOOK_SECRET_<PROVEDOR>`, `FINTRACK_AGGREGATOR_CLIENT_ID`/`_SECRET`, `SPRING_DATASOURCE_PASSWORD`,
  `SPRING_RABBITMQ_PASSWORD`, `SPRING_DATA_REDIS_PASSWORD`, `SPRING_MAIL_PASSWORD`. Só nomes entram em `.env.example`.

### 3. DER

Colunas comuns omitidas do diagrama, presentes em toda tabela marcada «aud»: `created_at timestamptz NOT NULL`,
`updated_at timestamptz NOT NULL`, `created_by uuid NULL` (nulo = sistema/integração), `version bigint NOT NULL`
(lock otimista). Marcadas «sd» têm também `deleted_at timestamptz NULL` (soft delete; `@SQLRestriction("deleted_at IS NULL")`;
sem JPA, o filtro é escrito em cada SQL: ver nota de 2026-12-29, D1 da Fase 2, na seção 1).
Todo valor monetário é `NUMERIC(19,4)` acompanhado de coluna `char(3)` com `CHECK (col ~ '^[A-Z]{3}$')`.
Toda data-hora é `timestamptz`; datas civis (mês de orçamento, data-alvo de meta) são `date`.
O diagrama e a tabela de índices abaixo têm diferenças na Fase 2 e na Fase 3: ver as notas de 2026-12-29 (D2 da Fase 2) e de 2026-12-30 (D2 da Fase 3), no fim desta seção.

```mermaid
erDiagram
  users ||--o{ refresh_tokens : "possui"
  users ||--o{ password_reset_tokens : "possui"
  users ||--o{ consents : "concede"
  users ||--o{ bank_connections : "possui"
  institutions ||--o{ bank_connections : "atende"
  institutions ||--o{ accounts : "emite"
  bank_connections ||--o{ accounts : "sincroniza"
  users ||--o{ accounts : "possui"
  accounts ||--o{ transactions : "contém"
  bank_connections ||--o{ transactions : "origina"
  categories ||--o{ transactions : "classifica"
  categories ||--o{ categories : "pai de"
  categories ||--o{ category_rules : "alvo de"
  categories ||--o{ budgets : "limita"
  users ||--o{ budgets : "define"
  users ||--o{ goals : "define"
  transactions ||--o{ transaction_tags : "marcada por"
  tags ||--o{ transaction_tags : "aplicada em"
  transactions ||--o{ attachments : "comprova"
  recurrences ||--o{ transactions : "gera"
  users ||--o{ notifications : "recebe"
  users ||--o{ alert_rules : "configura"
  bank_connections ||--o{ webhook_events : "recebe"
  users ||--o{ audit_log : "ator"

  users {
    uuid id PK
    citext email UK "único onde deleted_at IS NULL"
    text password_hash "Argon2id"
    text display_name
    text roles "text[]: USER, ADMIN"
    text status "ACTIVE, LOCKED, PENDING_DELETION"
    text locale "pt-BR"
    text timezone "America/Sao_Paulo"
    timestamptz email_verified_at
    bytea totp_secret_enc "v1.1, AES-GCM"
  }
  refresh_tokens {
    uuid id PK
    uuid user_id FK
    uuid family_id "índice; revogação em bloco"
    bytea token_hash UK "SHA-256 do token opaco"
    uuid parent_id FK "token anterior da cadeia"
    timestamptz expires_at
    timestamptz used_at "rotação: uso único"
    timestamptz revoked_at
    text revoked_reason "LOGOUT, ROTATED, REUSE_DETECTED"
  }
  password_reset_tokens {
    uuid id PK
    uuid user_id FK
    bytea token_hash UK
    timestamptz expires_at "30 min"
    timestamptz used_at
  }
  consents {
    uuid id PK
    uuid user_id FK
    text purpose "TERMS, DATA_PROCESSING, BANK_SHARING"
    text policy_version
    timestamptz granted_at
    timestamptz revoked_at
  }
  institutions {
    uuid id PK
    text name
    char ispb UK "8 dígitos, nulo se não houver"
    text logo_url
  }
  bank_connections {
    uuid id PK
    uuid user_id FK
    uuid institution_id FK
    text provider "AGGREGATOR, OFX_IMPORT, MANUAL"
    text provider_connection_ref "id do lado do provedor; UK com provider"
    text status "PENDING, ACTIVE, EXPIRED, REVOKED, ERROR"
    text status_reason
    bytea credentials_enc "AES-256-GCM, nonce 96 bits"
    text credentials_key_id "kid da chave"
    timestamptz consent_expires_at
    timestamptz last_synced_at
    timestamptz next_sync_at "índice parcial status=ACTIVE"
  }
  accounts {
    uuid id PK
    uuid user_id FK
    uuid bank_connection_id FK
    uuid institution_id FK
    text external_id "UK com bank_connection_id"
    text type "CHECKING, SAVINGS, CREDIT_CARD, INVESTMENT, CASH, OTHER"
    text name
    text number_masked "últimos 4"
    numeric balance "19,4"
    char balance_currency "ISO 4217"
    timestamptz balance_updated_at
    numeric credit_limit "19,4, só cartão"
    smallint closing_day
    smallint due_day
  }
  transactions {
    uuid id PK
    uuid user_id FK "denormalizado para tenancy e índice"
    uuid account_id FK
    uuid bank_connection_id FK
    text external_id "UK com bank_connection_id, inclui soft-deletadas"
    numeric amount "19,4, CHECK amount > 0"
    char currency "ISO 4217"
    text direction "DEBIT, CREDIT"
    text status "PENDING, POSTED"
    timestamptz booked_at
    text description
    text merchant_name
    uuid category_id FK
    text category_source "RULE, LEARNED, USER, NONE"
    text origin "MANUAL, OFX, CSV, AGGREGATOR"
    uuid transfer_group_id "par de transferência; fora de gasto"
    uuid installment_group_id
    smallint installment_number
    smallint installment_total
    uuid recurrence_id FK
    boolean international
    bytea fingerprint "hash conta+data+valor+descrição normalizada"
    uuid duplicate_of_id FK "suspeita entre origens"
    text notes
  }
  categories {
    uuid id PK
    uuid user_id FK "nulo = categoria do sistema"
    uuid parent_id FK "um nível"
    text name "UK com user_id e parent_id"
    text kind "EXPENSE, INCOME, TRANSFER"
  }
  category_rules {
    uuid id PK
    uuid user_id FK
    uuid category_id FK
    text match_field "MERCHANT, DESCRIPTION"
    text match_type "EQUALS, CONTAINS, STARTS_WITH; sem regex"
    text pattern "normalizado: minúsculas, sem acento"
    int priority
    text source "SYSTEM, USER, LEARNED"
    int hit_count
  }
  budgets {
    uuid id PK
    uuid user_id FK
    uuid category_id FK
    date month "dia 1; UK user+categoria+mês"
    numeric amount "19,4, CHECK > 0"
    char currency
  }
  goals {
    uuid id PK
    uuid user_id FK
    text kind "GOAL, EMERGENCY_FUND"
    text name
    numeric target_amount "19,4"
    numeric saved_amount "19,4"
    char currency
    date target_date
    uuid account_id FK "opcional"
  }
  tags {
    uuid id PK
    uuid user_id FK
    text name "UK com user_id"
  }
  transaction_tags {
    uuid transaction_id PK,FK
    uuid tag_id PK,FK
  }
  attachments {
    uuid id PK
    uuid transaction_id FK
    text storage_key
    text file_name "NOT NULL; nome dado pela pessoa, limpo, até 255"
    text content_type "lista branca: pdf, png, jpeg"
    bigint size_bytes
    bytea sha256
  }
  recurrences {
    uuid id PK
    uuid user_id FK
    uuid account_id FK
    text rrule "MONTHLY, WEEKLY, YEARLY + dia"
    numeric amount "19,4"
    char currency
    date next_occurrence
  }
  alert_rules {
    uuid id PK
    uuid user_id FK
    text type "AMOUNT_ABOVE, CATEGORY_EXCEEDED, INTERNATIONAL, DUPLICATE_SUSPECT"
    jsonb params "ex.: limite Money"
    text channels "text[]: IN_APP, EMAIL, WEBHOOK"
    boolean enabled
  }
  notifications {
    uuid id PK
    uuid user_id FK
    text type
    text title
    text body
    jsonb payload
    text dedupe_key "UK com user_id"
    timestamptz read_at
    text delivery_status "PENDING, SENT, FAILED"
  }
  webhook_events {
    uuid id PK
    text provider
    text external_event_id "UK com provider"
    uuid bank_connection_id FK "resolvido no processamento"
    timestamptz signed_at "timestamp da assinatura"
    timestamptz received_at
    jsonb payload "minimizado"
    text status "RECEIVED, PUBLISHED, PROCESSED, FAILED"
    int attempts
    text last_error
  }
  outbox_events {
    uuid id PK
    text aggregate_type
    uuid aggregate_id
    text event_type
    jsonb payload
    timestamptz occurred_at
    timestamptz published_at "índice parcial IS NULL"
  }
  audit_log {
    bigint id PK
    uuid actor_user_id "sem FK: sobrevive à exclusão"
    text action
    text entity_type
    uuid entity_id
    timestamptz occurred_at
    text correlation_id
    bytea ip_hash
    jsonb details "mascarado"
  }
```

Tabelas «aud»+«sd»: `users`, `bank_connections`, `accounts`, `transactions`, `categories`, `category_rules`,
`budgets`, `goals`, `tags`, `attachments`, `recurrences`, `alert_rules`. Só «aud»: `consents`, `notifications`,
`institutions`. Sem auditoria de linha (registros técnicos/imutáveis): `refresh_tokens`,
`password_reset_tokens`, `webhook_events`, `outbox_events`, `audit_log`, `shedlock`. A tabela `shedlock` segue o
esquema da biblioteca e não entra no diagrama.

**Índices e restrições obrigatórios (cada linha é verificável por teste de migration com Testcontainers):**

| Tabela | Índice / restrição |
|---|---|
| `transactions` | `(user_id, booked_at DESC)`; `(account_id, booked_at DESC)`; `(user_id, category_id, booked_at)`; `UNIQUE (bank_connection_id, external_id) WHERE external_id IS NOT NULL` (sem filtro de `deleted_at`: transação importada e apagada não volta); `(user_id, fingerprint)`; `CHECK (amount > 0)`; `CHECK ((installment_number IS NULL) = (installment_total IS NULL))` |
| `accounts` | `UNIQUE (bank_connection_id, external_id) WHERE external_id IS NOT NULL`; `(user_id) WHERE deleted_at IS NULL` |
| `bank_connections` | `UNIQUE (provider, provider_connection_ref)`; `(next_sync_at) WHERE status = 'ACTIVE'` |
| `refresh_tokens` | `UNIQUE (token_hash)`; `(family_id)`; `(user_id, expires_at)` |
| `webhook_events` | `UNIQUE (provider, external_event_id)`; `(status, received_at)` |
| `budgets` | `UNIQUE (user_id, category_id, month) WHERE deleted_at IS NULL`; `CHECK (extract(day FROM month) = 1)` |
| `notifications` | `UNIQUE (user_id, dedupe_key)`; `(user_id, read_at, created_at DESC)` |
| `category_rules` | `(user_id, priority)` |
| `users` | `UNIQUE (email) WHERE deleted_at IS NULL` |
| `audit_log` | `(entity_type, entity_id)`; `(actor_user_id, occurred_at)`; papel da aplicação sem `UPDATE`/`DELETE` nesta tabela |
| todas as FKs | `ON DELETE RESTRICT` (exclusão é soft delete; o expurgo LGPD apaga em ordem explícita) |

**Nota de 2026-12-29 (Arthur; origem: [Fase 2](../fases/fase-2.md), D2).** As tabelas da Fase 2 diferem do diagrama nestes pontos.
O que não está aqui segue o diagrama. Onde a coluna não tem nome abaixo, a ficha da migration o fixa.

| Tabela | Diferença | Motivo |
|---|---|---|
| `transaction_tags` | ganha `user_id` | a exportação da LGPD, e os testes dela e do expurgo, acham as tabelas da pessoa pela coluna `user_id`; sem ela, a tabela ficaria de fora sem aviso |
| `attachments` | ganha `user_id` | o mesmo |
| `attachments` | ganha `file_name`, `text NOT NULL` (acréscimo do Arthur em 2026-12-30; [M-0057](../mudancas/M-0057-comprovantes-de-transacao.md), G7) | devolver o comprovante com o nome que a pessoa deu; sem a coluna, todo download seria «anexo.pdf», a alternativa recusada. Guarda o nome já limpo pela aplicação, com até 255 pontos de código; serve só para exibir, nunca para montar caminho no disco |
| `accounts` | ganha `opening_balance` | o saldo é a abertura mais as transações efetivadas; sem guardar a abertura, não há como conferi-lo nem corrigi-lo |
| `accounts` | `bank_connection_id` e `external_id` só na Fase 3 | dependem de `bank_connections`, que nasce lá |
| `transactions` | `bank_connection_id`, `external_id` e `fingerprint` só na Fase 3 | servem para reconhecer transação importada, e a importação é de lá |
| `transactions` | ganha a data da ocorrência da recorrência | com `recurrence_id`, permite ao banco impedir que o job crie a mesma ocorrência duas vezes |
| `recurrences` | ganha direção, descrição, estabelecimento, categoria e data de fim | o job cria a transação a partir da recorrência; sem esses dados não há o que lançar, nem quando parar |

- **Índices:** os que usam as colunas adiadas chegam com elas, na Fase 3: os dois `UNIQUE (bank_connection_id, external_id)` e
  `(user_id, fingerprint)`. Os demais da tabela acima valem na criação de cada tabela.
- **Para a Fase 3:** ela acrescenta colunas a tabelas com dados, e o `MigracaoSobreDadosIT` (ADR-0002, 4.5) passa a cobri-las. As
  transações gravadas antes não terão `fingerprint`; a ficha que o criar diz o que fazer com elas.
- **Alternativa recusada:** o diagrama ao pé da letra. A LGPD pediria consulta especial para duas tabelas, a recorrência não
  teria o que lançar, e as colunas de conexão nasceriam sem a tabela a que se referem.

**Nota de 2026-12-30 (Arthur; origem: [Fase 3](../fases/fase-3.md), D2).** As tabelas da Fase 3 diferem do diagrama nestes pontos. O que não
está aqui segue o diagrama e a nota anterior. Onde a coluna não tem nome abaixo, a ficha da migration o fixa.

| Tabela | Diferença | Motivo |
|---|---|---|
| `bank_connections` | `provider` guarda o id do conector (hoje, só `simulado`), e não `AGGREGATOR`, `OFX_IMPORT` ou `MANUAL` | trocado o agregador, a conexão antiga não pode ser enviada ao novo; arquivo e lançamento manual não são conexão |
| `bank_connections` | ganha as colunas da sincronização: `sync_token` e o prazo dele, `sync_again`, e as que limitam os pedidos e contam falhas seguidas e itens pulados | uma busca por vez em cada conexão, sem perder o aviso que chega no meio |
| `accounts` | além de `bank_connection_id` e `external_id`, ganha o saldo informado pelo banco | a conta conectada mostra o saldo do banco, com a abertura ajustada para a soma continuar fechando |
| `transactions` | **não** ganha `fingerprint` | a comparação entre origens é feita na hora, entre as da mesma conta e dia; nada a preencher nas da Fase 2, e editar a descrição não deixa hash velho |
| `transactions` | ganha a marca de suspeita dispensada e a de retirada pelo provedor | dispensar é definitivo; a pendente que sumiu do banco não é a que a pessoa apagou, e volta se ele a reenviar |
| `webhook_events` | ganha `user_id`, nulo até se achar a conexão, e o estado `IGNORED`; `payload` guarda só id, tipo, referência e instante | sem `user_id`, a exportação da LGPD a deixaria de fora sem aviso; evento de conexão desconhecida termina sem ir à DLQ |
| `dead_letters` | tabela nova: fila, ids, `user_id` quando conhecido, classe do erro e tentativas, sem texto de exceção | o administrador vê e reprocessa o que falhou; a fila do RabbitMQ não se consulta por id |
| `imports` | tabela nova: o pedido, os bytes até o fim do processamento e o relatório | a queda da aplicação não perde o arquivo enviado |

- **Índices:** sai o `(user_id, fingerprint)`. Entram o único `(account_id, external_id)` das transações sem conexão, também com as
  excluídas, e o único de uma conexão `PENDING` por pessoa, provedor e instituição, com a instituição nula contando como igual. Os
  dois `UNIQUE (bank_connection_id, external_id)` chegam como a tabela acima manda.
- **O que esta nota substitui:** na nota da D2 da Fase 2, tudo o que adia `fingerprint` para a Fase 3.
- **Alternativa recusada:** o diagrama ao pé da letra. Arquivo e lançamento manual fingiriam ser conexão, e toda transação da
  Fase 2 pediria preenchimento.

### 4. Endpoints `/api/v1`

Todo endpoint exige JWT, salvo os marcados «público». Todo recurso é filtrado por `user_id` do token.
A Fase 3 acrescenta uma rota e um filtro: ver nota de 2026-12-30, no fim desta seção.

| Método | Rota | Módulo | Fase |
|---|---|---|---|
| GET | `/actuator/health`, `/actuator/prometheus` (porta de gestão separada) | infra | 0 |
| GET | `/v3/api-docs`, `/swagger-ui.html` (só `dev`/`test`) | infra | 0 |
| POST | `/api/v1/auth/register` «público» | auth | 1 |
| POST | `/api/v1/auth/login` «público», rate-limited | auth | 1 |
| POST | `/api/v1/auth/refresh` «público», lê cookie `fintrack_rt` | auth | 1 |
| POST | `/api/v1/auth/logout` | auth | 1 |
| POST | `/api/v1/auth/password/forgot` «público», sempre 202 | auth | 1 |
| POST | `/api/v1/auth/password/reset` «público» | auth | 1 |
| GET, PATCH | `/api/v1/users/me` | users | 1 |
| PUT | `/api/v1/users/me/password` | auth (era users; ver nota de 2026-12-26) | 1 |
| GET, POST | `/api/v1/users/me/consents`; DELETE `/api/v1/users/me/consents/{purpose}` | users | 1 |
| POST | `/api/v1/users/me/data-exports` (202); GET `/api/v1/users/me/data-exports/{id}` | POST: auth (era users; ver nota de 2026-12-29, M-0034); GET: users | 1 |
| DELETE | `/api/v1/users/me` (202, exclusão LGPD) | auth (era users; ver nota de 2026-12-29) | 1 |
| GET | `/api/v1/admin/users` (ADMIN) | users | 1 |
| GET | `/api/v1/institutions` | accounts | 2 |
| GET, POST | `/api/v1/accounts`; GET, PATCH, DELETE `/api/v1/accounts/{id}` | accounts | 2 |
| GET, POST | `/api/v1/transactions` (filtros: `from`, `to`, `accountId`, `categoryId`, `minAmount`, `maxAmount`, `q`, `status`, `direction`, `tag`); POST aceita `installments` | transactions | 2 |
| GET, PATCH, DELETE | `/api/v1/transactions/{id}` | transactions | 2 |
| PUT | `/api/v1/transactions/{id}/category` (alimenta o aprendizado) | transactions | 2 |
| POST, GET, DELETE | `/api/v1/transactions/{id}/attachments`, `/api/v1/transactions/{id}/attachments/{attachmentId}` | transactions | 2 |
| GET | `/api/v1/tags` | transactions | 2 |
| POST | `/api/v1/transfers` (cria o par débito/crédito) | transactions | 2 |
| GET, POST | `/api/v1/recurrences`; PATCH, DELETE `/api/v1/recurrences/{id}` | transactions | 2 |
| GET, POST | `/api/v1/categories`; PATCH, DELETE `/api/v1/categories/{id}` | categories | 2 |
| GET, POST | `/api/v1/category-rules`; PATCH, DELETE `/api/v1/category-rules/{id}` | categories | 2 |
| GET | `/api/v1/integrations/providers` | integrations | 3 |
| POST | `/api/v1/bank-connections` (inicia conexão; devolve o que o contrato simulado definir para o widget do agregador) | integrations | 3 |
| GET | `/api/v1/bank-connections`; GET `/api/v1/bank-connections/{id}` | integrations | 3 |
| POST | `/api/v1/bank-connections/{id}/sync` (rate-limited); POST `/api/v1/bank-connections/{id}/reconnect` | integrations | 3 |
| DELETE | `/api/v1/bank-connections/{id}` (revoga consentimento) | integrations | 3 |
| POST | `/api/v1/imports` (multipart OFX/CSV, 202); GET `/api/v1/imports/{id}` (relatório: novas, duplicadas, erros por linha) | integrations | 3 |
| POST | `/api/v1/webhooks/{provider}` «público», HMAC | integrations | 3 |
| GET | `/api/v1/admin/dead-letters`; POST `/api/v1/admin/dead-letters/{id}/replay` (ADMIN) | integrations | 3 |
| GET, POST | `/api/v1/budgets`; GET, PATCH, DELETE `/api/v1/budgets/{id}` (GET traz consumo e %) | budgets | 4 |
| GET, POST | `/api/v1/goals`; PATCH, DELETE `/api/v1/goals/{id}` | budgets | 4 |
| GET | `/api/v1/notifications`; PUT `/api/v1/notifications/{id}/read`; POST `/api/v1/notifications/read-all` | notifications | 4 |
| GET, POST | `/api/v1/alert-rules`; PATCH, DELETE `/api/v1/alert-rules/{id}` | notifications | 4 |
| GET, PUT | `/api/v1/notification-preferences` | notifications | 4 |
| GET | `/api/v1/reports/dashboard` | reports | 4 |
| GET | `/api/v1/reports/spending-by-category`, `/monthly-evolution`, `/cash-flow`, `/month-comparison` (prefixo `/api/v1/reports`) | reports | 4 |
| GET | `/api/v1/reports/{report}/export?format=csv\|pdf` | reports | 4 |
| POST, DELETE | `/api/v1/auth/2fa` (setup/verify/disable) | auth | v1.1 |

Cookie do refresh: `fintrack_rt`, `HttpOnly; Secure; SameSite=Strict; Path=/api/v1/auth`. Access token no corpo
da resposta de `login`/`refresh`, nunca em cookie legível nem em storage do browser.

**Nota de 2026-12-26 (Arthur; origem: [M-0012](../mudancas/M-0012-perfil-e-troca-de-senha.md), decisão 2).** A rota
`PUT /api/v1/users/me/password` mantém o endereço, mas o controller e o caso de uso moram em `auth`: a troca encerra
sessões e links de redefinição, emite sessão nova com o cookie `fintrack_rt` e usa o bloqueio de tentativas, tudo de
`auth`. Em `users`, o controller teria de conhecer token e cookie, duplicando código, e `users` depender de `auth`
fecharia um ciclo (R4/R5), já que `auth` depende de `users`. O dado (a senha) continua de `users`, alterado só pela
porta de entrada dele. Alternativa recusada: controller em `users` com porta implementada por `auth`.

**Nota de 2026-12-29 (Arthur; origem: [M-0015](../mudancas/M-0015-exclusao-da-conta.md), decisão 2).** Pelo mesmo motivo,
`DELETE /api/v1/users/me` mantém o endereço, mas o controller e o caso de uso do pedido moram em `auth`: a exclusão confere a
senha com limite de tentativas, encerra as sessões e apaga o cookie. O dado continua de `users`, que marca a conta pela porta
de entrada dele e é dono do expurgo; `auth` apaga as suas tabelas ao ouvir o evento de `users`. Alternativa recusada:
rota em `users`, sem pedir a senha.

**Nota de 2026-12-29 (Arthur; origem: [M-0034](../mudancas/M-0034-senha-atual-no-pedido-de-exportacao.md), decisão 2).** Pelo
mesmo motivo, `POST /api/v1/users/me/data-exports` mantém o endereço, mas o controller e o caso de uso do pedido moram em
`auth`: o pedido passa a exigir a senha atual, para que um access token roubado não baste para baixar os dados, e usa o mesmo
limite de tentativas da troca de senha e da exclusão. O pedido e o dado continuam de `users`, que o grava pela porta de
entrada dele, e o `GET /api/v1/users/me/data-exports/{id}` fica em `users`, só com o bearer. Alternativa recusada: `POST` em
`users` com porta implementada por `auth`, já recusada na nota da M-0012.

**Nota de 2026-12-30 (Arthur; origem: [Fase 3](../fases/fase-3.md), D2).** Para a pessoa resolver a transação que parece repetida entre origens,
entram o filtro `duplicate` em `GET /api/v1/transactions` e a rota `DELETE /api/v1/transactions/{id}/duplicate-suspicion` (204),
que dispensa a suspeita; as duas em `transactions`, Fase 3. Apagar uma das duas usa o `DELETE` que já existe.

### 5. Integração bancária

Adaptadores, portas, webhook e filas mudam na Fase 3: ver as duas notas de 2026-12-30, no fim desta seção.

**Premissa (A2 e pedido, item 5 da «FORMA DE TRABALHO»):** não sabemos com certeza a API real do Pluggy
nem de nenhum banco. O `PluggyConnector` é escrito contra um **contrato simulado** que nós definimos em
`docs/integrations.md` e servimos com WireMock (`backend/src/test/resources/wiremock/aggregator/`). Quando o
Arthur escolher o agregador (Q1), o contrato real substitui o simulado **dentro do adapter**; domínio, fila e
tabelas não mudam. Nenhuma rota, campo ou esquema de assinatura do provedor real é dado como fato neste ADR.

**Porta (domínio, `com.fintrack.integrations.domain.port`):**

```java
public interface BankConnector {
    ProviderId provider();
    ConnectionStart startConnection(UserId user, InstitutionRef institution);
    ConnectionStatus fetchStatus(BankConnectionRef connection);
    List<ExternalAccount> fetchAccounts(BankConnectionRef connection);
    TransactionPage fetchTransactions(BankConnectionRef connection, Instant since, Cursor cursor);
    void revoke(BankConnectionRef connection);
}
```

Erros da porta são tipados: `ConsentExpiredException` → `EXPIRED`, `ConsentRevokedException` → `REVOKED`,
`ProviderUnavailableException` (timeout, 5xx, 429) → retry, `InvalidPayloadException` → DLQ sem retry.

| Adapter | Fonte | Observação |
|---|---|---|
| `PluggyConnector` | agregador, contrato simulado | Resilience4j: `CircuitBreaker` + `TimeLimiter` + `RateLimiter` por provedor; credenciais de cliente via env |
| `OfxImportConnector` | arquivo OFX/CSV enviado | `external_id` = hash de `(BANKID, ACCTID, FITID)`; CSV sem id usa `fingerprint` e marca duplicata em vez de inserir |
| `ManualConnector` | entrada manual | Conexão `MANUAL` única por usuário; `external_id` nulo |

PDF de fatura fica **fora** da v1 (Q12): parser por banco é frágil e não há especificação.

**Webhook** (`POST /api/v1/webhooks/{provider}`), na ordem, cada passo com teste:

1. Lê o corpo cru (limite 256 KiB; acima → 413).
2. Verifica assinatura HMAC-SHA256 com `FINTRACK_WEBHOOK_SECRET_<PROVEDOR>`, comparação em tempo constante.
   No contrato simulado: header `X-Signature: t=<epoch>,v1=<hex(HMAC(secret, t + "." + corpo))>`. Inválida → 401, nada persiste.
3. Anti-replay: `|agora − t| > 5 min` → 401.
4. Idempotência: `INSERT ... ON CONFLICT (provider, external_event_id) DO NOTHING` em `webhook_events`; duplicado → 200 sem republicar.
5. Mesma transação grava `outbox_events`; responde 202. O relay do outbox publica no RabbitMQ e marca `PUBLISHED`.

**Polling de reforço:** `@Scheduled` a cada 15 min com ShedLock (JDBC, tabela `shedlock`); seleciona conexões
`ACTIVE` com `next_sync_at <= now()` em lotes e publica `SyncRequested` no mesmo pipeline. Sync manual
(`/sync`) usa o mesmo caminho, limitado a 1 por conexão a cada 5 min.

**Pipeline RabbitMQ:**

| Item | Valor |
|---|---|
| Exchange | `fintrack.integrations` (topic) |
| Filas | `integrations.webhook-received`, `integrations.sync-requested` |
| DLX / DLQ | `fintrack.integrations.dlx` → `<fila>.dlq` |
| Worker | normaliza para `Transaction` → deduplica (`UNIQUE (bank_connection_id, external_id)` + `fingerprint` entre origens) → categoriza (`Categorizer`) → persiste → `outbox_events` com `TransactionCreated` |
| Retry | Spring Retry no listener: 5 tentativas, backoff exponencial 1 s ×2 até 30 s, com jitter; esgotou → `RejectAndDontRequeue` → DLQ |
| Circuit breaker | Resilience4j por provedor (janela 20 chamadas, abre com 50% de falha, meia-abertura em 60 s); aberto → `ProviderUnavailableException` → retry/DLQ |
| Garantia | at-least-once; idempotência pelas UKs; `messageId` = id do `webhook_events`/`outbox_events`; `correlationId` no header |
| Reprocessamento | `POST /api/v1/admin/dead-letters/{id}/replay` (ADMIN) republica na fila de origem e grava `audit_log` |
| Pendente → efetivada | mesmo `external_id` atualiza `status` para `POSTED`; não cria linha nova |

**Estados da conexão** (`bank_connections.status`):

```mermaid
stateDiagram-v2
  [*] --> PENDING: POST /bank-connections
  PENDING --> ACTIVE: consentimento confirmado
  PENDING --> ERROR: falha na criação
  PENDING --> REVOKED: usuário revoga ou provedor informa
  ACTIVE --> EXPIRED: ConsentExpired / consent_expires_at
  ACTIVE --> REVOKED: usuário revoga ou provedor informa
  ACTIVE --> ERROR: erro não transitório após retries
  EXPIRED --> ACTIVE: reconnect
  EXPIRED --> REVOKED: usuário revoga ou provedor informa
  ERROR --> ACTIVE: reconnect ou sync bem-sucedido
  ERROR --> EXPIRED: prazo do consentimento vencido
  ERROR --> REVOKED: usuário revoga ou provedor informa
  REVOKED --> [*]
```

Toda transição publica `BankConnectionStatusChanged`; `notifications` cria notificação (dedupe por
`connection_id + status`). `EXPIRED`/`REVOKED` param o polling. Revogação apaga `credentials_enc`.
(Quatro transições e o momento de apagar a credencial: ver as notas de 2026-12-30, no fim desta seção.)

**Criptografia em repouso:** `credentials_enc` com AES-256-GCM, nonce aleatório de 96 bits por gravação,
`credentials_key_id` aponta a chave em `FINTRACK_CRYPTO_KEYS` (fora do banco). Rotação: chave nova vira ativa,
job regrava com a nova; leitura aceita qualquer `kid` conhecido.

**Nota de 2026-12-30 (Arthur; origem: [Fase 3](../fases/fase-3.md), D1): o adaptador se chama `simulado`.** Onde esta seção diz
`PluggyConnector`, leia-se o conector `simulado`, no pacote `integrations.infrastructure.aggregator.simulado`.

- **O que é:** um conector HTTP de verdade contra o contrato de [`docs/integrations.md`](../integrations.md), servido por WireMock.
  Os stubs dos testes e os do serviço do compose são os **mesmos** arquivos.
- **Por quê:** a Q1 segue aberta, e um nome de provedor sugeriria um contrato que ninguém conferiu. Com HTTP, prazos, circuito,
  autenticação e tradução de erro ficam provados antes do conector real.
- **Escolha:** `FINTRACK_AGGREGATOR_PROVIDER`; vazia, não há agregador, em nenhum perfil. No perfil `prod`, o `simulado` só parte com
  `FINTRACK_AGGREGATOR_ALLOW_SIMULATED=true`. O `task up` segue sem agregador; quem o liga é o `task up:simulado`.
- **Troca:** só o pacote do adaptador conhece rota, campo e código do provedor. Trocar mexe nele, na configuração e nos testes dele.
- **Alternativa recusada:** simulado dentro da aplicação, sem HTTP. Um contêiner a menos, mas a parte difícil do conector real
  ficaria por fazer.

**Nota de 2026-12-30 (Arthur; origem: [Fase 3](../fases/fase-3.md), D2): portas, arquivo, webhook e filas.** A forma das portas é a da seção 3.1 da
fase, que substitui a interface acima.

- **`BankConnector`:** `startConnection` recebe o **nosso** id da conexão, a instituição e o endereço de volta, sem dado da pessoa;
  `fetchStatus` devolve o estado e o prazo do consentimento; as consultas recebem a referência com a credencial já aberta. Os
  quatro erros não mudam, e nenhum outro atravessa a porta.
- **`WebhookVerifier`:** porta nova, também do adaptador. Confere a assinatura e devolve id do evento, tipo, referência e instante.
- **Arquivo:** OFX e CSV entram pela porta `StatementParser`, e não por conexão. Não há `OfxImportConnector` nem `ManualConnector`.
  O id externo do OFX segue o hash acima. O do CSV é o hash de conta, dia no fuso da pessoa, valor, direção, descrição normalizada e
  posição entre as iguais.
- **Entre origens:** sem `fingerprint`. A parecida entra, conta no saldo e fica marcada até a pessoa resolver.
- **Webhook:** só avisa; nenhuma transação nasce do corpo dele. A ordem e as respostas são as da seção 5.3 da fase, que acrescenta
  aos passos acima 404 (provedor desconhecido ou inativo), 429 (recusas de assinatura demais no IP), 400 (corpo assinado, mas
  ilegível) e 503 (banco fora). O segredo anterior vale durante a rotação.
- **Filas:** entra a `integrations.import-requested`, com a sua `.dlq`. Os eventos de domínio saem na exchange `fintrack.events`, que
  pode não ter assinante. As 5 tentativas são ao todo: a primeira e 4 repetições.
- **Revogação:** a conexão vira `REVOKED` e para na hora, mas a credencial só é apagada quando o provedor confirma a revogação ou, sem
  resposta, em 24 h: sem ela não haveria como revogar do lado dele.
- **Alternativa recusada:** a porta ao pé da letra. Arquivo e lançamento manual teriam métodos que não fazem nada, e o id da pessoa
  iria ao provedor sem necessidade.

**Nota de 2026-12-30 (sob autorização do Arthur; origem: [M-0068](../mudancas/M-0068-webhook-do-provedor.md), G3 e G4): estado e instante
do webhook.** No passo 5 acima, quem passa o evento de `RECEIVED` a `PUBLISHED` é o **consumidor**, na primeira entrega, e não o
relay. E o `WebhookVerifier` devolve também o instante assinado, que preenche `signed_at`.

- **Por quê:** o relay serve a todos os módulos e não conhece `webhook_events`.
- **Custo aceito:** o aviso já enviado e ainda parado na fila aparece como `RECEIVED`.
- **Alternativa recusada:** o relay atualizar a tabela, o que levaria `integrations` para dentro de `shared.outbox`.

**Nota de 2026-12-30 (Arthur; origem: [Fase 3](../fases/fase-3.md), M-0059 e M-0069): estados da conexão.** O diagrama acima ganha
quatro transições: `PENDING`, `EXPIRED` e `ERROR` → `REVOKED`, e `ERROR` → `EXPIRED` quando o prazo do consentimento vence. `REVOKED`
segue final, e transição fora do diagrama segue sendo exceção.

- **Por quê:** a pessoa pode desconectar, retirar o consentimento ou excluir a conta com a conexão em qualquer estado, e só `ACTIVE`
  chegava a `REVOKED`. E o prazo corre também em `ERROR`: sem a transição, a tela mostraria falha onde é preciso novo consentimento.
- **Alternativa recusada:** o diagrama como estava. Desconectar uma conexão com falha ou vencida seria recusado, e a credencial dela
  ficaria guardada.

**Nota de 2026-12-30 (Arthur; origem: [M-0062](../mudancas/M-0062-leitores-de-ofx-e-csv.md), decisão 6): `FITID` repetido no arquivo.**
O id externo do OFX continua sendo o hash de banco, conta e `FITID`. Quando o mesmo `FITID` aparece de novo **no mesmo arquivo com outro
conteúdo** (data, valor ou textos), o hash ganha o número de ordem da repetição (2, 3…). A repetição idêntica segue recusada, como
erro da linha.

- **Por quê:** um banco pode dar o mesmo código a lançamentos diferentes, como uma compra e o IOF dela. Sem o número, o segundo
  gasto ficaria fora do saldo.
- **Custo aceito:** se o banco trocar a ordem dos repetidos entre dois arquivos, um pode ser tomado pelo outro.
- **Alternativa recusada:** erro em toda repetição. A pessoa teria de lançar o gasto à mão.

### 6. Mapeamento para o `Taskfile.yml`

| Pedido (`make`) / pendência do `TODO.md` | `task` | O que roda |
|---|---|---|
| `make up` | `task up` | `docker compose up -d --wait` (app, postgres, redis, rabbitmq, prometheus, grafana, mailhog) |
| — | `task down` | `docker compose down` **sem** `-v` (volumes ficam; apagar volume é do Arthur) |
| `make test` | `task test` | testes de unidade e ArchUnit (surefire), sem contêiner |
| — | `task test:it` | integração com Testcontainers (failsafe, `*IT`) |
| `make e2e` | `task test:e2e` | E2E do backend (`*E2E`, RestAssured + Testcontainers) |
| `make cover` | `task cover` | `./mvnw -f backend/pom.xml verify` com `jacoco:check`; imprime o caminho do HTML |
| Definição de pronto (`mvn verify`) | `task verify` | suíte inteira + gates (JaCoCo, Checkstyle, SpotBugs) |
| pendente `task lint` | `task lint` | Checkstyle + SpotBugs; após a Fase 1 também `pnpm lint` e `tsc --noEmit` |
| pendente `task build` | `task build` | `./mvnw package -DskipTests`; após a Fase 1 também `pnpm build` |
| pendente `task test:filtro` | `task test:filtro -- <Classe>` | `-Dtest=<Classe>` |
| pendente `task dev` | `task dev` | `task up` da infra + `spring-boot:run` com perfil `dev` |
| pendente `task db:migrate` | `task db:migrate` | Flyway contra o Postgres do compose local |
| pendente `task test:web` | `task test:web` | Vitest com cobertura v8 (a partir do fim da Fase 1) |
| pendente `task test:web:filtro` | `task test:web:filtro -- <arquivo>` | `vitest related` |
| — | `task test:web:e2e` | Playwright (3 navegadores) + `axe-core` contra o compose |
| — | `task api:export` / `task web:api` | exporta o OpenAPI do backend / gera `openapi-typescript` no front |
| — | `task mutation` | PIT em `auth`, `shared.money`, `transactions.domain`, `budgets.domain` |
| — | `task scan` | Trivy `fs` + `image` |
| — | `task image` | `docker build` multi-stage |
| — | `task load` | k6 em `GET /transactions` e no webhook |
| `task check` (já existe) | `task check` | passa a rodar `hooks:test` + `lint` + `test` (+ `test:web` após a Fase 1) |

Continuam pendentes, fora desta stack: `task contracts:propagate` e `task limpar` (kits não instalados).

### 7. Fases

Cada fase vira uma ou mais fichas `M-NNNN`. Dono de cada passo, sempre: `qa-tester` escreve a ficha e os
testes vermelhos; `implementador` escreve o código dentro de `arquivos:`; `docs-writer` atualiza README,
`docs/security.md` e `docs/integrations.md`. Todo prompt dessas delegações leva o bloco de
[`docs/references/subagent-checklist.md`](../references/subagent-checklist.md), mais as regras próprias da fase
(última coluna).

| Fase | Entrega | Critério de pronto (comando que passa) | Regras que a fase precisa carregar no prompt |
|---|---|---|---|
| 0 | Esqueleto `backend/`, compose completo, Flyway `V1` vazia de domínio + `shedlock`/`outbox_events`, ArchUnit R1–R8, JaCoCo gate, CI, `Dockerfile` não-root com healthcheck | `task up` sobe tudo e `/actuator/health` = UP; `task verify` verde; CI verde no PR | checklist 2, 6, 7; `ddl-auto=validate`; `flyway clean` desabilitado |
| 1 | `auth` + `users`: cadastro, login, refresh com rotação e detecção de reuso, logout, reset, rate limit, LGPD (consentimento, exportação, exclusão); ao fim, esqueleto do `/frontend` com telas de login/cadastro/recuperação | `task test:e2e` com fluxos E2E 1, 2 e 6 verdes; `task cover` ≥ 95% em `auth`; `task mutation` ≥ 70% em `auth`; `task test:web` verde | checklist 5, 7; 404 para recurso alheio; nenhum token em storage do browser |
| 2 | `accounts`, `transactions`, `categories`: CRUD, filtros, parcelas, transferências, recorrências, tags, anexos, categorização por regra e aprendizado; telas de transações e contas | E2E 6 estendido a contas/transações; testes de `Money` e parcelas; `task cover` ≥ 95% em `shared.money` e `transactions.domain`; `task test:web` verde | R7 (sem `double`); soma das parcelas = total; transferência fora de gasto |
| 3 | `integrations`: `BankConnector`, 3 adapters, webhook, polling, pipeline RabbitMQ, DLQ, importação OFX/CSV; tela de conexões e importação | E2E 3, 4 e 7 verdes; WireMock cobre sucesso, timeout, 429, 500, payload inválido, consentimento revogado; `task test:web:e2e` cenários 5 e 7 (ver nota de 2026-12-30, D3 da Fase 3, abaixo da tabela) | contrato simulado, nenhuma API real; segredo só por env; DLQ nunca descarta |
| 4 | `budgets`, `notifications`, `reports`: orçamentos 80/100%, metas, regras de alerta, e-mail via MailHog, relatórios e exportação CSV/PDF; telas correspondentes | E2E 5 verde; alerta de 80% e 100% disparado uma única vez por mês (dedupe); `task test:web:e2e` cenários 4 e 6 | mês no fuso do usuário; `reports` só lê |
| 5 | Observabilidade (dashboards Grafana versionados, métricas de fila/webhook), hardening (headers, CSP, CORS), Trivy, k6, Lighthouse | `task scan` sem HIGH/CRITICAL não justificado; `task load` dentro do SLO acordado na ficha; Playwright 8 cenários em 3 navegadores + axe sem violação AA; Lighthouse ≥ 90 | nada de segredo em dashboard/log; CSP sem `unsafe-inline` |

**Nota de 2026-12-30 (Arthur; origem: [Fase 3](../fases/fase-3.md), D3): o que a Fase 3 prova.** O E2E 3 termina, nesta fase, na transação
visível e no `TransactionCreated` publicado. O alerta, último passo do fluxo do pedido, entra na Fase 4 com `notifications`, e o E2E 3
é completado lá. Os «3 adapters» da linha 3 são um conector, o `simulado`, e os leitores de OFX e CSV (nota da D2, seção 5). As telas
e os cenários 5 e 7 do `task test:web:e2e` são do front da Fase 3, em decomposição própria. Alternativa recusada: antecipar um
alerta mínimo, que traria `notifications` para esta fase.

## Consequências

- **Passa a ser verdade:** o `backend/` é Maven módulo único com 9 módulos por pacote; ArchUnit R1–R8 quebra o
  build; nenhum `double`/`float` em dinheiro; toda tabela de usuário tem `user_id` e todo acesso filtra por ele;
  recurso alheio é 404; migration aplicada não se edita (nova `V<n>`); o frontend só fala com o backend pelo
  client gerado do OpenAPI.
- **Passa a ser proibido:** `ddl-auto=update`, `flyway clean`, H2 em teste, entidade JPA em DTO, chamada ao
  provedor real em teste, token em `localStorage`/`sessionStorage`, segredo em literal (inclusive em teste,
  compose e `.env.example`).
- **Fica mais caro:** domínio puro separado de entidade JPA (mapeamento MapStruct a mais em cada módulo); o
  outbox (tabela + relay) em vez de publicar direto; testes de integração exigem Docker no CI e na máquina.
- **`implementador`:** respeita R1–R8 e as convenções da seção 2; não escolhe biblioteca fora desta lista sem ADR.
- **`qa-tester`:** cada linha das tabelas de índices, regras ArchUnit, webhook e convenções é um caso; o contrato
  de erro é o `ProblemDetail` da seção 2; o contrato externo é o simulado em `docs/integrations.md`.
- **`docs-writer`:** `README.md` (setup em 5 min via `task up`), `docs/security.md`, `docs/integrations.md`
  (contrato simulado, estados, pipeline), diagrama desta ADR mantido em sincronia.
- **Ajustes em `.claude/**` pedidos (aplica o loop principal, na ficha da Fase 0, com `causa: M-NNNN D`):**
  - `settings.json`: `autoMode.environment` com a stack, o compose local e os alvos `task`; `allow` de `task *` já cobre os comandos.
  - `agents/implementador.md`: papel, escopo `backend/**` (e `frontend/**` a partir do fim da Fase 1, ou agente separado — Q10), fronteira e contrato.
  - `agents/tech-lead.md`: preencher `{{PROJETO}}` = FinTrack; decisões externas = nenhuma até o agregador real (Q1).
  - `agents/qa-tester.md`: contrato de erro = `ProblemDetail` desta ADR; arquivo de contrato = OpenAPI exportado.
  - `hooks/auto-test-runner.sh`: hoje só trata `*.ts|*.tsx`; acrescentar `*.java` com `backend/src/main/*` → `task test:filtro` e `frontend/src/*` → `task test:web:filtro`.
  - `hooks/config.json`: `segredos.sem_literal_em_lugar_nenhum` com os nomes de env da seção 2; `caminhos_sinteticos` + `backend/src/test/`, `frontend/src/tests/`, `frontend/e2e/`; `camadas` = `api → application → domain ← infrastructure` (ativa `tests/camadas.sh`); `artefatos`: `backend/src/main/resources/db/migration/` ↔ esquema, controllers ↔ `docs/artifacts/api.yml` (ou o OpenAPI exportado); `comandos_bloqueados` + `flyway(:|\s)clean` e `docker compose .*down.*(-v|--volumes)`; `fronteira.ativa: true` no fim da Fase 1 (front só importa do client gerado).
  - `Taskfile.yml` (não é `.claude/`, mas é porta única): alvos da seção 6, na ficha da Fase 0.

## Alternativas rejeitadas

- **Microsserviços por módulo** — operação e consistência distribuída sem ganho para um usuário/poucos usuários; o pedido manda monólito modular.
- **Maven multi-módulo (um artefato por módulo)** — impõe fronteira em compilação, mas multiplica POMs e configuração de JaCoCo/PIT; ArchUnit, exigido pelo pedido, basta.
- **Spring Modulith** — daria verificação de módulos e registro de eventos, mas duplica o papel do ArchUnit exigido e acrescenta dependência fora da lista; reavaliar em ADR se o outbox próprio pesar.
- **Entidades JPA como modelo de domínio** — menos código, mas viola R1 e prende regra financeira ao Hibernate.
- **`amount` com sinal** — some a coluna `direction`, mas facilita somar débito como crédito por engano; `amount > 0` + `direction` é verificável por `CHECK`.
- **Publicar no RabbitMQ direto no webhook** — perde evento se o broker cair entre o commit e o publish; outbox fecha essa janela.
- **Retry por fila com TTL (delay queues)** — mais peças na topologia; retry no listener com backoff cobre o caso e é testável com Testcontainers.
- **BCrypt, RS256, Sonar, Dependency-Check, Gatling, SSE/WebSocket** — ver o porquê na tabela da seção 1.
- **Regex em `category_rules`** — risco de ReDoS com padrão escrito pelo usuário; `EQUALS/CONTAINS/STARTS_WITH` sobre texto normalizado bastam.
- **Parser de PDF de fatura na v1** — depende do layout de cada banco, sem especificação; OFX/CSV cobrem o fallback.

## 8. Riscos

| Risco | Tipo | Mitigação |
|---|---|---|
| Agregador real difere do contrato simulado (assinatura, paginação, ids que mudam de pendente para efetivada) | integração | Contrato isolado no adapter; testes de contrato WireMock; quando Q1 for respondida, ficha própria só para trocar o contrato; `fingerprint` como segunda linha de deduplicação |
| Custo e elegibilidade do agregador para pessoa física | integração | Q1; `OfxImportConnector` e `ManualConnector` entregam valor sem agregador |
| Consentimento Open Finance expira em silêncio | integração | `consent_expires_at` + polling marca `EXPIRED` + notificação antes do vencimento |
| Webhook forjado ou repetido | segurança | HMAC em tempo constante, janela de 5 min, UK de evento, limite de corpo, rate limit por IP |
| Vazamento de credencial bancária | segurança/LGPD | AES-256-GCM com chave fora do banco, `kid` para rotação, revogação apaga o cifrado, nada em log |
| Roubo de refresh token | segurança | Rotação + detecção de reuso revoga a família; cookie `HttpOnly; Secure; SameSite=Strict; Path` restrito |
| Usuário A lê dados de B (IDOR) | segurança | `user_id` em toda consulta, 404, E2E 6 em todo módulo novo |
| Força bruta no login / enumeração de e-mail | segurança | Bucket4j por IP e por e-mail, bloqueio progressivo, resposta e tempo uniformes em login e `forgot` |
| Dado pessoal em log, métrica ou `audit_log` | LGPD | Conversor de mascaramento + teste; `audit_log.details` mascarado; IP só como hash |
| Exclusão LGPD incompleta (backups, filas, anexos) | LGPD | Expurgo em ordem explícita; anexos apagados do storage; política de retenção (Q7) documentada em `docs/security.md` |
| Arredondamento e parcelas erradas | técnico | `Money` com `HALF_EVEN`, propriedade «soma das parcelas = total», PIT ≥ 70% |
| Mês de orçamento errado na virada (UTC × fuso) | técnico | Cálculo no fuso do usuário, testes na virada de mês e no horário de verão histórico |
| Mensagem perdida ou processada duas vezes | técnico | Outbox + at-least-once + UKs idempotentes; DLQ com replay auditado |
| Mudanças de API do Spring Boot 4 (Security, Jackson, starters) em relação a exemplos de 3.x | técnico | Q5 respondida; versão exata e compatibilidade de springdoc, ShedLock, Resilience4j, Bucket4j e MapStruct conferidas na ficha da Fase 0 |
| Gate de 85%/95% incentiva teste raso | técnico | PIT nos módulos críticos; confronto rejeita teste sem asserção de comportamento |
| Testcontainers lento no CI | técnico | Reuso de contêiner por suíte, `test` sem contêiner separado de `test:it`/`test:e2e` |
| Listagem de transações lenta com volume | técnico | Índices da seção 3; `task load` na Fase 5; keyset pagination por ADR se precisar |

## 9. Perguntas em aberto para o Arthur

| # | Pergunta | Bloqueia | Recomendação provisória |
|---|---|---|---|
| Q1 | Qual agregador real (Pluggy, Belvo, outro) e quando? Você tem ou terá conta/contrato com ele? | troca do contrato simulado (pós-Fase 3) | Seguir simulado; decidir até o fim da Fase 3 |
| Q2 | Onde roda em produção (VPS, nuvem, servidor em casa)? Há domínio e TLS? | Fase 5, cookies `Secure`, Docker secrets, backup | Compose em VPS com proxy TLS |
| Q3 | E-mail em produção: qual provedor SMTP? | Fase 4 (prod) | MailHog em dev; SMTP genérico por env |
| Q4 | «Push» é Web Push no navegador (VAPID), webhook de saída (ex.: para um app de mensagens) ou os dois? | Fase 4 | Webhook de saída assinado na v1; Web Push depois |
| Q5 | ~~Manter Spring Boot 3.x ou autorizar Boot 4?~~ **Respondida em 2026-12-12: Spring Boot 4 com Java 21.** | Fase 0 | — |
| Q6 | O sistema é só seu ou multiusuário? Cadastro aberto, por convite ou desligado após criar sua conta? | Fase 1 | Cadastro desligável por env (`FINTRACK_SIGNUP_ENABLED`), isolamento por usuário mantido |
| Q7 | Prazos de retenção: `audit_log`, `webhook_events`, dados após pedido de exclusão, backups? | Fase 1 (exclusão), Fase 3 | 30 dias de carência na exclusão; webhooks 90 dias; audit 5 anos |
| Q8 | Anexos: volume local ou storage compatível com S3 (MinIO)? Limite de tamanho? | Fase 2 | Porta `AttachmentStorage`, volume local em dev, 10 MiB |
| Q9 | ~~Publicar imagem no GHCR? Repositório público ou privado?~~ **Respondida em 2026-12-12: repositório público (portfólio).** Publicação no GHCR só em tag `v*` | Fase 0 | — |
| Q10 | Um `implementador` para back e front, ou dois agentes (`backend`/`frontend`) a partir do fim da Fase 1? | fim da Fase 1 | Dois agentes, cada um com seu escopo de pastas |
| Q11 | Multi-moeda: basta guardar a moeda e não converter na v1? | Fase 2 | Sim; relatórios só consolidam BRL |
| Q12 | PDF de fatura fica fora da v1? | Fase 3 | Fora |
| Q13 | 2FA (TOTP) fica para depois da Fase 5 (v1.1)? | — | Sim; coluna já prevista |
| Q14 | Fuso padrão `America/Sao_Paulo` para mês de orçamento e relatório está certo? | Fase 2 | Sim |
| Q15 | Grafana/Prometheus em produção também, ou só em dev? | Fase 5 | Ambos, atrás de autenticação |
