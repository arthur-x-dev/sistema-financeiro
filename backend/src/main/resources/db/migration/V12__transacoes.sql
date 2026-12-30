-- V12 (M-0049): transações (ADR-0001 seção 3, menos o que a D2 da Fase 2 adiou para a Fase 3 e a V16). Sem GRANT: a
-- aplicação recebe o privilégio padrão do esquema. Tabela nova, sem tocar em dado.
create table transactions (
    id                   uuid          not null,
    user_id              uuid          not null,
    account_id           uuid          not null,
    amount               numeric(19,4) not null,
    currency             char(3)       not null,
    direction            text          not null,
    status               text          not null,
    booked_at            timestamptz   not null,
    description          text          not null,
    merchant_name        text,
    category_id          uuid,
    category_source      text          not null,
    origin               text          not null,
    transfer_group_id    uuid,
    installment_group_id uuid,
    installment_number   smallint,
    installment_total    smallint,
    international        boolean       not null,
    duplicate_of_id      uuid,
    notes                text,
    created_at           timestamptz   not null,
    updated_at           timestamptz   not null,
    created_by           uuid,
    version              bigint        not null,
    deleted_at           timestamptz,
    constraint pk_transactions primary key (id),
    constraint fk_transactions_user foreign key (user_id) references users (id) on delete restrict,
    constraint fk_transactions_account foreign key (account_id) references accounts (id) on delete restrict,
    constraint fk_transactions_category foreign key (category_id) references categories (id) on delete restrict,
    constraint fk_transactions_duplicate foreign key (duplicate_of_id) references transactions (id) on delete restrict,
    constraint ck_transactions_amount check (amount > 0),
    constraint ck_transactions_currency check (currency ~ '^[A-Z]{3}$'),
    constraint ck_transactions_direction check (direction in ('CREDIT', 'DEBIT')),
    constraint ck_transactions_status check (status in ('PENDING', 'POSTED')),
    constraint ck_transactions_category_source check (category_source in ('RULE', 'LEARNED', 'USER', 'NONE')),
    constraint ck_transactions_origin check (origin in ('MANUAL', 'OFX', 'CSV', 'AGGREGATOR')),
    constraint ck_transactions_installment check ((installment_number is null) = (installment_total is null))
);

-- os três do ADR-0001; o primeiro e o segundo servem também às chaves de user_id e de account_id
create index ix_transactions_user_booked on transactions (user_id, booked_at desc);
create index ix_transactions_account_booked on transactions (account_id, booked_at desc);
create index ix_transactions_user_category_booked on transactions (user_id, category_id, booked_at);
-- não parciais: o expurgo apaga também as excluídas, e o composto de categoria não começa por ela
create index ix_transactions_category on transactions (category_id);
create index ix_transactions_duplicate on transactions (duplicate_of_id);
