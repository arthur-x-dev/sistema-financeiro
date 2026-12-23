#!/usr/bin/env bash
# Prova (M-0002, frentes C e D): o Taskfile.yml expõe os alvos de infraestrutura local, imagem, smoke e segurança da
# Fase 0 (ADR-0001 seção 6 e ADR-0002 seção 11), cada um com `desc`, e os comandos têm a forma prometida: `up` espera
# os serviços (--wait); `down`, `up` e `smoke` nunca apagam volume; `smoke` sobe o compose e roda tests/smoke/smoke.sh;
# `image:test` roda tests/smoke/imagem.sh. Os alvos de build, teste e qualidade (M-0001) ficam em tests/taskfile/alvos.sh.
# Mata: `up` que não aplica o script do papel em volume antigo (papel ausente), que o reaplica com o papel presente ou que sobe o app
#       antes dele; `up` que não gera a chave ES256 e o kid (M-0007); `up` que não gera POSTGRES_APP_PASSWORD e FINTRACK_AUDIT_IP_HMAC_KEY (M-0005), que não completa um .env antigo,
#       que regrava senha existente ou imprime o valor; alvo removido ou renomeado; `docker compose down -v`; `up` sem --wait; alvo sem `desc`;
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


# M-0005 (decisão D5): `task up` gera a senha do papel restrito da aplicação e a chave do HMAC do IP, no .env novo e
# também num .env que já existe e não as tem; nunca regrava o que já havia e nunca imprime o valor. Roda numa cópia do
# Taskfile em diretório temporário com um `docker` de mentira no PATH: o .env do repositório não é tocado.
novas=(POSTGRES_APP_PASSWORD FINTRACK_AUDIT_IP_HMAC_KEY)
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
mkdir -p "$tmp/bin"
# o `docker` de mentira registra cada chamada em $tmp/docker.log e responde à consulta de papel (pg_roles) com $PAPEL_EXISTE
cat > "$tmp/bin/docker" <<'FAKE'
#!/usr/bin/env bash
echo "$*" >> "$(dirname "$0")/../docker.log"
case "$*" in *pg_roles*) printf '%s\n' "${PAPEL_EXISTE:-}" ;; esac
exit 0
FAKE
chmod +x "$tmp/bin/docker"
cp Taskfile.yml "$tmp/Taskfile.yml"

valor_de() { grep -E "^$2=" "$1" | head -n 1 | cut -d= -f2-; }
roda_up() { (cd "$tmp" && PATH="$tmp/bin:$PATH" NO_COLOR=1 task up 2>&1); }

# 1. sem .env: nasce com as quatro senhas antigas e as duas novas, cada nova com 32 caracteres ou mais
rm -f "$tmp/.env"
saida="$(roda_up)"
for nome in "${novas[@]}"; do
  v="$(valor_de "$tmp/.env" "$nome")"
  if [ "${#v}" -ge 32 ]; then ok "up sem .env gera $nome (${#v} caracteres)"; else falha "task up sem .env não gera $nome com 32+ caracteres"; fi
  [ -n "$v" ] && printf '%s' "$saida" | grep -qF "$v" && falha "task up imprimiu o valor de $nome"
done
[ -n "$(valor_de "$tmp/.env" POSTGRES_PASSWORD)" ] || falha "task up sem .env deixou de gerar POSTGRES_PASSWORD"

# 2. .env antigo (sem as variáveis novas): as novas são acrescentadas e as antigas ficam como estavam
printf 'POSTGRES_DB=fintrack\nPOSTGRES_USER=fintrack\nPOSTGRES_PASSWORD=test-senha-antiga-do-dono\nREDIS_PASSWORD=test-redis-antiga\n' > "$tmp/.env"
saida="$(roda_up)"
[ "$(valor_de "$tmp/.env" POSTGRES_PASSWORD)" = "test-senha-antiga-do-dono" ] || falha "task up regravou POSTGRES_PASSWORD de um .env existente"
[ "$(valor_de "$tmp/.env" REDIS_PASSWORD)" = "test-redis-antiga" ] || falha "task up regravou REDIS_PASSWORD de um .env existente"
for nome in "${novas[@]}"; do
  v="$(valor_de "$tmp/.env" "$nome")"
  if [ "${#v}" -ge 32 ]; then ok "up com .env antigo acrescenta $nome"; else falha "task up não acrescenta $nome a um .env que já existe"; fi
  [ -n "$v" ] && printf '%s' "$saida" | grep -qF "$v" && falha "task up imprimiu o valor de $nome (.env antigo)"
done

# 3. segunda subida: o valor gerado não muda (senão o papel criado no volume deixaria de bater com o .env)
antes="$(valor_de "$tmp/.env" POSTGRES_APP_PASSWORD)"
roda_up > /dev/null
[ "$(valor_de "$tmp/.env" POSTGRES_APP_PASSWORD)" = "$antes" ] || falha "task up trocou POSTGRES_APP_PASSWORD numa segunda subida"
[ "$(stat -c '%a' "$tmp/.env")" = "600" ] || falha ".env fora do modo 600 depois do task up"

# M-0007: `task up` gera a chave ES256 (PEM PKCS#8 em base64, uma linha) e o kid, no .env novo e num .env que não os tem;
# nunca regrava nem imprime. Mata: chave de outra curva ou formato, chave nova a cada subida, valor no terminal.
jwt=(FINTRACK_JWT_PRIVATE_KEY FINTRACK_JWT_KEY_ID)
confere_chave() {
  local v pem
  v="$(valor_de "$tmp/.env" "${jwt[0]}")"
  pem="$(printf '%s' "$v" | base64 -d 2>/dev/null)"
  printf '%s\n' "$pem" | head -n 1 | grep -q -- '-BEGIN PRIVATE' || { falha "$1: a chave do JWT não é PEM PKCS#8 em base64"; return; }
  printf '%s\n' "$pem" | openssl pkey -noout -text 2>/dev/null | grep -q 'prime256v1' || { falha "$1: a chave do JWT não é EC P-256"; return; }
  [ -n "$(valor_de "$tmp/.env" "${jwt[1]}")" ] || { falha "$1: sem o kid"; return; }
  ok "$1: chave EC P-256 e kid gerados"
}

rm -f "$tmp/.env"
saida="$(roda_up)"
confere_chave "up sem .env"
for nome in "${jwt[@]}"; do
  v="$(valor_de "$tmp/.env" "$nome")"
  [ -n "$v" ] && printf '%s' "$saida" | grep -qF "$v" && falha "task up imprimiu o valor de $nome"
done

printf 'POSTGRES_DB=fintrack\nPOSTGRES_USER=fintrack\nPOSTGRES_PASSWORD=test-senha-antiga-do-dono\n' > "$tmp/.env"
roda_up > /dev/null
confere_chave "up com .env antigo"
antes="$(grep -E '^FINTRACK_JWT_' "$tmp/.env" | sha256sum)"
roda_up > /dev/null
[ "$(grep -E '^FINTRACK_JWT_' "$tmp/.env" | sha256sum)" = "$antes" ] || falha "task up trocou a chave ou o kid numa segunda subida"
[ "$(grep -c '^FINTRACK_JWT_' "$tmp/.env")" = "2" ] || falha "task up não deixou exatamente uma linha de chave e uma de kid"

# M-0005 / P2 (volume antigo): o initdb.d só roda em volume vazio. `task up` sobe o postgres sozinho e espera ficar saudável,
# pergunta ao banco (`docker compose exec ... pg_roles`) se `fintrack_app` existe e, se NÃO existe, aplica os scripts de
# /docker-entrypoint-initdb.d por `docker compose exec`, ANTES de subir o app (o app conecta com o papel). Papel presente:
# não reaplica. Só depois vem o `up --wait --build` do compose inteiro.
printf 'POSTGRES_DB=fintrack\nPOSTGRES_USER=fintrack\nPOSTGRES_PASSWORD=test-x\nPOSTGRES_APP_PASSWORD=test-y\nFINTRACK_AUDIT_IP_HMAC_KEY=test-z\n' > "$tmp/.env"
linha_de() { grep -n -E "$1" "$tmp/docker.log" | head -n 1 | cut -d: -f1; }

: > "$tmp/docker.log"
PAPEL_EXISTE= roda_up > /dev/null
sobe_pg="$(linha_de 'up .*--wait.* postgres')"
consulta="$(linha_de 'exec .*pg_roles')"
aplica="$(linha_de 'exec .*/docker-entrypoint-initdb\.d/')"
sobe_tudo="$(linha_de 'up .*--build')"
if [ -z "$sobe_pg" ]; then falha "papel ausente: task up não sobe o postgres sozinho com --wait antes de consultar o papel"
elif [ -z "$consulta" ] || [ "$consulta" -le "$sobe_pg" ]; then falha "papel ausente: task up não consulta pg_roles depois de subir o postgres"
elif [ -z "$aplica" ] || [ "$aplica" -le "$consulta" ]; then falha "papel ausente: task up não aplica /docker-entrypoint-initdb.d por 'docker compose exec' depois da consulta"
elif [ -z "$sobe_tudo" ] || [ "$sobe_tudo" -le "$aplica" ]; then falha "papel ausente: o compose inteiro (app) sobe antes de o script do papel ser aplicado"
else ok "papel ausente: up sobe o postgres, consulta, aplica o script e só então sobe o app"; fi

: > "$tmp/docker.log"
PAPEL_EXISTE=1 roda_up > /dev/null
if [ -n "$(linha_de 'exec .*/docker-entrypoint-initdb\.d/')" ]; then falha "papel presente: task up reaplicou o script do papel"
elif [ -z "$(linha_de 'exec .*pg_roles')" ]; then falha "papel presente: task up nem consultou pg_roles (aplicaria às cegas)"
elif [ -z "$(linha_de 'up .*--build')" ]; then falha "papel presente: task up não subiu o compose inteiro"
else ok "papel presente: up consulta e não reaplica"; fi

: > "$tmp/docker.log"
PAPEL_EXISTE= roda_up > /dev/null
if grep -E -q 'down|volume|-v( |$)' "$tmp/docker.log"; then falha "task up chamou docker down/volume ao aplicar o papel (nunca apaga volume)"; else ok "aplicar o papel não apaga volume"; fi

if [ "$falhas" -gt 0 ]; then
  echo "$falhas verificação(ões) falharam"
  exit 1
fi
echo "Taskfile.yml: alvos de infraestrutura local, imagem, smoke e segurança presentes e com a forma prometida"
