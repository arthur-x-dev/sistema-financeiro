-- V6 (M-0009): access tokens revogados no logout (ADR-0002 M3), a reserva durável do Redis. Só o jti e a validade, sem
-- usuário nem token; o job de limpeza apaga o que venceu. Sem GRANT nem REVOKE: o DML de fintrack_app vem do privilégio
-- padrão do esquema.

create table revoked_access_tokens (
    jti        uuid        not null,
    expires_at timestamptz not null,
    constraint pk_revoked_access_tokens primary key (jti)
);

-- O expurgo procura pela validade.
create index ix_revoked_access_tokens_expiracao on revoked_access_tokens (expires_at);
