-- V5 (M-0011): tokens de redefinição de senha (ADR-0001 seção 3). Só o SHA-256 do token é guardado. O índice parcial garante
-- um link vivo por usuário. Sem GRANT nem REVOKE: o DML de fintrack_app vem do privilégio padrão do esquema.

create table password_reset_tokens (
    id         uuid        not null,
    user_id    uuid        not null,
    token_hash bytea       not null,
    expires_at timestamptz not null,
    used_at    timestamptz,
    constraint pk_password_reset_tokens primary key (id),
    constraint ux_password_reset_tokens_hash unique (token_hash),
    constraint fk_password_reset_tokens_user foreign key (user_id) references users (id) on delete restrict
);

create unique index ux_password_reset_tokens_vivo on password_reset_tokens (user_id) where used_at is null;
