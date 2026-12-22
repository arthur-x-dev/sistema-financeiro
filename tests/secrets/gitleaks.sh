#!/usr/bin/env bash
# S3 do ADR-0002: prova que `task secrets` + `.gitleaks.toml` MORDEM. Monta um repositório descartável com o
# Taskfile.yml e o .gitleaks.toml do projeto e roda `task secrets` nele (precisa de Docker, por isso não roda no
# `task test`). Roda por `task secrets:test`, no job `secrets` do CI, e não dentro do `task secrets` (recursão) (M-0026).
# Prova: repositório limpo passa; credencial com cara de real (gerada em tempo de execução, nunca em literal) é
#        achado; valor com prefixo test/fake/dummy/exemplo/segredo é liberado.
# Mata: `task secrets` que não escaneia o diretório corrente; `.gitleaks.toml` sem useDefault; allowlist larga
#       demais (libera tudo) ou estreita demais (acusa valor de teste).
# A saída do `task secrets` é capturada por pipe: o `task` snap aninhado morre sem saída (201) com stdout em arquivo (M-0026).
# O diretório temporário fica para o sistema operacional limpar (sem `rm -r` nos scripts do repositório).
set -uo pipefail
raiz="$(cd "$(dirname "$0")/../.." && pwd)"
falhas=0
falha() { echo "FALHA: $*"; falhas=$((falhas + 1)); }
ok() { echo "ok: $*"; }

novo_repo() {
  local d
  d="$(mktemp -d "${TMPDIR:-/tmp}/fintrack-gitleaks.XXXXXX")"
  git -C "$d" init -q -b main
  git -C "$d" config user.email "test@exemplo.test"
  git -C "$d" config user.name "test"
  cp "$raiz/Taskfile.yml" "$raiz/.gitleaks.toml" "$d/"
  [ -d "$raiz/scripts" ] && cp -r "$raiz/scripts" "$d/"
  printf '# exemplo\n' > "$d/README.md"
  echo "$d"
}
aleatorio() { LC_ALL=C tr -dc "$1" < /dev/urandom | head -c "$2"; }
rodar() { (cd "$1" && git add -A && git commit -q -m "c" && task secrets 2>&1 | cat >"$1/saida.txt"); }

limpo="$(novo_repo)"
rodar "$limpo" && ok "repositório limpo passa" || { falha "repositório limpo foi acusado"; sed 's/^/    /' "$limpo/saida.txt"; }

real="$(novo_repo)"
printf 'aws_access_key_id = "AKIA%s"\naws_secret_access_key = "%s"\n' "$(aleatorio 'A-Z0-9' 16)" "$(aleatorio 'A-Za-z0-9' 40)" > "$real/config.txt"
# Sair diferente de zero não basta: o `task` que nem chegou ao gitleaks também sai assim.
if rodar "$real"; then falha "credencial aleatória NÃO foi acusada"
elif grep -q 'leaks found: [1-9]' "$real/saida.txt"; then ok "credencial com cara de real é achado"
else falha "task secrets quebrou sem acusar a credencial"; sed 's/^/    /' "$real/saida.txt"
fi

teste="$(novo_repo)"
printf 'api_key = "test-%s"\n' "$(aleatorio 'A-Za-z0-9' 32)" > "$teste/config.txt"
rodar "$teste" && ok "valor com prefixo test liberado" || { falha "valor com prefixo test foi acusado"; sed 's/^/    /' "$teste/saida.txt"; }

if [ "$falhas" -gt 0 ]; then
  echo "$falhas verificação(ões) falharam"
  exit 1
fi
echo "task secrets: mordeu onde devia e deixou passar o que devia"
