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

Na Fase 0 o `api.yml` só tem o cabeçalho (`info`, sem rotas de produto) e o `schema.yml` só descreve a V1
(`shedlock` e `outbox_events`).

O par `db/migration` ↔ `schema.yml` e o par controllers ↔ `api.yml` são declarados em `artefatos` de
`.claude/hooks/config.json`, para o `artifact-reminder.py` avisar quando a fonte muda sem o artefato.

## Dívida declarada

O `schema.yml` é mantido à mão até existir um gerador. Por isso o `artifact-reminder.py` só avisa e não
bloqueia: bloquear um artefato escrito à mão ensinaria a desligar o hook. Quando houver gerador, o hook passa
a bloquear (exit 2). O `api.yml` já tem gerador (`task api:export`) e quem o bloqueia é o `OpenApiSnapshotIT`.
