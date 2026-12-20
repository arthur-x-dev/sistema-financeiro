#!/usr/bin/env bash
# S2 do ADR-0002: a imagem do backend. Uso: tests/smoke/imagem.sh [imagem]   (padrão: fintrack-backend:local,
# a que `task image` constrói). Não precisa subir o contêiner.
# Prova: usuário diferente de root; HEALTHCHECK definido em forma exec (a imagem é distroless, sem shell); nada de
#        .env, chave privada, .git ou src/test no sistema de arquivos; nenhum jar leva testsupport, JUnit ou Mockito.
# Mata: USER root/ausente; HEALTHCHECK ausente ou CMD-SHELL; `COPY . .` que leva .env/src/test; jar com dependência de
#       teste empacotada.
set -uo pipefail
IMAGEM="${1:-${FINTRACK_IMAGEM:-fintrack-backend:local}}"
falhas=0
falha() { echo "FALHA: $*"; falhas=$((falhas + 1)); }
ok() { echo "ok: $*"; }

if ! docker image inspect "$IMAGEM" >/dev/null 2>&1; then
  echo "FALHA: imagem '$IMAGEM' não existe (rode: task image)"
  exit 1
fi

usuario="$(docker image inspect -f '{{.Config.User}}' "$IMAGEM")"
case "$usuario" in
  ""|root|0|0:0|root:root) falha "usuário da imagem é '$usuario' (esperado não-root)" ;;
  *) ok "usuário não-root: $usuario" ;;
esac

teste="$(docker image inspect -f '{{if .Config.Healthcheck}}{{index .Config.Healthcheck.Test 0}}{{else}}ausente{{end}}' "$IMAGEM")"
[ "$teste" = "CMD" ] && ok "HEALTHCHECK em forma exec" || falha "HEALTHCHECK: '$teste' (esperado CMD; distroless não tem shell)"

trabalho="$(mktemp -d "${TMPDIR:-/tmp}/fintrack-imagem.XXXXXX")"
cid="$(docker create "$IMAGEM")"
docker export "$cid" > "$trabalho/fs.tar"
docker rm "$cid" >/dev/null
tar -tf "$trabalho/fs.tar" > "$trabalho/lista.txt"

proibidos="$(grep -E '(^|/)\.env(\.[^/]*)?$|\.(pem|key|p12|jks)$|(^|/)id_rsa|(^|/)\.git(/|$)|(^|/)src/test(/|$)' "$trabalho/lista.txt" || true)"
[ -z "$proibidos" ] && ok "sem .env, chave, .git nem src/test" || { falha "arquivos proibidos na imagem:"; echo "$proibidos" | head -n 10 | sed 's/^/    /'; }

mapfile -t jars < <(grep -E '\.jar$' "$trabalho/lista.txt")
if [ "${#jars[@]}" -eq 0 ]; then
  falha "nenhum jar na imagem"
fi
for jar in "${jars[@]}"; do
  tar -xOf "$trabalho/fs.tar" "$jar" > "$trabalho/app.jar" 2>/dev/null || continue
  if unzip -l "$trabalho/app.jar" 2>/dev/null | grep -Eq 'com/fintrack/testsupport/|org/junit/|org/mockito/|/test-classes/'; then
    falha "$jar leva classes de teste"
  else
    ok "$jar sem classes de teste"
  fi
done

if [ "$falhas" -gt 0 ]; then
  echo "$falhas verificação(ões) falharam"
  exit 1
fi
echo "imagem $IMAGEM: ok"
