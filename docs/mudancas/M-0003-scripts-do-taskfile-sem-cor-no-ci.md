---
id: M-0003
titulo: Os scripts de Taskfile leem `task --dry` sem cor, também no CI
origem: PR #1 (execução 50577170375 do GitHub Actions, job `test`/E1) e verificação manual 5 do confronto da M-0002 (docs/mudancas/M-0002-fase-0-infra-local-ci-e-scans.md)
status: expectativa
expectativa_commit:
arquivos:                      # a «implementação» é em tests/**, que só o qa-tester edita (ver «Particularidade»)
  - tests/taskfile/alvos.sh
  - tests/taskfile/alvos-infra.sh
fora_do_escopo:
  - Taskfile.yml: o `task --dry check` já lista hooks:test, lint, test e db:check; a análise automática que sugeriu mudar o `check` está errada.
  - .github/workflows/*.yml: não se define `NO_COLOR` no CI; o script é que não pode depender do ambiente de quem o chama.
  - tests/db/db-check.sh, tests/secrets/gitleaks.sh, tests/smoke/*.sh: não leem a saída colorida do `task --dry` (ver «Raio»).
  - backend/src/main/**, backend/pom.xml, `.claude/**`.
testes:
  - backend/src/test/java/com/fintrack/build/ScriptsNoAmbienteDeCiTest.java  # prova: os dois scripts passam com CI=true e com FORCE_COLOR=1 no ambiente (NO_COLOR removido) e todo `task --dry` deles carrega NO_COLOR=1 · mata: tirar o NO_COLOR=1 do `seco()` ou de um `task --dry` direto
artefatos: []
regras: [1, 2]
---

## Particularidade

A correção está em `tests/**`, que só o `qa-tester` edita (regra 5 do CLAUDE.md). Por isso a mesma função escreve o
vermelho agora e, depois do gate do Arthur, a correção dos dois scripts, e os scripts constam em `arquivos:`. O
confronto, se houver, é feito por **outro** `qa-tester`, que lê o diff dos scripts e o do teste novo.

## O quê

`bash tests/taskfile/alvos.sh` e `bash tests/taskfile/alvos-infra.sh` terminam com código 0 mesmo com `CI=true` ou
`FORCE_COLOR=1` no ambiente, porque rodam todo `task --dry` com `NO_COLOR=1`.

## Por quê

- No GitHub Actions `CI=true` faz o Task 3.55 colorir a saída (`^[[32mtask: [lint] …`). O
  `grep -q "^task: \[$alvo\]"` de `tests/taskfile/alvos.sh:43` não casa e o `ScriptsDeInfraTest` quebrou o job `test` (E1)
  do PR #1: «FALHA: task check não executa [hooks:test]/[lint]/[test]/[db:check]». E2 e E3 foram pulados.
- A causa é do teste, não do `Taskfile.yml`: `task --dry check` lista os quatro alvos.
- Reproduzido aqui (Task 3.55.0): `CI=true bash tests/taskfile/alvos.sh` → 4 `FALHA`.
- Variáveis do Task 3.55 que ligam a cor, medidas com `task --dry check | cat -v`: `CI=true` e `FORCE_COLOR=1` colorem;
  `NO_COLOR=1` vence as duas; `COLOR=0/1` e `TASK_COLOR_RESET` não mudam nada com `CI`; `TASK_COLOR_*` só troca o tom
  da cor, não a liga. Por isso o teste cobre `CI=true` e `FORCE_COLOR=1`.
- `alvos-infra.sh` tem o mesmo defeito latente (`seco()` na linha 36 e `task --dry` direto na 47); hoje passa com `CI=true`
  só porque seus `grep` não ancoram o início da linha.

## Raio (`grep -rn 'task --dry' tests backend/src/test .github`)

- Entram em `arquivos:`: `tests/taskfile/alvos.sh` (`seco()` na linha 38 e `task --dry` diretos nas linhas 52, 57 e 60) e
  `tests/taskfile/alvos-infra.sh` (`seco()` na linha 36 e `task --dry` direto na linha 47).
- Ficam fora: `tests/db/db-check.sh` roda `task db:check` de verdade e só olha código de saída e nome do arquivo
  ofensor (passa com `CI=true` e com `CI=true FORCE_COLOR=1`, medido); `tests/secrets/gitleaks.sh` e `tests/smoke/*.sh`
  precisam de Docker, não rodam em `task test` e não leem saída do `task --dry`; `WorkflowsCiTest` lê YAML, não saída do
  task; `.github/**` não usa `task --dry`.
- `CI=true bash tests/db/db-check.sh` → «todos os cenários passaram»: nada mais quebra só no CI entre os scripts sem Docker.

## Como

Nos dois scripts, `seco() { NO_COLOR=1 task --dry "$@" 2>&1; }` e os `task --dry` diretos viram
`NO_COLOR=1 task --dry …`. Nenhuma outra linha muda. Atualizar o cabeçalho de cada script para dizer que a saída é lida sem cor.

## Testes (prova · mata)

`ScriptsNoAmbienteDeCiTest` (`com.fintrack.build`, roda em `task test`, sem Docker):
- `deve_passar_quando_o_ambiente_pede_saida_colorida_do_task` (4 casos: 2 scripts × `CI=true`, `FORCE_COLOR=1`) · roda o script com a variável no ambiente e `NO_COLOR` removido · mata: `seco()` sem `NO_COLOR=1`. **Vermelho hoje só para `alvos.sh` (2 casos).** Os dois de `alvos-infra.sh` já passam: seus grep não ancoram a linha, então a cor não os derruba; ficam como guarda de regressão.
- `deve_forcar_no_color_quando_o_script_chama_task_dry` (2 casos, um por script) · lê o texto do script e exige `NO_COLOR=1` em toda linha não comentada com `task --dry` · mata: tirar o `NO_COLOR=1` do `seco()` de `alvos-infra.sh` (o comportamento não o pega, o texto sim). **Vermelho hoje nos dois.**

Saída vermelha (`task test:filtro -- ScriptsNoAmbienteDeCiTest`): `Tests run: 6, Failures: 4`; `alvos.sh com CI=true` e `com FORCE_COLOR=1`
→ «FALHA: task check não executa [hooks:test]/[lint]/[test]/[db:check]»; as duas checagens de texto → «chamadas de `task --dry` sem NO_COLOR=1».

Limite declarado: o teste de texto é frágil a reformatação (exige `NO_COLOR=1` na mesma linha do `task --dry`) e não pega um `task --dry` chamado de outro jeito; buraco aceito, o comportamental cobre o `alvos.sh`.

## Pronto quando
- [ ] `task test:filtro -- ScriptsNoAmbienteDeCiTest` passa (6 casos; 4 estavam vermelhos em `expectativa_commit`)
- [ ] `CI=true bash tests/taskfile/alvos.sh` e `CI=true bash tests/taskfile/alvos-infra.sh` → exit 0
- [ ] `task test` e `task lint` verdes
- [ ] o job `test` (E1) do PR #1 passa no GitHub Actions
- [ ] `git diff` fora de `tests/taskfile/*.sh`, do teste novo e desta ficha: vazio

## Confronto
_Preenchido pelo `qa-tester` (outro, não o autor da correção) depois do diff. Causa proposta: `E` na M-0001 (a expectativa dependia de saída sem cor)._
