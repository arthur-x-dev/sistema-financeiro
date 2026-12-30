-- V10 (M-0047): instituições e contas (ADR-0001 seção 3 e nota da D2). Sem GRANT: a aplicação recebe o privilégio padrão
-- do esquema. Tabelas novas, sem tocar em dado. O ispb fica nulo até alguém o conferir na fonte oficial.
create table institutions (
    id         uuid        not null,
    name       text        not null,
    ispb       char(8),
    logo_url   text,
    created_at timestamptz not null,
    updated_at timestamptz not null,
    created_by uuid,
    version    bigint      not null,
    constraint pk_institutions primary key (id),
    constraint uq_institutions_name unique (name)
);

insert into institutions (id, name, created_at, updated_at, version) values
    ('019b76da-a800-7000-8000-000000000001', 'Nubank', now(), now(), 0),
    ('019b76da-a800-7000-8000-000000000002', 'C6 Bank', now(), now(), 0),
    ('019b76da-a800-7000-8000-000000000003', 'Banco do Brasil', now(), now(), 0),
    ('019b76da-a800-7000-8000-000000000004', 'Itaú', now(), now(), 0),
    ('019b76da-a800-7000-8000-000000000005', 'Bradesco', now(), now(), 0),
    ('019b76da-a800-7000-8000-000000000006', 'Santander', now(), now(), 0),
    ('019b76da-a800-7000-8000-000000000007', 'Caixa', now(), now(), 0),
    ('019b76da-a800-7000-8000-000000000008', 'Inter', now(), now(), 0);

create table accounts (
    id                 uuid          not null,
    user_id            uuid          not null,
    institution_id     uuid,
    type               text          not null,
    name               text          not null,
    number_masked      text,
    opening_balance    numeric(19,4) not null,
    balance            numeric(19,4) not null,
    balance_currency   char(3)       not null,
    balance_updated_at timestamptz   not null,
    credit_limit       numeric(19,4),
    closing_day        smallint,
    due_day            smallint,
    created_at         timestamptz   not null,
    updated_at         timestamptz   not null,
    created_by         uuid,
    version            bigint        not null,
    deleted_at         timestamptz,
    constraint pk_accounts primary key (id),
    constraint fk_accounts_user foreign key (user_id) references users (id) on delete restrict,
    constraint fk_accounts_institution foreign key (institution_id) references institutions (id) on delete restrict,
    constraint ck_accounts_type
        check (type in ('CHECKING', 'SAVINGS', 'CREDIT_CARD', 'INVESTMENT', 'CASH', 'OTHER')),
    constraint ck_accounts_currency check (balance_currency ~ '^[A-Z]{3}$'),
    constraint ck_accounts_number check (number_masked ~ '^[0-9]{4}$'),
    constraint ck_accounts_credit_limit check (credit_limit > 0),
    constraint ck_accounts_closing_day check (closing_day between 1 and 31),
    constraint ck_accounts_due_day check (due_day between 1 and 31),
    constraint ck_accounts_card_fields
        check (type = 'CREDIT_CARD' or (credit_limit is null and closing_day is null and due_day is null))
);

create index ix_accounts_user_ativas on accounts (user_id) where deleted_at is null;
-- o parcial não serve à FK nem ao expurgo, que alcançam também as excluídas
create index ix_accounts_user on accounts (user_id);
create index ix_accounts_institution on accounts (institution_id);
