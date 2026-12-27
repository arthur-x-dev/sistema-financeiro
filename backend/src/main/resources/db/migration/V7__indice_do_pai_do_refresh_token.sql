-- V7 (M-0009): sem este índice, cada refresh token que o job de limpeza apaga faz a chave estrangeira de parent_id varrer a
-- tabela inteira, à procura de filhos.
create index ix_refresh_tokens_pai on refresh_tokens (parent_id);
