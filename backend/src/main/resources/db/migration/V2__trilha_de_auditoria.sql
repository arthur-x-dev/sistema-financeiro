-- V2 (M-0005): a trilha de auditoria imutável (ADR-0001 seção 3) e a restrição de privilégio da aplicação (decisão D5).

create table audit_log (
    id             bigint      generated always as identity,
    actor_user_id  uuid,
    action         text        not null,
    entity_type    text        not null,
    entity_id      uuid,
    occurred_at    timestamptz not null,
    correlation_id text,
    ip_hash        bytea,
    details        jsonb       not null,
    constraint pk_audit_log primary key (id)
);

create index ix_audit_log_entidade on audit_log (entity_type, entity_id);
create index ix_audit_log_ator_quando on audit_log (actor_user_id, occurred_at);

-- A aplicação conecta com o papel fintrack_app (criado por docker/postgres/): ela só acrescenta e lê a trilha.
-- Sem o papel (banco de teste padrão, dev sem compose) a migration segue sem revogar nada.
do $$
begin
    if exists (select 1 from pg_roles where rolname = 'fintrack_app') then
        revoke update, delete, truncate on audit_log from fintrack_app;
    end if;
end
$$;
