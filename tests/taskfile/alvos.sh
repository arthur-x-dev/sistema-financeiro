#!/usr/bin/env bash
# Prova (M-0001, frentes A e B): o Taskfile.yml expõe os alvos de build, teste e qualidade da Fase 0 (ADR-0001
# seção 6 e ADR-0002 seção 11), cada um com `desc`, e os comandos têm a forma prometida: `task check` agrega
# hooks:test + lint + test + db:check + secrets (M-0026); `secrets:test` roda o tests/secrets/gitleaks.sh; nenhum caminho apaga volume; `test:filtro` e `test:tag` repassam o argumento.
# Os alvos de compose, imagem, smoke e segurança (M-0002) ficam em tests/taskfile/alvos-infra.sh.
# Mata: alvo removido ou renomeado; `check` sem db:check ou sem secrets; `secrets:test` ausente ou que não roda o script; `docker compose down -v` no Taskfile;
#       `test:filtro` que ignora a classe pedida; alvo sem `desc`.
# Roda por `task test` (ScriptsDeInfraTest) e à mão: `bash tests/taskfile/alvos.sh`.
# A saída de `task --dry` é lida sem cor: todo `task --dry` roda com NO_COLOR=1 (CI=true ou FORCE_COLOR a coloririam; M-0003).
set -uo pipefail
cd "$(dirname "$0")/../.."

falhas=0
falha() { echo "FALHA: $*"; falhas=$((falhas + 1)); }
ok() { echo "ok: $*"; }

esperados=(test test:it test:e2e test:tag test:filtro test:noturno cover verify lint build dev
  db:migrate db:check api:export api:check mutation mutation:diff
  check hooks:test confrontar secrets:test)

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

# check = hooks:test + lint + test + db:check + secrets (ADR-0002 seção 11, última linha; secrets pela M-0026)
saida="$(seco check)"
for alvo in hooks:test lint test db:check secrets; do
  printf '%s\n' "$saida" | grep -q "^task: \[$alvo\]" || falha "task check não executa [$alvo]"
done

# M-0026: secrets:test prova que a configuração do gitleaks morde. Fica fora do check; e o `secrets` não o chama, porque
# o script roda `task secrets` por dentro (recursão).
printf '%s\n' "$saida" | grep -q '^task: \[secrets:test\]' && falha "task check executa [secrets:test] (é só do CI)"
saida_st="$(seco secrets:test)"
printf '%s\n' "$saida_st" | grep -q 'tests/secrets/gitleaks\.sh' || falha "task secrets:test não roda tests/secrets/gitleaks.sh"
saida_s="$(seco secrets)"
printf '%s\n' "$saida_s" | grep -q 'gitleaks\.sh' && falha "task secrets roda o gitleaks.sh (recursão: o script chama task secrets)"

# nenhum caminho do Taskfile apaga volume (guardrail do ADR-0001 seção 6): nem no texto, nem no que roda de fato
apaga_volume='down[^#]*[[:space:]](-v|--volumes)([^[:alnum:]-]|$)'
if grep -Eq "$apaga_volume" Taskfile.yml; then
  falha "Taskfile.yml contém 'down -v/--volumes'"
fi
for alvo in dev; do
  if NO_COLOR=1 task --dry "$alvo" 2>&1 | grep -Eq "$apaga_volume"; then
    falha "task $alvo executa 'down -v/--volumes'"
  fi
done

saida="$(NO_COLOR=1 task --dry test:filtro -- ClasseDeExemplo 2>&1)"
printf '%s\n' "$saida" | grep -q -- '-Dtest=ClasseDeExemplo' || falha "task test:filtro não repassa -Dtest=<Classe>"

saida="$(NO_COLOR=1 task --dry test:tag -- seguranca 2>&1)"
printf '%s\n' "$saida" | grep -Eq -- '-D(groups|includeTags)=seguranca' || falha "task test:tag não filtra pela tag (-Dgroups= ou -DincludeTags=)"

saida="$(seco test)"
printf '%s\n' "$saida" | grep -Eq 'mvnw' || falha "task test não roda o Maven wrapper"
printf '%s\n' "$saida" | grep -Eq '(^|[[:space:]])verify([[:space:]]|$)' && falha "task test roda 'verify' (deve ser só a unidade, sem contêiner)"

saida="$(seco cover)"
printf '%s\n' "$saida" | grep -Eq 'mvnw.* verify' || falha "task cover não roda './mvnw verify' (gate do JaCoCo)"

if [ "$falhas" -gt 0 ]; then
  echo "$falhas verificação(ões) falharam"
  exit 1
fi
echo "Taskfile.yml: alvos de build, teste e qualidade presentes e com a forma prometida"
