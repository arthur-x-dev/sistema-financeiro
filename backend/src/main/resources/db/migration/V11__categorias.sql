-- V11 (M-0048): categorias, as do sistema (user_id nulo, D11 da Fase 2) e as das pessoas. Um nível de subcategoria, que quem
-- confere é a aplicação. Sem GRANT: a aplicação recebe o privilégio padrão do esquema. Tabela nova, sem tocar em dado.
create table categories (
    id         uuid        not null,
    user_id    uuid,
    parent_id  uuid,
    name       text        not null,
    kind       text        not null,
    created_at timestamptz not null,
    updated_at timestamptz not null,
    created_by uuid,
    version    bigint      not null,
    deleted_at timestamptz,
    constraint pk_categories primary key (id),
    constraint fk_categories_user foreign key (user_id) references users (id) on delete restrict,
    constraint fk_categories_parent foreign key (parent_id) references categories (id) on delete restrict,
    constraint ck_categories_kind check (kind in ('EXPENSE', 'INCOME', 'TRANSFER'))
);

-- um nome por irmãos vivos, sem olhar a caixa; nulls not distinct põe as raízes e as do sistema na regra
create unique index ux_categories_irmaos on categories (user_id, parent_id, lower(name)) nulls not distinct
    where deleted_at is null;

-- não parciais: o expurgo apaga também as excluídas
create index ix_categories_user on categories (user_id);
create index ix_categories_parent on categories (parent_id);

-- ids fixos, iguais em todo banco
insert into categories (id, name, kind, created_at, updated_at, version) values
    ('01940000-0000-7000-8000-000000000001', 'Alimentação', 'EXPENSE', now(), now(), 0),
    ('01940000-0000-7000-8000-000000000002', 'Mercado', 'EXPENSE', now(), now(), 0),
    ('01940000-0000-7000-8000-000000000003', 'Moradia', 'EXPENSE', now(), now(), 0),
    ('01940000-0000-7000-8000-000000000004', 'Transporte', 'EXPENSE', now(), now(), 0),
    ('01940000-0000-7000-8000-000000000005', 'Saúde', 'EXPENSE', now(), now(), 0),
    ('01940000-0000-7000-8000-000000000006', 'Educação', 'EXPENSE', now(), now(), 0),
    ('01940000-0000-7000-8000-000000000007', 'Lazer', 'EXPENSE', now(), now(), 0),
    ('01940000-0000-7000-8000-000000000008', 'Compras', 'EXPENSE', now(), now(), 0),
    ('01940000-0000-7000-8000-000000000009', 'Assinaturas', 'EXPENSE', now(), now(), 0),
    ('01940000-0000-7000-8000-000000000010', 'Impostos e taxas', 'EXPENSE', now(), now(), 0),
    ('01940000-0000-7000-8000-000000000011', 'Viagem', 'EXPENSE', now(), now(), 0),
    ('01940000-0000-7000-8000-000000000012', 'Outros gastos', 'EXPENSE', now(), now(), 0),
    ('01940000-0000-7000-8000-000000000013', 'Salário', 'INCOME', now(), now(), 0),
    ('01940000-0000-7000-8000-000000000014', 'Rendimentos', 'INCOME', now(), now(), 0),
    ('01940000-0000-7000-8000-000000000015', 'Reembolsos', 'INCOME', now(), now(), 0),
    ('01940000-0000-7000-8000-000000000016', 'Outras receitas', 'INCOME', now(), now(), 0),
    ('01940000-0000-7000-8000-000000000017', 'Transferência', 'TRANSFER', now(), now(), 0);
