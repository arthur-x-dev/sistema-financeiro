-- Carga para o MigracaoSobreDadosIT (ADR-0002, 4.5): o banco na V14 com transações de todo tipo.
insert into users (id, email, password_hash, display_name, roles, status, locale, timezone, created_at, updated_at, version)
values ('0198a1b2-0000-7000-8000-000000000001', 'test-migracao@exemplo.com', 'test-hash', 'Teste', array['USER'],
        'ACTIVE', 'pt-BR', 'America/Sao_Paulo', now(), now(), 0);

insert into accounts (id, user_id, type, name, opening_balance, balance, balance_currency, balance_updated_at, created_at,
                      updated_at, version)
values ('0198a1b2-0000-7000-8000-000000000002', '0198a1b2-0000-7000-8000-000000000001', 'CASH', 'Teste', 100, 90, 'BRL',
        now(), now(), now(), 0);

-- efetivada, pendente, apagada, as duas pernas de uma transferência e uma parcela
insert into transactions (id, user_id, account_id, amount, currency, direction, status, booked_at, description,
                          category_source, origin, international, created_at, updated_at, version, deleted_at,
                          transfer_group_id, installment_group_id, installment_number, installment_total)
select cast(n.id as uuid), '0198a1b2-0000-7000-8000-000000000001', '0198a1b2-0000-7000-8000-000000000002', 10, 'BRL',
       n.direcao, n.estado, now(), 'Teste', 'NONE', 'MANUAL', false, now(), now(), 0, n.apagada,
       cast(n.transferencia as uuid), cast(n.parcelamento as uuid), n.numero, n.total
from (values
    ('0198a1b2-0000-7000-8000-000000000011', 'DEBIT', 'POSTED', cast(null as timestamptz), null, null,
     cast(null as smallint), cast(null as smallint)),
    ('0198a1b2-0000-7000-8000-000000000012', 'DEBIT', 'PENDING', null, null, null, null, null),
    ('0198a1b2-0000-7000-8000-000000000013', 'DEBIT', 'POSTED', now(), null, null, null, null),
    ('0198a1b2-0000-7000-8000-000000000014', 'DEBIT', 'POSTED', null, '0198a1b2-0000-7000-8000-0000000000e1', null,
     null, null),
    ('0198a1b2-0000-7000-8000-000000000015', 'CREDIT', 'POSTED', null, '0198a1b2-0000-7000-8000-0000000000e1', null,
     null, null),
    ('0198a1b2-0000-7000-8000-000000000016', 'DEBIT', 'PENDING', null, null, '0198a1b2-0000-7000-8000-0000000000f1',
     1, 2)
) as n(id, direcao, estado, apagada, transferencia, parcelamento, numero, total);
