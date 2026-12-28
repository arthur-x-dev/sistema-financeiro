-- V9 (M-0014): os pedidos de exportação dos próprios dados. O JSON mora em content e só existe em READY; há um pendente por
-- usuário, no máximo. Sem GRANT: a aplicação recebe o privilégio padrão do esquema. Tabela nova, sem tocar em dado.
create table data_exports (
    id           uuid        not null,
    user_id      uuid        not null,
    status       text        not null,
    content      jsonb,
    requested_at timestamptz not null,
    completed_at timestamptz,
    expires_at   timestamptz,
    constraint pk_data_exports primary key (id),
    constraint fk_data_exports_user foreign key (user_id) references users (id) on delete restrict,
    constraint ck_data_exports_status check (status in ('PENDING', 'READY', 'FAILED')),
    constraint ck_data_exports_content check ((status = 'READY') = (content is not null))
);

create unique index ux_data_exports_pendente on data_exports (user_id) where status = 'PENDING';
create index ix_data_exports_user on data_exports (user_id);
