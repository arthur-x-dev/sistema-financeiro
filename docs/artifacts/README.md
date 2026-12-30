# Artefatos de rastreio

Arquivos que descrevem o produto para quem está do outro lado: rotas (`api.yml`), esquema do banco
(`schema.yml`) e, quando existirem, variáveis de ambiente (`env.yml`) e telas (`web.yml`). Cada artefato
acompanha a sua fonte **no mesmo commit**: mudou a rota, muda o `api.yml`; mudou a migration, muda o
`schema.yml`.

## Estado

| Artefato | Fonte | Como se atualiza | Quem confere |
|---|---|---|---|
| `api.yml` | controllers (OpenAPI gerado pelo springdoc, sem o campo `servers`) | `task api:export` | `OpenApiSnapshotIT` (`task test:it`, `task api:check`) |
| `schema.yml` | `backend/src/main/resources/db/migration/V*.sql` | à mão, no mesmo commit da migration | `artifact-reminder.py` (avisa, não bloqueia) |

Desde a M-0006 o `api.yml` tem rota de produto (`POST /api/v1/auth/register`; desde a M-0007,
`POST /api/v1/auth/login`; desde a M-0008, `POST /api/v1/auth/refresh`; desde a M-0011,
`POST /api/v1/auth/password/forgot` e `/reset`; e, desde a M-0029, `GET /api/v1/users/me`, a primeira que exige o
bearer; e, desde a M-0009, `POST /api/v1/auth/logout`; e, desde a M-0012,
`PATCH /api/v1/users/me` e `PUT /api/v1/users/me/password`; e, desde a M-0013,
`GET` e `POST /api/v1/users/me/consents` e `DELETE /api/v1/users/me/consents/{purpose}`; e, desde a M-0014,
`POST /api/v1/users/me/data-exports` e `GET /api/v1/users/me/data-exports/{id}`;
e, desde a M-0047, `GET /api/v1/institutions`, `GET` e `POST /api/v1/accounts` e `GET`, `PATCH` e
`DELETE /api/v1/accounts/{id}`) e o esquema único de erro (`Problema`, em `application/problem+json`), e o `schema.yml`
descreve até a V10 (`shedlock`, `outbox_events`, `audit_log`, `users`, `consents`, `refresh_tokens`,
`password_reset_tokens`, `revoked_access_tokens`, `data_exports`, `institutions` e `accounts`).

Desde a M-0048, `GET` e `POST /api/v1/categories` e `PATCH` e `DELETE /api/v1/categories/{id}` estão no `api.yml`, e a
V11 (`categories`) está no `schema.yml`.

Desde a M-0049, `POST /api/v1/transactions` e `GET`, `PATCH` e `DELETE /api/v1/transactions/{id}` estão no `api.yml`, e a
V12 (`transactions`) está no `schema.yml`.

Desde a M-0051, `GET` e `POST /api/v1/category-rules` e `PATCH` e `DELETE /api/v1/category-rules/{id}` estão no
`api.yml`, e a V13 (`category_rules`) está no `schema.yml`.

Desde a M-0050, `GET /api/v1/transactions` (busca e listagem) está no `api.yml`; o `schema.yml` não muda.

Desde a M-0052, `PUT /api/v1/transactions/{id}/category` está no `api.yml`; o `schema.yml` não muda.

Desde a M-0053, `GET /api/v1/tags`, o campo `tags` das transações e o filtro `tag` da busca estão no `api.yml`, e a V14
(`tags` e `transaction_tags`) está no `schema.yml`.

Desde a M-0054, `POST /api/v1/transfers` e o campo `transferGroupId` das transações estão no `api.yml`; o `schema.yml` não
muda.

Desde a M-0055, `installments` em `POST /api/v1/transactions` e os campos `installmentGroupId`, `installmentNumber` e
`installmentTotal` das transações estão no `api.yml`, e `bookedAt` aceita data futura; o `schema.yml` não muda.

Desde a M-0057, `POST` e `GET /api/v1/transactions/{id}/attachments` e `GET` e `DELETE
/api/v1/transactions/{id}/attachments/{attachmentId}` estão no `api.yml`, e a V15 (`attachments`) está no `schema.yml`.

Desde a M-0056, `GET` e `POST /api/v1/recurrences`, `PATCH` e `DELETE /api/v1/recurrences/{id}` e o campo `recurrenceId` das
transações estão no `api.yml`, e a V16 (`recurrences`, a ocorrência e os índices novos de `transactions`) está no
`schema.yml`.

O par `db/migration` ↔ `schema.yml` e o par controllers ↔ `api.yml` são declarados em `artefatos` de
`.claude/hooks/config.json`, para o `artifact-reminder.py` avisar quando a fonte muda sem o artefato.

## Dívida declarada

O `schema.yml` é mantido à mão até existir um gerador. Por isso o `artifact-reminder.py` só avisa e não
bloqueia: bloquear um artefato escrito à mão ensinaria a desligar o hook. Quando houver gerador, o hook passa
a bloquear (exit 2). O `api.yml` já tem gerador (`task api:export`) e quem o bloqueia é o `OpenApiSnapshotIT`.
