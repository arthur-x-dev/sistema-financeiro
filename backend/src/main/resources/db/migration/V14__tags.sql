-- V14 (M-0053): as tags de cada pessoa e a ligação delas com as transações (ADR-0001 seção 3, com o user_id em
-- transaction_tags da D2 da Fase 2). Sem GRANT: a aplicação recebe o privilégio padrão do esquema. Tabelas novas, sem tocar
-- em dado.
create table tags (
    id         uuid        not null,
    user_id    uuid        not null,
    name       text        not null,
    created_at timestamptz not null,
    updated_at timestamptz not null,
    created_by uuid,
    version    bigint      not null,
    deleted_at timestamptz,
    constraint pk_tags primary key (id),
    constraint fk_tags_user foreign key (user_id) references users (id) on delete restrict
);

-- uma tag viva por pessoa e nome, sem olhar a caixa
create unique index ux_tags_nome on tags (user_id, lower(name)) where deleted_at is null;
-- não parcial: o expurgo apaga também as excluídas
create index ix_tags_user on tags (user_id);

create table transaction_tags (
    transaction_id uuid not null,
    tag_id         uuid not null,
    user_id        uuid not null,
    constraint pk_transaction_tags primary key (transaction_id, tag_id),
    constraint fk_transaction_tags_transaction foreign key (transaction_id) references transactions (id)
        on delete restrict,
    constraint fk_transaction_tags_tag foreign key (tag_id) references tags (id) on delete restrict,
    constraint fk_transaction_tags_user foreign key (user_id) references users (id) on delete restrict
);

-- a chave primária serve à de transaction_id
create index ix_transaction_tags_tag on transaction_tags (tag_id);
create index ix_transaction_tags_user on transaction_tags (user_id);
