-- V16 (M-0056): as recorrências (ADR-0001 seção 3, com a D2 da Fase 2), a ocorrência em transactions e os índices das
-- pendentes e do grupo de transferência. A rrule guarda a âncora: o dia do mês e, na anual, o mês. Sem GRANT: a aplicação
-- recebe o privilégio padrão do esquema. As colunas novas de transactions nascem nulas: nenhum dado muda.
create table recurrences (
    id              uuid          not null,
    user_id         uuid          not null,
    account_id      uuid          not null,
    amount          numeric(19,4) not null,
    currency        char(3)       not null,
    direction       text          not null,
    description     text          not null,
    merchant_name   text,
    category_id     uuid,
    rrule           text          not null,
    next_occurrence date          not null,
    end_date        date,
    created_at      timestamptz   not null,
    updated_at      timestamptz   not null,
    created_by      uuid,
    version         bigint        not null,
    deleted_at      timestamptz,
    constraint pk_recurrences primary key (id),
    constraint fk_recurrences_user foreign key (user_id) references users (id) on delete restrict,
    constraint fk_recurrences_account foreign key (account_id) references accounts (id) on delete restrict,
    constraint fk_recurrences_category foreign key (category_id) references categories (id) on delete restrict,
    constraint ck_recurrences_amount check (amount > 0),
    constraint ck_recurrences_currency check (currency ~ '^[A-Z]{3}$'),
    constraint ck_recurrences_direction check (direction in ('CREDIT', 'DEBIT')),
    constraint ck_recurrences_rrule check (rrule ~ ('^FREQ=(WEEKLY'
        || '|MONTHLY;BYMONTHDAY=([1-9]|[12][0-9]|3[01])'
        || '|YEARLY;BYMONTH=([1-9]|1[0-2]);BYMONTHDAY=([1-9]|[12][0-9]|3[01]))$'))
);

-- não parciais: o expurgo apaga também as excluídas
create index ix_recurrences_user on recurrences (user_id);
create index ix_recurrences_account on recurrences (account_id);
create index ix_recurrences_category on recurrences (category_id);

alter table transactions
    add column recurrence_id uuid,
    add column occurrence_date date,
    add constraint fk_transactions_recurrence foreign key (recurrence_id) references recurrences (id)
        on delete restrict,
    add constraint ck_transactions_occurrence check ((recurrence_id is null) = (occurrence_date is null));

-- não parcial: a ocorrência excluída não volta; serve também à chave de recurrence_id
create unique index ux_transactions_occurrence on transactions (recurrence_id, occurrence_date);
-- a lista do job da efetivação
create index ix_transactions_pending on transactions (booked_at, id) where status = 'PENDING' and deleted_at is null;
-- as pernas de uma transferência
create index ix_transactions_transfer_group on transactions (transfer_group_id);
