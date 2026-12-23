-- V4 (M-0007): refresh tokens (ADR-0001 seção 3). Só o SHA-256 do token é guardado. created_at não está no DER: é o que dá
-- à rotação (M-0008) o teto de vida de uma família, contado da linha raiz. Sem GRANT nem REVOKE: o DML de fintrack_app vem
-- do privilégio padrão do esquema.

create table refresh_tokens (
    id             uuid        not null,
    user_id        uuid        not null,
    family_id      uuid        not null,
    token_hash     bytea       not null,
    parent_id      uuid,
    created_at     timestamptz not null,
    expires_at     timestamptz not null,
    used_at        timestamptz,
    revoked_at     timestamptz,
    revoked_reason text,
    constraint pk_refresh_tokens primary key (id),
    constraint ux_refresh_tokens_hash unique (token_hash),
    constraint fk_refresh_tokens_user foreign key (user_id) references users (id) on delete restrict,
    constraint fk_refresh_tokens_parent foreign key (parent_id) references refresh_tokens (id) on delete restrict,
    constraint ck_refresh_tokens_revoked_reason check (revoked_reason in ('LOGOUT', 'ROTATED', 'REUSE_DETECTED'))
);

create index ix_refresh_tokens_familia on refresh_tokens (family_id);
create index ix_refresh_tokens_usuario_expiracao on refresh_tokens (user_id, expires_at);
