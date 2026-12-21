-- V3 (M-0006): usuários e consentimentos (ADR-0001 seção 3). Esta migration não mexe em privilégio: a aplicação
-- (fintrack_app) recebe SELECT, INSERT, UPDATE e DELETE pelo privilégio padrão do esquema, definido no script do papel;
-- TRUNCATE, ninguém.

create extension if not exists citext;

create table users (
    id                uuid        not null,
    email             citext      not null,
    password_hash     text        not null,
    display_name      text        not null,
    roles             text[]      not null,
    status            text        not null,
    locale            text        not null,
    timezone          text        not null,
    email_verified_at timestamptz,
    created_at        timestamptz not null,
    updated_at        timestamptz not null,
    created_by        uuid,
    version           bigint      not null,
    deleted_at        timestamptz,
    constraint pk_users primary key (id),
    constraint ck_users_status check (status in ('ACTIVE', 'LOCKED', 'PENDING_DELETION')),
    constraint ck_users_roles check (cardinality(roles) >= 1 and roles <@ array['USER', 'ADMIN']::text[])
);

-- o e-mail é único entre os usuários não apagados: quem foi apagado de forma lógica libera o endereço
create unique index ux_users_email_ativo on users (email) where deleted_at is null;

create table consents (
    id             uuid        not null,
    user_id        uuid        not null,
    purpose        text        not null,
    policy_version text        not null,
    granted_at     timestamptz not null,
    revoked_at     timestamptz,
    created_at     timestamptz not null,
    updated_at     timestamptz not null,
    created_by     uuid,
    version        bigint      not null,
    constraint pk_consents primary key (id),
    constraint fk_consents_user foreign key (user_id) references users (id) on delete restrict,
    constraint ck_consents_purpose check (purpose in ('TERMS', 'DATA_PROCESSING', 'BANK_SHARING'))
);

create index ix_consents_user on consents (user_id);
