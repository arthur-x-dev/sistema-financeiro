-- V19 (M-0066): de onde veio a transação importada, como a origem a chama e as duas marcas (Fase 3, 5.2). As linhas que
-- existem são todas MANUAL e cumprem os CHECKs com as colunas nulas. Só acréscimo, sem tocar no dado.
alter table transactions
    add column bank_connection_id     uuid,
    add column external_id            text,
    -- retirada pelo provedor: a pendente que ele deixou de mandar
    add column withdrawn_at           timestamptz,
    add column duplicate_dismissed_at timestamptz,
    add constraint fk_transactions_bank_connection foreign key (bank_connection_id) references bank_connections (id)
        on delete restrict,
    add constraint ck_transactions_external check ((origin = 'MANUAL') = (external_id is null)),
    add constraint ck_transactions_connection check ((origin = 'AGGREGATOR') = (bank_connection_id is not null)),
    add constraint ck_transactions_withdrawn check (withdrawn_at is null
        or (status = 'PENDING' and origin = 'AGGREGATOR' and deleted_at is not null)),
    add constraint ck_transactions_suspicion check ((duplicate_of_id is null or duplicate_of_id <> id)
        and (duplicate_dismissed_at is null or duplicate_of_id is null));

-- sem deleted_at: a excluída segue ocupando o par, e por isso não renasce. Os dois com predicado: um único sem ele faria
-- das colunas chave da linha, e mudar o id externo passaria a esperar quem insere filha nela, até o deadlock
create unique index ux_transactions_external on transactions (bank_connection_id, external_id)
    where bank_connection_id is not null;
create unique index ux_transactions_file_external on transactions (account_id, external_id)
    where bank_connection_id is null;
