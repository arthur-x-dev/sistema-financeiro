# sistema-financeiro — CLAUDE.md

Sistema financeiro do Arthur, construído com o framework de `claude-backprop` (kit/base 0.2.0, ver
`.claude/framework.json`). Toda mudança passa pelo loop: expectativa → diff → causa → ajuste.

**Quem valida é o Arthur.** É dele a `main`, a aprovação em cada gate e a confirmação das causas.

## O loop

1. `/expectativa` — o `qa-tester` escreve a ficha em `docs/mudancas/M-NNNN-*.md` e os testes
   **vermelhos**, commitados antes do código. Gate: o Arthur aprova a ficha.
2. Implementação — o hook de escopo recusa escrita fora de `arquivos:` da ficha.
3. `/confrontar` — `task confrontar` + veredito CONFORME / DIVERGE, com causa `E`/`I`/`R`/`D`/`?`.
4. `/session-end` — diff lido, ficha fechada, commit proposto e aprovado.

Toda delegação a subagente leva o bloco de `docs/references/subagent-checklist.md` no prompt.

## Regras

1. O `Taskfile.yml` é a única porta de comando. `task hooks:test` depois de mexer em `.claude/hooks/`.
2. A stack é a do ADR-0001 (Java 21, Spring Boot 4 em `backend/`, React 19 em `frontend/` a partir
   do fim da Fase 1) e a estratégia de testes é a do ADR-0002. Mudar qualquer uma é ADR novo, do
   `tech-lead`. Os `AJUSTE` de `.claude/**` foram preenchidos na M-0001.
3. Ajuste em `.claude/**` segue o desenho 0011: commit `fix(framework):`/`feat(framework):` com
   `causa: M-NNNN <letra>`, para poder subir ao kit por diff.
4. Conventional Commits; nunca `git push` sem pedido explícito do Arthur. Docs em pt-BR.
