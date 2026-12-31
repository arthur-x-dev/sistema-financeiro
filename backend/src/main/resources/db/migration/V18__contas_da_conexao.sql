-- V18 (M-0065): de qual conexão bancária a conta veio e como o banco a chama (Fase 3). Os dois ou nenhum: a conta manual,
-- e toda a que já existe, fica sem eles. Só acréscimo, sem tocar no dado.
alter table accounts
    add column bank_connection_id uuid,
    add column external_id        text,
    add constraint fk_accounts_bank_connection foreign key (bank_connection_id) references bank_connections (id)
        on delete restrict,
    add constraint ck_accounts_external check ((bank_connection_id is null) = (external_id is null));

-- o predicado não filtra as excluídas: a excluída continua ocupando o par, e por isso não renasce. Ele existe porque, sem
-- ele, o Postgres trata external_id como coluna de chave, a adoção toma a trava que conflita com a da chave estrangeira das
-- transações, e entra em deadlock com a transferência
create unique index ux_accounts_external on accounts (bank_connection_id, external_id) where bank_connection_id is not null;
