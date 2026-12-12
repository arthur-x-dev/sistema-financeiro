# TODO — sistema-financeiro

## Em aberto

- [x] **Stack escolhida**: ADR-0001 aceito em 2026-12-12 (Java 21, Spring Boot 4, React 19).
- [ ] **Primeira ficha (`/expectativa`)**: M-0001, Fase 0 do ADR-0001.
- [ ] **Preencher os `AJUSTE`** na primeira ficha:
  - `.claude/settings.json`: `autoMode.environment` e o `allow` da stack;
  - `.claude/agents/implementador.md`: nome do papel, escopo, contrato e fronteira (e o `{{PROJETO}}`);
  - `.claude/agents/tech-lead.md`: o `{{PROJETO}}` e as decisões externas;
  - `.claude/agents/qa-tester.md`: o contrato de erro e o arquivo de contrato;
  - `.claude/hooks/auto-test-runner.sh`: o `case` de caminhos e as tasks de teste;
  - `.claude/hooks/config.json`: fronteira, segredos de terceiros e artefatos, quando existirem.
- [ ] **Completar `task check`** com lint, tipos e testes de unidade quando a stack existir (hoje roda só
  `hooks:test`).

## Dívidas conhecidas

- **`check_escopo_lib.campo` com campo vazio** lê o `# comentário` como valor (achado da M-0001 do
  backprop-sandbox, causa `R`). Com `--ate`, o `task confrontar` dá CONFORME sem comparar nenhum arquivo.
  Até a correção chegar pelo kit, não ponha comentário em campo vazio do frontmatter da ficha.
- Alvos de `task` citados que ainda não existem:
  - `task lint`, `task build`, `task test` e `task test:e2e` (`implementador`, `auto-test-runner.sh`,
    `/session-end`), `task test:web`, `task test:filtro`, `task test:web:filtro` (`auto-test-runner.sh`),
    `task dev` (`guard-dangerous-commands.py`) e `task db:migrate` (`settings.json`) dependem da stack;
  - `task contracts:propagate` (`hooks/config.json`) e `task limpar` (`guard-dangerous-commands.py`)
    dependem de kits não instalados (contratos, implantação).
- Os artefatos de `docs/artifacts/` serão mantidos à mão até existir gerador (ver o README de lá).
