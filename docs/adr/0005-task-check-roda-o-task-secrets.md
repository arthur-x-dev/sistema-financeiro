# ADR-0005 — O `task check` roda também o `task secrets`; a prova do gitleaks roda em `task secrets:test`, no CI

- **Status:** aceito (pelo Arthur em 2026-12-22, no gate da M-0026, com P4 a P6 como recomendadas)
- **Data:** 2026-12-22
- **Origem:** ficha [M-0026](../mudancas/M-0026-hook-de-segredos-e-secrets-no-check.md), que fecha a causa `R` da
  [M-0025](../mudancas/M-0025-gitleaks-verde-no-pr-8.md); complementa o [ADR-0002](0002-estrategia-de-testes.md)
  (linha «`task check` passa a rodar…», ao fim da tabela de alvos) sem superá-lo
- **Depende de resposta do Arthur:** não

## Contexto

O ADR-0002 fixa o `task check` como `hooks:test` + `lint` + `test` + `db:check` (+ `test:web` após a Fase 1). O
gitleaks (`task secrets`) ficou só no CI. Na M-0025, o job `secrets` do PR #8 achou dois literais («leaks found: 2») que
nada tinha barrado antes do envio: nem o `task check`, nem o hook `check-secrets.py`. A causa `R` (regra/ferramenta do
loop) pediu que a mesma varredura rodasse antes do commit.

Havia três pontos a decidir: se o `check` passa a exigir Docker (o `task secrets` é o gitleaks v8.30.1 em contêiner);
onde roda a prova de que a configuração morde (`tests/secrets/gitleaks.sh`, que cria repositórios descartáveis e chama o
próprio `task secrets`); e se o `task secrets` passa a ver o que ainda não foi commitado.

## Decisão

1. O alvo `check` do `Taskfile.yml` roda, nesta ordem: `hooks:test`, `lint`, `test`, `db:check`, `secrets` (e
   `test:web` quando entrar, conforme o ADR-0002). O `task check` exige Docker.
2. A prova do gitleaks roda no alvo próprio `task secrets:test` (`bash tests/secrets/gitleaks.sh`). Ele roda no job
   `secrets` do CI, depois do `task secrets`. Não entra no `check` nem nos `cmds` de `secrets`: o script chama
   `task secrets`, e isso viraria recursão.
3. O `task secrets` continua varrendo só o histórico commitado. O que ainda não entrou num commit é **buraco
   declarado**: quem cobre antes do commit é o hook `check-secrets.py`, que não olha `.md`. A rede de fundo é o
   `task secrets` rodado depois de cada commit (no `check` seguinte e no CI).

## Consequências

- **Passa a ser verdade:** um segredo já commitado reprova o `task check` local, antes do `git push`, e não só o CI.
- **Fica mais caro:** o `task check` não roda sem Docker. O resto do ADR-0002 segue valendo sem mudança.
- **Leitura:** a linha 367 do ADR-0002 («`task check` passa a rodar…») é lida junto com este ADR, que acrescenta o
  `secrets` à lista.
- **`implementador`:** rode `task check` com Docker no ar; achado do gitleaks é falha, não aviso.
- **`qa-tester`:** o `secrets:test` é o lugar da prova de que a `.gitleaks.toml` morde; caso novo de segredo vai no
  `gitleaks.sh`, não no `check`.
- **`docs-writer`:** o `README.md` descreve o `check` com `secrets` e o pré-requisito de Docker (feito na M-0026).
- **`.claude/**`:** nenhum ajuste pedido por este ADR (o hook de segredos é da M-0026, sob `causa: M-0025 R`).

## Alternativas rejeitadas

- **Editar a linha 367 do ADR-0002** — ADR aceito não se reescreve (regra 1 do `0000-modelo.md`).
- **Alvo `check:ci` separado com o `secrets`** — não barra nada se ninguém o rodar; o buraco da M-0025 continuaria.
- **`gitleaks.sh` dentro do `check`** — Docker e repositórios descartáveis a cada commit, para provar uma configuração
  que muda raramente; o CI já roda a prova em todo PR.
