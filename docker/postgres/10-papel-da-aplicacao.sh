#!/bin/sh
# Cria o papel restrito da aplicação (decisão D5, M-0005). Roda no primeiro start do volume (docker-entrypoint-initdb.d)
# e pode ser aplicado de novo à mão num volume antigo: é idempotente. A senha vem só do ambiente (POSTGRES_APP_PASSWORD).
# O dono (POSTGRES_USER) segue sendo quem roda o Flyway; a aplicação só tem DML, e nada de UPDATE/DELETE/TRUNCATE em audit_log.

psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" <<'SQL'
\getenv senha POSTGRES_APP_PASSWORD

select format('create role fintrack_app login password %L', :'senha')
where not exists (select 1 from pg_roles where rolname = 'fintrack_app')
\gexec

select format('alter role fintrack_app login password %L', :'senha')
\gexec

grant usage on schema public to fintrack_app;
grant select, insert, update, delete on all tables in schema public to fintrack_app;
grant usage, select on all sequences in schema public to fintrack_app;

-- tabelas e sequências criadas pelo dono nas próximas migrations já nascem com DML para a aplicação
alter default privileges in schema public grant select, insert, update, delete on tables to fintrack_app;
alter default privileges in schema public grant usage, select on sequences to fintrack_app;

-- a trilha nunca é alterada nem apagada pela aplicação (vale também ao reaplicar o script num volume que já a tem)
do $$
begin
    if to_regclass('public.audit_log') is not null then
        revoke update, delete, truncate on public.audit_log from fintrack_app;
    end if;
end
$$;
SQL
