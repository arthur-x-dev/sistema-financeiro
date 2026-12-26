-- V8 (M-0013): um só consentimento vigente por usuário e finalidade; os encerrados são quantos houver. Não altera dado: se já
-- existirem dois vigentes, a migration falha e uma pessoa decide qual vale.
create unique index ux_consents_vigente on consents (user_id, purpose) where revoked_at is null;
