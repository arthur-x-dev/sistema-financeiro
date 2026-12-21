# Privilégios do Postgres: como provar uma migration que revoga

Vale para toda ficha que mexer em privilégio de `fintrack_app` (V3 em diante, M-0006+). Origem: M-0005, que
precisou de duas rodadas de mutantes para descobrir isto (`docs/mudancas/M-0005-trilha-de-auditoria-com-papel-restrito.md`,
seção `## Confronto`).

## Como os papéis nascem

- O **dono** roda o Flyway; `fintrack_app` é a aplicação. O papel vem de `docker/postgres/10-papel-da-aplicacao.sh`,
  idempotente.
- O script concede DML (`select, insert, update, delete`) por `GRANT ... ON ALL TABLES` e por
  `ALTER DEFAULT PRIVILEGES`, e **nunca concede `TRUNCATE`**. Ele termina reaplicando
  `revoke update, delete, truncate` em `audit_log`, porque o `GRANT ... ON ALL TABLES` devolveria DML à tabela.
- A V2 (`backend/src/main/resources/db/migration/V2__trilha_de_auditoria.sql`) também revoga, guardada por
  `pg_roles` (sem o papel, a migration não revoga nada).
- Num `up` real, **quem revoga é a V2**: o `initdb.d` roda antes de a tabela existir, então o `revoke` do script
  não encontra `audit_log` nesse momento.

## A armadilha

Reaplicar o script no Postgres singleton de `backend/src/test/java/com/fintrack/testsupport/DoisPapeis.java` faz a
restrição passar a vir do script, não da V2. Com a ordem aleatória dos métodos, a V2 deixa de ser provada nos testes
que rodam depois, e o mutante «V2 sem `truncate`» sobrevive.

Pior: como o script nunca concede `TRUNCATE`, **nenhum teste que parta do script enxerga um `revoke` sem `truncate`**,
nem na melhor ordem.

## Regras para fichas futuras

1. Teste que muta privilégio ou reaplica o script usa um **Postgres próprio** (Testcontainers com `docker/postgres/`
   montada em `/docker-entrypoint-initdb.d`), nunca o singleton de `DoisPapeis`.
2. Migration que revoga é provada **partindo de um papel que tinha o privilégio**: o dono faz
   `alter default privileges in schema public grant all on tables to fintrack_app` antes de migrar; depois
   confere `has_table_privilege` falso e `42501` para cada comando revogado, com o que deve continuar (INSERT) funcionando.
3. Tabela nova nasce com DML para `fintrack_app` por `ALTER DEFAULT PRIVILEGES`, **sem GRANT na migration**.
   Restrição nova pede `REVOKE` na migration e também no fim do script, se o script a apagaria ao ser reaplicado.
4. Meça o teste com mutante (retirar o `revoke`, tirar um privilégio da lista, apagar o bloco) em mais de uma rodada:
   a ordem é aleatória e uma rodada só pode enganar.

## Testes de referência

Em `backend/src/test/java/com/fintrack/migration/PapelDaAplicacaoIT.java`:

- `deve_rodar_o_script_de_novo_sem_erro_e_sem_perder_a_restricao_quando_o_volume_ja_existe`: prova o `revoke` do
  script, em Postgres próprio.
- `deve_revogar_update_delete_e_truncate_pela_propria_v2_quando_o_papel_ja_os_recebeu_por_privilegio_padrao`: prova a
  V2 sozinha, sem reaplicar o script.
