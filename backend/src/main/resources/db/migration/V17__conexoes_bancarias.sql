-- V17 (M-0064): as conexões bancárias (ADR-0001 seções 3 e 5, com as colunas da sincronização da Fase 3, 5.1). A credencial
-- só existe cifrada. Sem GRANT: a aplicação recebe o privilégio padrão do esquema. Tabela nova, sem tocar em dado.
create table bank_connections (
    id                      uuid        not null,
    user_id                 uuid        not null,
    institution_id          uuid,
    provider                text        not null,
    provider_connection_ref text,
    status                  text        not null,
    status_reason           text,
    credentials_enc         bytea,
    credentials_key_id      text,
    consent_expires_at      timestamptz,
    last_synced_at          timestamptz,
    next_sync_at            timestamptz,
    sync_token              uuid,
    sync_locked_until       timestamptz,
    sync_again              boolean     not null default false,
    sync_requested_at       timestamptz,
    sync_failures           integer     not null default 0,
    sync_skipped_items      integer     not null default 0,
    created_at              timestamptz not null,
    updated_at              timestamptz not null,
    created_by              uuid,
    version                 bigint      not null,
    deleted_at              timestamptz,
    constraint pk_bank_connections primary key (id),
    constraint fk_bank_connections_user foreign key (user_id) references users (id) on delete restrict,
    constraint fk_bank_connections_institution foreign key (institution_id) references institutions (id)
        on delete restrict,
    constraint ck_bank_connections_provider check (provider ~ '^[a-z][a-z0-9-]{1,30}$'),
    constraint ck_bank_connections_status check (status in ('PENDING', 'ACTIVE', 'EXPIRED', 'REVOKED', 'ERROR')),
    constraint ck_bank_connections_reason check (status_reason ~ '^[A-Z][A-Z_]{1,49}$'),
    constraint ck_bank_connections_error check (status <> 'ERROR' or status_reason is not null),
    constraint ck_bank_connections_credentials check ((credentials_enc is null) = (credentials_key_id is null)),
    constraint ck_bank_connections_sync_lock check ((sync_token is null) = (sync_locked_until is null)),
    constraint ck_bank_connections_sync_failures check (sync_failures >= 0),
    constraint ck_bank_connections_sync_skipped check (sync_skipped_items >= 0)
);

create unique index ux_bank_connections_ref on bank_connections (provider, provider_connection_ref);
-- uma pendente por pessoa, provedor e instituição; sem instituição conta como igual
create unique index ux_bank_connections_pending on bank_connections (user_id, provider, institution_id)
    nulls not distinct where status = 'PENDING' and deleted_at is null;
-- a lista da pessoa; não parcial: o expurgo apaga também as excluídas
create index ix_bank_connections_user on bank_connections (user_id, created_at, id);
create index ix_bank_connections_institution on bank_connections (institution_id);
create index ix_bank_connections_next_sync on bank_connections (next_sync_at) where status = 'ACTIVE';
