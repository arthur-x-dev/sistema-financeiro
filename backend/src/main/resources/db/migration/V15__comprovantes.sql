-- V15 (M-0057): os comprovantes das transações (ADR-0001 seção 3, com o user_id da D2 da Fase 2 e o file_name). Os bytes
-- ficam no disco. Sem GRANT: a aplicação recebe o privilégio padrão do esquema. Tabela nova, sem tocar em dado.
create table attachments (
    id             uuid        not null,
    user_id        uuid        not null,
    transaction_id uuid        not null,
    storage_key    text        not null,
    file_name      text        not null,
    content_type   text        not null,
    size_bytes     bigint      not null,
    sha256         bytea       not null,
    created_at     timestamptz not null,
    updated_at     timestamptz not null,
    created_by     uuid,
    version        bigint      not null,
    deleted_at     timestamptz,
    constraint pk_attachments primary key (id),
    constraint fk_attachments_user foreign key (user_id) references users (id) on delete restrict,
    constraint fk_attachments_transaction foreign key (transaction_id) references transactions (id) on delete restrict,
    constraint ck_attachments_content_type check (content_type in ('application/pdf', 'image/png', 'image/jpeg')),
    constraint ck_attachments_size check (size_bytes > 0)
);

-- não parciais: o expurgo apaga também os excluídos
create index ix_attachments_user on attachments (user_id);
create index ix_attachments_transaction on attachments (transaction_id);
