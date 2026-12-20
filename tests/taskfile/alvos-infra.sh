#!/usr/bin/env bash
# Prova (M-0002, frentes C e D): o Taskfile.yml expõe os alvos de infraestrutura local, imagem, smoke e segurança da
# Fase 0 (ADR-0001 seção 6 e ADR-0002 seção 11), cada um com `desc`, e os comandos têm a forma prometida: `up` espera
# os serviços (--wait); `down`, `up` e `smoke` nunca apagam volume; `smoke` sobe o compose e roda tests/smoke/smoke.sh;
# `image:test` roda tests/smoke/imagem.sh. Os alvos de build, teste e qualidade (M-0001) ficam em tests/taskfile/alvos.sh.
# Mata: alvo removido ou renomeado; `docker compose down -v`; `up` sem --wait; alvo sem `desc`;
#       `smoke` que não sobe o compose; `image:test` que não roda o script.
# Roda por `task test` (ScriptsDeComposeTest) e à mão: `bash tests/taskfile/alvos-infra.sh`.
# A saída de `task --dry` é lida sem cor: todo `task --dry` roda com NO_COLOR=1 (CI=true ou FORCE_COLOR a coloririam; M-0003).
set -uo pipefail
cd "$(dirname "$0")/../.."

falhas=0
falha() { echo "FALHA: $*"; falhas=$((falhas + 1)); }
ok() { echo "ok: $*"; }

esperados=(up down image image:test smoke secrets scan)

lista="$(task --list-all --json 2>&1)" || { echo "FALHA: task --list-all --json não rodou:"; echo "$lista"; exit 1; }
nomes_e_desc="$(printf '%s' "$lista" | python3 -I -c '
import json, sys
for t in json.load(sys.stdin)["tasks"]:
    print(t["name"] + "\t" + (t.get("desc") or ""))
')"

for alvo in "${esperados[@]}"; do
  linha="$(printf '%s\n' "$nomes_e_desc" | awk -F'\t' -v a="$alvo" '$1 == a { print; exit }')"
  if [ -z "$linha" ]; then
    falha "alvo ausente: task $alvo"
  elif [ -z "$(printf '%s' "$linha" | cut -f2)" ]; then
    falha "alvo sem desc: task $alvo"
  else
    ok "task $alvo"
  fi
done

seco() { NO_COLOR=1 task --dry "$@" 2>&1; }

saida="$(seco up)"
printf '%s\n' "$saida" | grep -Eq 'docker compose .*up .*--wait' || falha "task up não usa 'docker compose up ... --wait'"

saida="$(seco down)"
printf '%s\n' "$saida" | grep -Eq 'docker compose .*down' || falha "task down não chama 'docker compose down'"

# nenhum caminho do Taskfile apaga volume (guardrail do ADR-0001 seção 6): nem no texto, nem no que roda de fato
apaga_volume='down[^#]*[[:space:]](-v|--volumes)([^[:alnum:]-]|$)'
for alvo in up down smoke; do
  if NO_COLOR=1 task --dry "$alvo" 2>&1 | grep -Eq "$apaga_volume"; then
    falha "task $alvo executa 'down -v/--volumes'"
  fi
done

saida="$(seco smoke)"
printf '%s\n' "$saida" | grep -Eq 'up .*--wait' || falha "task smoke não sobe o compose com --wait"
printf '%s\n' "$saida" | grep -q 'tests/smoke/smoke.sh' || falha "task smoke não roda tests/smoke/smoke.sh"

saida="$(seco image:test)"
printf '%s\n' "$saida" | grep -q 'tests/smoke/imagem.sh' || falha "task image:test não roda tests/smoke/imagem.sh"

if [ "$falhas" -gt 0 ]; then
  echo "$falhas verificação(ões) falharam"
  exit 1
fi
echo "Taskfile.yml: alvos de infraestrutura local, imagem, smoke e segurança presentes e com a forma prometida"
