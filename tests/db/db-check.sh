#!/usr/bin/env bash
# Prova: `task db:check` (ADR-0002 4.5 item 4) recusa migration já aplicada alterada, apagada ou renomeada, e
# aceita migration nova e qualquer mudança fora do diretório. Monta um repositório descartável, com um `origin`
# local (nada de rede, nada de push), copia o Taskfile.yml (e scripts/, se o alvo os usar) e roda `task db:check`.
# Mata: check que só olha status M; que ignora D ou R; que olha só o working tree e não os commits da branch;
#       que falha em V<n> novo; que não nomeia o arquivo ofensor na saída.
# O diretório temporário fica para o sistema operacional limpar: os scripts do repositório não usam `rm -r`
# (regra 6 do checklist de subagente).
set -uo pipefail
raiz="$(cd "$(dirname "$0")/../.." && pwd)"
trabalho="$(mktemp -d "${TMPDIR:-/tmp}/fintrack-dbcheck.XXXXXX")"
repo="$trabalho/repo"
migracoes="backend/src/main/resources/db/migration"
falhas=0

falha() { echo "FALHA: $*"; falhas=$((falhas + 1)); }
ok() { echo "ok: $*"; }
g() { git -C "$repo" "$@"; }

mkdir -p "$repo/$migracoes"
git -C "$repo" init -q -b main
g config user.email "test@exemplo.test"
g config user.name "test"
printf 'select 1;\n' > "$repo/$migracoes/V1__inicio.sql"
cp "$raiz/Taskfile.yml" "$repo/"
[ -d "$raiz/scripts" ] && cp -r "$raiz/scripts" "$repo/"
g add -A && g commit -q -m "base"
git clone -q --bare "$repo" "$trabalho/origem.git"
g remote add origin "$trabalho/origem.git"
g fetch -q origin

# roda o check numa branch nova a partir da main; $1 = descrição, $2 = esperado (0 ou nao0), $3 = trecho exigido na saída
cenario() {
  local descricao="$1" esperado="$2" trecho="${3:-}"
  local saida status
  saida="$(cd "$repo" && task db:check 2>&1)"; status=$?
  if [ "$esperado" = "0" ] && [ "$status" -ne 0 ]; then
    falha "$descricao: esperava sucesso, saiu $status"; echo "$saida" | sed 's/^/    /'
  elif [ "$esperado" = "nao0" ] && [ "$status" -eq 0 ]; then
    falha "$descricao: esperava falha, saiu 0"
  elif [ "$esperado" = "nao0" ] && [ -n "$trecho" ] && ! printf '%s' "$saida" | grep -q "$trecho"; then
    falha "$descricao: a falha não nomeia '$trecho'"; echo "$saida" | sed 's/^/    /'
  else
    ok "$descricao"
  fi
}
nova_branch() { g checkout -q main && g checkout -q -b "$1"; }
commitar() { g add -A && g commit -q -m "$1"; }

nova_branch t-nada
cenario "sem mudança nenhuma" 0

nova_branch t-nova
printf 'select 2;\n' > "$repo/$migracoes/V2__segunda.sql"; commitar "nova migration"
cenario "migration nova V2 (status A)" 0

nova_branch t-fora
printf 'x\n' > "$repo/README.md"; commitar "arquivo fora do diretório"
cenario "mudança fora do diretório de migrations" 0

nova_branch t-altera
printf 'select 99;\n' > "$repo/$migracoes/V1__inicio.sql"; commitar "altera V1"
cenario "V1 alterada e commitada (status M)" nao0 "V1__inicio.sql"

nova_branch t-altera-wt
printf 'select 98;\n' > "$repo/$migracoes/V1__inicio.sql"
cenario "V1 alterada e ainda não commitada" nao0 "V1__inicio.sql"
g checkout -q -- "$migracoes/V1__inicio.sql"

nova_branch t-apaga
g rm -q "$migracoes/V1__inicio.sql"; commitar "apaga V1"
cenario "V1 apagada (status D)" nao0 "V1__inicio.sql"

nova_branch t-renomeia
g mv "$migracoes/V1__inicio.sql" "$migracoes/V1__renomeada.sql"; commitar "renomeia V1"
cenario "V1 renomeada (status R)" nao0 "V1__inicio.sql"

nova_branch t-mistura
printf 'select 2;\n' > "$repo/$migracoes/V2__segunda.sql"
printf 'select 97;\n' > "$repo/$migracoes/V1__inicio.sql"; commitar "V2 nova e V1 alterada"
cenario "V2 nova junto com V1 alterada" nao0 "V1__inicio.sql"

if [ "$falhas" -gt 0 ]; then
  echo "$falhas cenário(s) falharam"
  exit 1
fi
echo "task db:check: todos os cenários passaram"
