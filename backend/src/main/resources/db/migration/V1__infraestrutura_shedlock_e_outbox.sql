-- V1 da Fase 0: só infraestrutura, nenhuma tabela de domínio (ADR-0001 seção 7).
-- Migration aplicada nunca é editada: mudança vira V<n+1> (task db:check).

-- Esquema padrão do ShedLock para JDBC (lock distribuído dos jobs agendados).
create table shedlock (
    name       varchar(64)  not null,
    lock_until timestamptz  not null,
    locked_at  timestamptz  not null,
    locked_by  varchar(255) not null,
    constraint pk_shedlock primary key (name)
);

-- Outbox transacional: o evento nasce na mesma transação do dado e o relay o publica depois.
create table outbox_events (
    id             uuid        not null,
    aggregate_type text        not null,
    aggregate_id   uuid        not null,
    event_type     text        not null,
    payload        jsonb       not null,
    occurred_at    timestamptz not null,
    published_at   timestamptz,
    constraint pk_outbox_events primary key (id)
);

-- O relay lê só o que falta publicar.
create index ix_outbox_events_nao_publicados
    on outbox_events (occurred_at)
    where published_at is null;
