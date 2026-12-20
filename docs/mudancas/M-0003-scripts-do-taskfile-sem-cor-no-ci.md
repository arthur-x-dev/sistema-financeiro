---
id: M-0003
titulo: Os scripts de Taskfile leem `task --dry` sem cor, também no CI
origem: PR #1 (execução 50577170375 do GitHub Actions, job `test`/E1) e verificação manual 5 do confronto da M-0002 (docs/mudancas/M-0002-fase-0-infra-local-ci-e-scans.md)
status: fechada
expectativa_commit: ee23bf6
ultimo_commit: 0eb2dce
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
Feito por outro `qa-tester`, independente do que escreveu o vermelho e a correção.

**Relatório mecânico** (`task confrontar -- M-0003`, janela desde ee23bf6): tests/taskfile/alvos-infra.sh e
tests/taskfile/alvos.sh dentro do escopo, 0 fora → CONFORME (mecânico). A ficha aparece modificada só por `expectativa_commit` e `status:`.

**Suíte**
- `task test:filtro -- ScriptsNoAmbienteDeCiTest`: 6 casos, 0 falhas (em ee23bf6: 4 de 6 vermelhos, pelo motivo certo, conforme a ficha).
- `task test`: 149 testes, 0 falhas, BUILD SUCCESS. `task check`: exit 0.
- `bash tests/taskfile/alvos.sh` e `alvos-infra.sh` com `CI=true`, `FORCE_COLOR=1` e as duas juntas (NO_COLOR removido): os seis → exit 0.
- `git diff ee23bf6 -- backend/src/test`: vazio. O `ScriptsNoAmbienteDeCiTest` não foi alterado depois da expectativa. `Taskfile.yml`: diff vazio.
- Não verificado aqui: o item «job `test` (E1) do PR #1 passa no Actions» de «Pronto quando». Só se prova depois do push (o confronto não faz push).

**Mutantes** (um por vez, `Edit`, restauração pelo `Edit` inverso)

| # | Mutante | Quem matou | sha256 antes → depois |
|---|---------|------------|-----------------------|
| 1 | sem `NO_COLOR=1` no `seco()` de `alvos.sh` | 3 casos: os 2 comportamentais (`CI=true`, `FORCE_COLOR=1`) e o de texto | alvos.sh `23a399a7…0eff7` → idêntico |
| 2 | sem `NO_COLOR=1` no `seco()` de `alvos-infra.sh` | só o de texto (o comportamental não pega, como a ficha declarou) | alvos-infra.sh `2aa5a31a…c59c` → idêntico |
| 3 | sem `NO_COLOR=1` no `task --dry` direto de `alvos-infra.sh` (linha do `for alvo in up down smoke`) | só o de texto | idêntico |
| 4 | sem `NO_COLOR=1` no `task --dry test:filtro` direto de `alvos.sh` | só o de texto (o `grep -- -Dtest=` não ancora, a cor não o derruba) | idêntico |

Nenhum mutante sobreviveu. Hash conferido após cada restauração; o `git status --short` final é igual ao inicial. Nenhum hook recusou.

**Análise**
- O pedido: `seco()` e cada `task --dry` direto ganham `NO_COLOR=1` (alvos.sh: 1 `seco` + 3 diretos; alvos-infra.sh: 1 `seco` + 1 direto), mais uma linha de cabeçalho em cada script. Nada além disso, e é o que «Como» prescreve. O diff fora de `tests/taskfile/*.sh` e da ficha é vazio.
- O defeito era do script, não do `Taskfile.yml`: `CI=true task --dry check | cat -v` lista `[hooks:test]`, `[lint]`, `[test]` e `[db:check]`, com códigos de cor (`^[[32m`) no início das linhas. A análise automática que sugeriu mexer no `check` estava errada.
- Ponto fraco declarado (o teste de texto exige `NO_COLOR=1` na mesma linha do `task --dry`): aceitável. Falha para o lado seguro, porque uma reformatação quebra o teste e não o esconde. Os mutantes 2, 3 e 4 só caem por ele, então ele é necessário. Fica sem cobertura um `task` chamado por outro caminho (variável, `bash -c`, `command task`); o raio da ficha não mostra nenhum hoje.
- Cobertura do caminho comportamental: só o `alvos.sh` fica vermelho de verdade quando a cor volta. O `alvos-infra.sh` não, porque seus `grep` não ancoram o início da linha. Está declarado na ficha, e o teste de texto o guarda.

**Veredito: CONFORME.** Causa proposta da origem: `E` na M-0001. Evidência: o `alvos.sh` nasceu na M-0001 com `grep -q "^task: \[$alvo\]"` e o `seco()` sem `NO_COLOR`. A expectativa assumiu saída sem cor e não previu `CI=true`. A M-0002 repetiu o padrão no `alvos-infra.sh`, de forma latente. O defeito só apareceu no CI (job `test` do PR #1, execução 50577170375), e o confronto da M-0002 já o tinha anotado na verificação manual 5. Não é `I`: o código de produção e o `Taskfile.yml` estão corretos. A confirmação da causa é do Arthur.

### Causa confirmada pelo Arthur (2026-12-20)

- **`E` na M-0001:** confirmada. O `alvos.sh` nasceu lendo a saída do `task --dry` sem prever `CI=true`; a M-0002 repetiu o padrão no `alvos-infra.sh`.

## Commits

- `ee23bf6` test(taskfile): a expectativa dos scripts sem cor no CI, vermelha
- `0eb2dce` fix(taskfile): os scripts leem o task --dry sem cor, também no CI
- Fechada em 2026-12-20, CONFORME. Varredura local de E2 e E3 com `CI=true` verde; o E1 no Actions se confere no PR #1 depois do push.
