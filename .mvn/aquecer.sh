#!/bin/sh
# Baixa o Maven do wrapper com nova tentativa: o mvnw não tem retry, e o maven.config só vale depois que o Maven existe.
# Usado pelo `task wrapper:aquecer` (CI) e pelo backend/Dockerfile. Com o Maven já baixado, só imprime a versão.
cd "$(dirname "$0")/.." || exit 1

tentativa=1
until ./mvnw -B -v; do
  if [ "$tentativa" -ge 5 ]; then
    echo "aquecer: o Maven não baixou em 5 tentativas" >&2
    exit 1
  fi
  echo "aquecer: tentativa $tentativa falhou; nova tentativa em 10 s" >&2
  tentativa=$((tentativa + 1))
  sleep 10
done
