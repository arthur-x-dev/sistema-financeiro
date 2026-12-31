-- V20 (M-0068): os avisos recebidos do provedor bancário (ADR-0001 seção 3 e nota de 2026-12-30). Do corpo do aviso ficam
-- só id, tipo, referência e instante. Sem colunas de auditoria. Sem GRANT: a aplicação recebe o privilégio padrão do
-- esquema. Tabela nova, sem tocar em dado.
create table webhook_events (
    id                 uuid        not null,
    provider           text        not null,
    external_event_id  text        not null,
    bank_connection_id uuid,
    user_id            uuid,
    signed_at          timestamptz not null,
    received_at        timestamptz not null,
    payload            jsonb       not null,
    status             text        not null,
    attempts           integer     not null default 0,
    last_error         text,
    constraint pk_webhook_events primary key (id),
    constraint fk_webhook_events_connection foreign key (bank_connection_id) references bank_connections (id)
        on delete restrict,
    constraint fk_webhook_events_user foreign key (user_id) references users (id) on delete restrict,
    constraint ck_webhook_events_provider check (provider ~ '^[a-z][a-z0-9-]{1,30}$'),
    constraint ck_webhook_events_external_id check (external_event_id ~ '^[A-Za-z0-9_-]{1,64}$'),
    constraint ck_webhook_events_link check ((bank_connection_id is null) = (user_id is null)),
    constraint ck_webhook_events_status check (status in ('RECEIVED', 'PUBLISHED', 'PROCESSED', 'FAILED', 'IGNORED')),
    constraint ck_webhook_events_attempts check (attempts >= 0),
    constraint ck_webhook_events_error check (last_error ~ '^[A-Za-z0-9_.$]{1,200}$')
);

create unique index ux_webhook_events_external on webhook_events (provider, external_event_id);
create index ix_webhook_events_status on webhook_events (status, received_at);
create index ix_webhook_events_received on webhook_events (received_at);
create index ix_webhook_events_connection on webhook_events (bank_connection_id);
create index ix_webhook_events_user on webhook_events (user_id);
