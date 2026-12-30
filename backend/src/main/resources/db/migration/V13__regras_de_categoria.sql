-- V13 (M-0051): as regras de categoria de cada pessoa. O padrão é gravado normalizado pela aplicação. hit_count nasce 0 e
-- ninguém o incrementa ainda. Sem GRANT: a aplicação recebe o privilégio padrão do esquema. Tabela nova, sem tocar em dado.
create table category_rules (
    id          uuid        not null,
    user_id     uuid        not null,
    category_id uuid        not null,
    match_field text        not null,
    match_type  text        not null,
    pattern     text        not null,
    priority    integer     not null,
    source      text        not null,
    hit_count   integer     not null,
    created_at  timestamptz not null,
    updated_at  timestamptz not null,
    created_by  uuid,
    version     bigint      not null,
    deleted_at  timestamptz,
    constraint pk_category_rules primary key (id),
    constraint fk_category_rules_user foreign key (user_id) references users (id) on delete restrict,
    constraint fk_category_rules_category foreign key (category_id) references categories (id) on delete restrict,
    constraint ck_category_rules_match_field check (match_field in ('MERCHANT', 'DESCRIPTION')),
    constraint ck_category_rules_match_type check (match_type in ('EQUALS', 'CONTAINS', 'STARTS_WITH')),
    constraint ck_category_rules_source check (source in ('USER', 'LEARNED'))
);

-- uma regra viva por pessoa e condição, qualquer que seja a origem
create unique index ux_category_rules_condicao on category_rules (user_id, match_field, match_type, pattern)
    where deleted_at is null;

-- não parciais: o expurgo apaga também as excluídas
create index ix_category_rules_user_priority on category_rules (user_id, priority);
create index ix_category_rules_category on category_rules (category_id);
