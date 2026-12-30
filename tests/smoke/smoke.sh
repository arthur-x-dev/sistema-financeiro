#!/usr/bin/env bash
# S1 do ADR-0002: o compose sobe sem passo manual e tudo responde. Roda DEPOIS de `docker compose up -d --wait`
# com o profile `simulado` (é o que `task smoke` faz, M-0063); não derruba nada e nunca toca em volume. A única mexida no compose é recriar o `app` (passo 11).
# Prova: os 7 serviços do compose e o simulador estão de pé; o app partiu com o simulado ligado; o simulador responde os
#        stubs dos testes pela rede do compose (M-0063); o app está `healthy` pelo HEALTHCHECK da imagem; /actuator/health =
#        UP só na porta de gestão (404 na do app); env/heapdump/threaddump = 404 nas duas; o Flyway aplicou todas as
#        `V*.sql` com o dono, cadastro → login devolve o access token e o cookie (M-0007), o token abre /users/me e sem ele é 401 (M-0029), o logout revoga o access e o refresh (M-0009), os consentimentos se concedem e se revogam, com 409 no obrigatório (M-0013), a exportação é pedida e fica pronta pelo job, sem hash (M-0014), o perfil se edita com ETag (409 na velha) e a troca de senha derruba a sessão antiga (M-0012), 5 erros de senha bloqueiam o e-mail sobre o Redis (M-0010), esqueci minha senha → e-mail no Mailpit → redefinição → login com a nova (M-0011), o app conecta como `fintrack_app` sem UPDATE/DELETE em `audit_log` (M-0005); contas, categoria, lançamento, saldo, transferência e o comprovante enviado e baixado, também depois de recriar o app (M-0058); o Prometheus tem o alvo `app` UP; Grafana e Mailpit respondem.
# Mata: bearer recusado no compose ou /users/me aberto; logout que não revoga (Redis ou V6 fora do ar no compose); serviço faltando ou caído; app sem healthcheck funcional; actuator exposto na porta do app; migration não
#       aplicada; alvo do Prometheus apontando para a porta errada; MailHog no lugar do Mailpit; login quebrado no compose
#       (chave do JWT que não chega ao app, cadastro fechado); login sem bloqueio ou com o limite caído para a memória
#       (Redis inalcançável pelo app); app sem SMTP ou sem a base do link no compose; simulador que não sobe sem root ou só
#       leitura, stubs ilegíveis pelo usuário do contêiner ou não montados, agregador que não chega ligado ao app.
# Portas do host (sobrescrevíveis pelo ambiente): app 8080, gestão 8081, Prometheus 9090, Grafana 3000, Mailpit 8025.
set -uo pipefail
cd "$(dirname "$0")/../.."

APP_PORT="${APP_PORT:-8080}"
MGMT_PORT="${MGMT_PORT:-8081}"
PROMETHEUS_PORT="${PROMETHEUS_PORT:-9090}"
GRAFANA_PORT="${GRAFANA_PORT:-3000}"
MAILPIT_PORT="${MAILPIT_PORT:-8025}"
ESPERADOS="app grafana mailpit postgres prometheus rabbitmq redis simulador"
# M-0063: os mesmos valores do `task up:simulado`. Valem para o `config`, o `ps` e a recriação do app no passo 11.
export COMPOSE_PROFILES=simulado
export FINTRACK_AGGREGATOR_PROVIDER=simulado
export FINTRACK_AGGREGATOR_ALLOW_SIMULATED=true
export FINTRACK_AGGREGATOR_BASE_URL=http://simulador:8080

falhas=0
falha() { echo "FALHA: $*"; falhas=$((falhas + 1)); }
ok() { echo "ok: $*"; }
status_http() { local c; c="$(curl -s -o /dev/null -w '%{http_code}' --max-time 10 "$1" 2>/dev/null)"; echo "${c:-000}"; }
json() { python3 -I -c "import json,sys; d=json.load(sys.stdin); print($1)" 2>/dev/null; }

# 1. os sete serviços e o simulador existem no compose e estão rodando
declarados="$(docker compose config --services 2>/dev/null | sort | tr '\n' ' ' | sed 's/ $//')"
if [ "$declarados" != "$ESPERADOS" ]; then
  falha "serviços do compose: '$declarados' (esperado: '$ESPERADOS')"
else
  ok "compose declara: $declarados"
fi
rodando="$(docker compose ps --services --status running 2>/dev/null | sort | tr '\n' ' ' | sed 's/ $//')"
[ "$rodando" = "$ESPERADOS" ] && ok "todos rodando" || falha "rodando: '$rodando' (esperado: '$ESPERADOS')"

# 2. o app está healthy pelo HEALTHCHECK da própria imagem
cid="$(docker compose ps -q app 2>/dev/null | head -n 1)"
if [ -n "$cid" ]; then
  saude="$(docker inspect -f '{{if .State.Health}}{{.State.Health.Status}}{{else}}sem-healthcheck{{end}}' "$cid" 2>/dev/null)"
  [ "$saude" = "healthy" ] && ok "app healthy" || falha "app: estado de saúde '$saude'"
else
  falha "contêiner do app não encontrado"
fi

# 2b. M-0063: o app partiu com o simulado ligado (o aviso é da própria aplicação; em `prod`, só com a permissão e com
#     todas as variáveis válidas), e o simulador está healthy.
[ -n "$(docker compose logs app 2>/dev/null | grep -F 'agregador bancario simulado ligado')" ] \
  && ok "app com o agregador simulado ligado" || falha "o app não registrou o simulado ligado"
sid="$(docker compose ps -q simulador 2>/dev/null | head -n 1)"
saude="$([ -n "$sid" ] && docker inspect -f '{{.State.Health.Status}}' "$sid" 2>/dev/null)"
[ "$saude" = "healthy" ] && ok "simulador healthy" || falha "simulador: estado de saúde '$saude'"

# 2c. M-0063: pela rede do compose (do contêiner do Prometheus, que tem wget), o simulador tem um mapeamento por arquivo,
#     responde o token e aplica o template da criação de conexão, com os mesmos arquivos dos testes. A rota de conectar do
#     app ainda não existe: chega na M-0064.
sim() { docker compose exec -T prometheus wget -qO- -T 10 "$@" 2>/dev/null; }
stubs="$(ls backend/src/test/resources/wiremock/aggregator/mappings/*.json | wc -l | tr -d ' ')"
carregados="$(sim http://simulador:8080/__admin/mappings | json "d['meta']['total']")"
[ "$carregados" = "$stubs" ] && ok "simulador: $stubs stubs carregados" || falha "simulador: '$carregados' stubs (esperado $stubs)"
portador="$(sim --header 'Content-Type: application/json' --post-data '{"clientId":"test-smoke","clientSecret":"test-smoke"}' \
  http://simulador:8080/sim/v1/token | json "d['accessToken']")"
[ "$portador" = "exemplo-token-de-cliente" ] && ok "simulador: /sim/v1/token" || falha "simulador: /sim/v1/token não respondeu o stub"
criada="$(sim --header 'Authorization: Bearer exemplo' --header 'Content-Type: application/json' \
  --post-data '{"clientReference":"smoke","returnUrl":"http://localhost/volta"}' http://simulador:8080/sim/v1/connections \
  | json "d['connectionId']")"
[ "$criada" = "sim-smoke" ] && ok "simulador: template da conexão" || falha "simulador: conexão respondeu '$criada' (esperado sim-smoke)"

# 3. /actuator/health = UP na porta de gestão; 404 na porta do app
status="$(curl -s --max-time 10 "http://localhost:${MGMT_PORT}/actuator/health" | json "d['status']")"
[ "$status" = "UP" ] && ok "gestão: /actuator/health UP" || falha "gestão: /actuator/health = '$status'"
for caminho in /actuator/health /actuator/prometheus; do
  codigo="$(status_http "http://localhost:${APP_PORT}${caminho}")"
  [ "$codigo" = "404" ] && ok "porta do app: $caminho = 404" || falha "porta do app: $caminho = $codigo (esperado 404)"
done
for porta in "$APP_PORT" "$MGMT_PORT"; do
  for caminho in /actuator/env /actuator/heapdump /actuator/threaddump; do
    codigo="$(status_http "http://localhost:${porta}${caminho}")"
    [ "$codigo" = "404" ] && ok ":$porta$caminho = 404" || falha ":$porta$caminho = $codigo (esperado 404)"
  done
done

# 4. o Flyway aplicou todas as migrations (ADR-0001 seção 6: V1 + shedlock/outbox_events)
arquivos="$(ls backend/src/main/resources/db/migration/V*.sql 2>/dev/null | wc -l | tr -d ' ')"
aplicadas="$(docker compose exec -T postgres sh -c \
  'psql -U "$POSTGRES_USER" -d "$POSTGRES_DB" -tAc "select count(*) from flyway_schema_history where success"' 2>/dev/null | tr -d '[:space:]')"
if [ -n "$aplicadas" ] && [ "$arquivos" -ge 1 ] && [ "$aplicadas" = "$arquivos" ]; then
  ok "Flyway: $aplicadas migration(s) aplicada(s)"
else
  falha "Flyway: $aplicadas aplicada(s) para $arquivos arquivo(s) V*.sql"
fi

# 4b. dois papéis (M-0005, D5): o app grava como `fintrack_app` e esse papel não tem UPDATE/DELETE/TRUNCATE em audit_log;
#     as migrations ficaram com o dono (POSTGRES_USER)
conectados="$(docker compose exec -T postgres sh -c \
  'psql -U "$POSTGRES_USER" -d "$POSTGRES_DB" -tAc "select count(*) from pg_stat_activity where usename = '"'"'fintrack_app'"'"'"' 2>/dev/null | tr -d '[:space:]')"
[ -n "$conectados" ] && [ "$conectados" -ge 1 ] && ok "app conectado como fintrack_app ($conectados conexões)" || falha "nenhuma conexão do papel fintrack_app (o app usa o dono?)"
privilegios="$(docker compose exec -T postgres sh -c \
  'psql -U "$POSTGRES_USER" -d "$POSTGRES_DB" -tAc "select has_table_privilege('"'"'fintrack_app'"'"', '"'"'audit_log'"'"', '"'"'UPDATE'"'"') or has_table_privilege('"'"'fintrack_app'"'"', '"'"'audit_log'"'"', '"'"'DELETE'"'"') or has_table_privilege('"'"'fintrack_app'"'"', '"'"'audit_log'"'"', '"'"'TRUNCATE'"'"')"' 2>/dev/null | tr -d '[:space:]')"
[ "$privilegios" = "f" ] && ok "fintrack_app sem UPDATE/DELETE/TRUNCATE em audit_log" || falha "fintrack_app altera audit_log (has_table_privilege = '$privilegios')"
autores="$(docker compose exec -T postgres sh -c \
  'psql -U "$POSTGRES_USER" -d "$POSTGRES_DB" -tAc "select string_agg(distinct installed_by, '"'"','"'"') from flyway_schema_history"' 2>/dev/null | tr -d '[:space:]')"
dono="$(docker compose exec -T postgres sh -c 'printf %s "$POSTGRES_USER"' 2>/dev/null | tr -d '[:space:]')"
[ -n "$autores" ] && [ "$autores" = "$dono" ] && ok "Flyway aplicou como o dono ($dono)" || falha "Flyway aplicou como '$autores' (esperado o dono '$dono')"

# 5. Prometheus: o alvo `app` está UP (espera até 90 s: o primeiro scrape leva um intervalo)
alvo=""
for _ in $(seq 1 30); do
  alvo="$(curl -s --max-time 10 "http://localhost:${PROMETHEUS_PORT}/api/v1/targets" | json \
    "next((t['health'] for t in d['data']['activeTargets'] if t['labels'].get('job') == 'app'), 'ausente')")"
  [ "$alvo" = "up" ] && break
  sleep 3
done
[ "$alvo" = "up" ] && ok "Prometheus: alvo app UP" || falha "Prometheus: alvo app = '$alvo'"

# 6. Grafana e Mailpit
banco="$(curl -s --max-time 10 "http://localhost:${GRAFANA_PORT}/api/health" | json "d['database']")"
[ "$banco" = "ok" ] && ok "Grafana: database ok" || falha "Grafana: /api/health database='$banco'"
codigo="$(status_http "http://localhost:${MAILPIT_PORT}/api/v1/info")"
[ "$codigo" = "200" ] && ok "Mailpit: /api/v1/info 200" || falha "Mailpit: /api/v1/info = $codigo"

# 7. S1 (M-0007): cadastro → login contra o compose. Cria um usuário descartável a cada execução (o compose abre o
#    cadastro: FINTRACK_SIGNUP_MODE=OPEN). Os tokens não são impressos.
base="http://localhost:${APP_PORT}/api/v1/auth"
email="smoke-$(date +%s)-$$@exemplo.com"
senha="test-senha-do-smoke-${RANDOM}${RANDOM}"
pedido="$(printf '{"email":"%s","password":"%s","displayName":"Smoke","consents":["TERMS","DATA_PROCESSING"]}' "$email" "$senha")"
codigo="$(printf '%s' "$pedido" | curl -s -o /dev/null -w '%{http_code}' --max-time 10 -H 'Content-Type: application/json' --data-binary @- "$base/register" 2>/dev/null)"
[ "$codigo" = "201" ] && ok "cadastro: 201" || falha "cadastro: $codigo (esperado 201)"
trabalho="$(mktemp -d)"
pedido="$(printf '{"email":"%s","password":"%s"}' "$email" "$senha")"
codigo="$(printf '%s' "$pedido" | curl -s -D "$trabalho/cabecalhos" -o "$trabalho/corpo" -w '%{http_code}' --max-time 10 -H 'Content-Type: application/json' --data-binary @- "$base/login" 2>/dev/null)"
[ "$codigo" = "200" ] && ok "login: 200" || falha "login: $codigo (esperado 200)"
partes="$(json "len(d['accessToken'].split('.'))" < "$trabalho/corpo")"
[ "$partes" = "3" ] && ok "login: access token JWT no corpo" || falha "login: sem accessToken JWT no corpo"
grep -Eiq '^set-cookie: fintrack_rt=[^;]+;.*httponly' "$trabalho/cabecalhos" && ok "login: cookie fintrack_rt HttpOnly" || falha "login: sem o cookie fintrack_rt HttpOnly"

# 7b. M-0029: o access token do passo 7 abre a primeira rota USER; sem ele é 401. O token não é impresso nem vai na linha
#     de comando (entra por --config na entrada padrão).
eu="http://localhost:${APP_PORT}/api/v1/users/me"
access="$(json "d['accessToken']" < "$trabalho/corpo")"
codigo="$(printf 'header = "Authorization: Bearer %s"\n' "$access" | curl -s -o "$trabalho/eu" -w '%{http_code}' --max-time 10 --config - "$eu" 2>/dev/null)"
[ "$codigo" = "200" ] && ok "/users/me com o token: 200" || falha "/users/me com o token: $codigo (esperado 200)"
quem="$(json "d['email']" < "$trabalho/eu")"
[ "$quem" = "$email" ] && ok "/users/me: é o usuário do login" || falha "/users/me: veio outro usuário ou nenhum"
codigo="$(status_http "$eu")"
[ "$codigo" = "401" ] && ok "/users/me sem token: 401" || falha "/users/me sem token: $codigo (esperado 401)"

# 7b2. M-0013: consentimentos contra o compose, com o usuário do passo 7 e a versão que o GET informa: o opcional se
#      concede e se revoga uma vez (a segunda é 404), e o obrigatório não se revoga (409).
consentimentos="$eu/consents"
com_token() { printf 'header = "Authorization: Bearer %s"\n' "$access" | curl -s -o "$trabalho/eu" -w '%{http_code}' --max-time 10 --config - "$@" 2>/dev/null; }
codigo="$(com_token "$consentimentos")"
[ "$codigo" = "200" ] && ok "consentimentos: 200" || falha "consentimentos: $codigo (esperado 200)"
versao="$(json "d['currentPolicyVersion']" < "$trabalho/eu")"
corpo_do_consentimento="$(printf '{"purpose":"BANK_SHARING","policyVersion":"%s"}' "$versao")"
codigo="$(com_token -X POST -H 'Content-Type: application/json' --data-binary "$corpo_do_consentimento" "$consentimentos")"
[ "$codigo" = "201" ] && ok "conceder BANK_SHARING: 201" || falha "conceder BANK_SHARING: $codigo (esperado 201)"
for par in BANK_SHARING:204 BANK_SHARING:404 TERMS:409; do
  codigo="$(com_token -X DELETE "$consentimentos/${par%:*}")"
  [ "$codigo" = "${par##*:}" ] && ok "revogar ${par%:*}: $codigo" || falha "revogar ${par%:*}: $codigo (esperado ${par##*:})"
done

# 7b3. M-0014: exportação contra o compose, com o usuário do passo 7: o pedido é 202 e o job (cron de 1 min) o deixa
#      READY em até 100 s, sem hash nenhum no corpo. M-0034: o pedido leva a senha atual, num arquivo, fora do argv; sem
#      corpo é 415.
codigo="$(com_token -X POST "$eu/data-exports")"
[ "$codigo" = "415" ] && ok "pedir exportação sem a senha: 415" || falha "pedir exportação sem a senha: $codigo (esperado 415)"
printf '{"currentPassword":"%s"}' "$senha" > "$trabalho/exportacao"
codigo="$(com_token -X POST -H 'Content-Type: application/json' --data-binary "@$trabalho/exportacao" "$eu/data-exports")"
rm -f "$trabalho/exportacao"
[ "$codigo" = "202" ] && ok "pedir exportação: 202" || falha "pedir exportação: $codigo (esperado 202)"
export_id="$(json "d['id']" < "$trabalho/eu")"
situacao=""
for _ in $(seq 1 50); do
  codigo="$(com_token "$eu/data-exports/$export_id")"
  situacao="$(json "d['status']" < "$trabalho/eu")"
  [ "$situacao" = "PENDING" ] || break
  sleep 2
done
[ "$situacao" = "READY" ] && ok "exportação: READY" || falha "exportação: '$situacao' (esperado READY em 100 s)"
grep -Eq 'password_hash|token_hash|ip_hash' "$trabalho/eu" && falha "exportação: leva coluna de hash" || ok "exportação: sem hash"

# --- M-0058: início ---
# 7b4. M-0058 (fecho da Fase 2), com o usuário do passo 7: duas contas, categoria, um débito, o saldo, uma transferência e um
#      comprovante enviado e baixado pelo contêiner (não-root, com o volume). Só o que a stack prova: as regras são dos E2E.
#      Mata: migration ou privilégio de `fintrack_app` faltando numa tabela da Fase 2; volume que o `nonroot` não grava
#      (envio 503); limite de multipart ou pasta temporária que só falham no contêiner; download com bytes trocados.
api="http://localhost:${APP_PORT}/api/v1"
token_dos_dados="$access"
anexo_dir="$(mktemp -d)"
criar() { # <rótulo> <rota> <corpo> -> o id em $criado
  codigo="$(com_token -X POST -H 'Content-Type: application/json' --data-binary "$3" "$api/$2")"
  [ "$codigo" = "201" ] && ok "$1: 201" || falha "$1: $codigo (esperado 201)"
  criado="$(json "d.get('id') or d['transferGroupId']" < "$trabalho/eu")"
}
saldo() { # <rótulo> <conta> <esperado>
  codigo="$(com_token "$api/accounts/$2")"
  visto="$(json "d['balance']['amount']" < "$trabalho/eu")"
  [ "$codigo:$visto" = "200:$3" ] && ok "$1: saldo $3" || falha "$1: $codigo, saldo '$visto' (esperado $3)"
}
reais() { printf '{"amount":"%s","currency":"BRL"}' "$1"; }
criar 'conta corrente' accounts "$(printf '{"type":"CHECKING","name":"Smoke corrente","openingBalance":%s}' "$(reais 100.00)")"
corrente="$criado"
criar 'poupança' accounts "$(printf '{"type":"SAVINGS","name":"Smoke poupanca","openingBalance":%s}' "$(reais 0.00)")"
poupanca="$criado"
criar 'categoria' categories '{"name":"Smoke mercado","kind":"EXPENSE"}'
categoria="$criado"
criar 'lançamento' transactions "$(printf '{"accountId":"%s","amount":%s,"direction":"DEBIT","bookedAt":"2026-01-10T12:00:00Z","description":"Smoke compra","categoryId":"%s"}' "$corrente" "$(reais 30.00)" "$categoria")"
lancamento="$criado"
saldo 'depois do débito' "$corrente" 70.00
criar 'transferência' transfers "$(printf '{"fromAccountId":"%s","toAccountId":"%s","amount":%s,"bookedAt":"2026-01-11T12:00:00Z","description":"Smoke reserva"}' "$corrente" "$poupanca" "$(reais 20.00)")"
saldo 'origem da transferência' "$corrente" 50.00
saldo 'destino da transferência' "$poupanca" 20.00
# um PDF de 256 KiB com bytes de todo tipo no meio: conversão de texto no caminho aparece no cmp
{ printf '%%PDF-1.7\n'; head -c 262144 /dev/urandom; printf '\n%%%%EOF\n'; } > "$anexo_dir/recibo.pdf"
codigo="$(com_token -X POST -F "file=@$anexo_dir/recibo.pdf;type=application/pdf" "$api/transactions/$lancamento/attachments")"
[ "$codigo" = "201" ] && ok "enviar comprovante: 201" || falha "enviar comprovante: $codigo (esperado 201)"
comprovante="$api/transactions/$lancamento/attachments/$(json "d['id']" < "$trabalho/eu")"
baixar() { # <rótulo>: os bytes que voltam são os enviados
  rm -f "$anexo_dir/baixado"
  codigo="$(printf 'header = "Authorization: Bearer %s"\n' "$token_dos_dados" | curl -s -D "$anexo_dir/cabecalhos" -o "$anexo_dir/baixado" -w '%{http_code}' --max-time 30 -H 'Accept: application/pdf' --config - "$comprovante" 2>/dev/null)"
  [ "$codigo" = "200" ] && cmp -s "$anexo_dir/recibo.pdf" "$anexo_dir/baixado" \
    && ok "$1: 200, bytes iguais" || falha "$1: $codigo, ou os bytes voltaram diferentes"
}
baixar 'baixar comprovante'
grep -Eiq '^content-disposition: attachment' "$anexo_dir/cabecalhos" && ok "download como anexo" || falha "download sem Content-Disposition: attachment"
# --- M-0058: fim ---

# 7c. M-0009: logout contra o compose, numa sessão própria: 204, e depois o access token é 401 e o refresh não renova.
#     Token e cookie entram por --config na entrada padrão e não são impressos.
codigo="$(printf '%s' "$pedido" | curl -s -D "$trabalho/sessao" -o "$trabalho/eu" -w '%{http_code}' --max-time 10 -H 'Content-Type: application/json' --data-binary @- "$base/login" 2>/dev/null)"
access="$(json "d['accessToken']" < "$trabalho/eu")"
refresh="$(sed -n 's/^[Ss]et-[Cc]ookie: fintrack_rt=\([^;]*\).*/\1/p' "$trabalho/sessao" | head -n 1)"
codigo="$(printf 'header = "Authorization: Bearer %s"\nheader = "Cookie: fintrack_rt=%s"\n' "$access" "$refresh" | curl -s -o /dev/null -w '%{http_code}' --max-time 10 -X POST --config - "$base/logout" 2>/dev/null)"
[ "$codigo" = "204" ] && ok "logout: 204" || falha "logout: $codigo (esperado 204)"
codigo="$(printf 'header = "Authorization: Bearer %s"\n' "$access" | curl -s -o /dev/null -w '%{http_code}' --max-time 10 --config - "$eu" 2>/dev/null)"
[ "$codigo" = "401" ] && ok "/users/me depois do logout: 401" || falha "/users/me depois do logout: $codigo (esperado 401)"
codigo="$(printf 'header = "Cookie: fintrack_rt=%s"\n' "$refresh" | curl -s -o /dev/null -w '%{http_code}' --max-time 10 -X POST --config - "$base/refresh" 2>/dev/null)"
[ "$codigo" = "401" ] && ok "refresh depois do logout: 401" || falha "refresh depois do logout: $codigo (esperado 401)"

# 7d. M-0012: editar o perfil com a ETag do GET (a velha é 409) e trocar a senha, num usuário próprio do passo 7: a sessão
#     antiga cai, a nova vem na resposta. Nada de token impresso; os dois vão por --config na entrada padrão.
codigo="$(printf '%s' "$pedido" | curl -s -D "$trabalho/sessao" -o "$trabalho/eu" -w '%{http_code}' --max-time 10 -H 'Content-Type: application/json' --data-binary @- "$base/login" 2>/dev/null)"
access="$(json "d['accessToken']" < "$trabalho/eu")"
refresh="$(sed -n 's/^[Ss]et-[Cc]ookie: fintrack_rt=\([^;]*\).*/\1/p' "$trabalho/sessao" | head -n 1)"
printf 'header = "Authorization: Bearer %s"\n' "$access" | curl -s -D "$trabalho/sessao" -o /dev/null --max-time 10 --config - "$eu" 2>/dev/null
etag="$(sed -n 's/^[Ee][Tt]ag: "\([0-9]*\)".*/\1/p' "$trabalho/sessao" | head -n 1)"
[ -n "$etag" ] && ok "/users/me: ETag" || falha "/users/me: sem ETag"
for esperado in 200 409; do
  codigo="$(printf 'header = "Authorization: Bearer %s"\nheader = "If-Match: \\"%s\\""\n' "$access" "$etag" | curl -s -o /dev/null -w '%{http_code}' --max-time 10 -X PATCH -H 'Content-Type: application/json' --data-binary '{"displayName":"Smoke Editado"}' --config - "$eu" 2>/dev/null)"
  [ "$codigo" = "$esperado" ] && ok "editar o perfil: $codigo" || falha "editar o perfil: $codigo (esperado $esperado)"
done
trocada="test-senha-trocada-do-smoke-${RANDOM}${RANDOM}"
corpo_da_troca="$(printf '{"currentPassword":"%s","newPassword":"%s"}' "$senha" "$trocada")"
printf '%s' "$corpo_da_troca" > "$trabalho/troca"
codigo="$(printf 'header = "Authorization: Bearer %s"\n' "$access" | curl -s -D "$trabalho/sessao" -o /dev/null -w '%{http_code}' --max-time 10 -X PUT -H 'Content-Type: application/json' --data-binary "@$trabalho/troca" --config - "$eu/password" 2>/dev/null)"
[ "$codigo" = "200" ] && ok "trocar a senha: 200" || falha "trocar a senha: $codigo (esperado 200)"
novo="$(sed -n 's/^[Ss]et-[Cc]ookie: fintrack_rt=\([^;]*\).*/\1/p' "$trabalho/sessao" | head -n 1)"
for par in "$refresh:401" "$novo:200"; do
  codigo="$(printf 'header = "Cookie: fintrack_rt=%s"\n' "${par%:*}" | curl -s -o /dev/null -w '%{http_code}' --max-time 10 -X POST --config - "$base/refresh" 2>/dev/null)"
  [ "$codigo" = "${par##*:}" ] && ok "refresh depois da troca: $codigo" || falha "refresh depois da troca: $codigo (esperado ${par##*:})"
done
senha="$trocada"
rm -f "$trabalho/troca"
rm -f "$trabalho/sessao"
rm -f "$trabalho/eu"
rm -f "$trabalho/corpo" "$trabalho/cabecalhos"

# 8. M-0010: bloqueio por tentativas no compose, sobre o Redis (e não sobre a reserva em memória). E-mail que não existe,
#    um por execução: 5 erros dão 401 e a 6ª dá 429. O cadastro acima gasta 1 dos 10 por hora do IP (o padrão vale aqui);
#    quem roda o smoke em laço vê 429 no passo 7 e pode subir FINTRACK_SIGNUP_LIMIT_PER_IP no .env.
pedido="$(printf '{"email":"smoke-bloqueio-%s-%s@exemplo.com","password":"test-senha-errada"}' "$(date +%s)" "$$")"
vistos=""
for _ in 1 2 3 4 5 6; do
  codigo="$(printf '%s' "$pedido" | curl -s -D "$trabalho/cabecalhos" -o /dev/null -w '%{http_code}' --max-time 10 -H 'Content-Type: application/json' --data-binary @- "$base/login" 2>/dev/null)"
  vistos="$vistos $codigo"
done
[ "$vistos" = " 401 401 401 401 401 429" ] && ok "bloqueio: 5x 401 e depois 429" || falha "bloqueio: '$vistos' (esperado 401 cinco vezes e 429)"
grep -Eiq '^retry-after: [1-9][0-9]*' "$trabalho/cabecalhos" && ok "bloqueio: Retry-After" || falha "bloqueio: 429 sem Retry-After"
quedas="$(curl -s --max-time 10 "http://localhost:${MGMT_PORT}/actuator/prometheus" | awk '$1 ~ /^fintrack_ratelimit_fallback_total/ { print $2; exit }')"
[ "$quedas" = "0.0" ] && ok "limite sobre o Redis (fallback_total = 0)" || falha "limite caiu para a memória ou sem métrica: fallback_total = '$quedas'"
rm -f "$trabalho/cabecalhos"
rmdir "$trabalho"

# 9. M-0011: esqueci minha senha contra o compose, com o e-mail lido no Mailpit. O usuário é o do passo 7; o token não é
#    impresso. Gasta 1 dos 10 pedidos por hora do IP (quem roda em laço pode subir FINTRACK_FORGOT_LIMIT_PER_IP).
nova="test-senha-nova-do-smoke-${RANDOM}${RANDOM}"
pedido="$(printf '{"email":"%s"}' "$email")"
codigo="$(printf '%s' "$pedido" | curl -s -o /dev/null -w '%{http_code}' --max-time 10 -H 'Content-Type: application/json' --data-binary @- "$base/password/forgot" 2>/dev/null)"
[ "$codigo" = "202" ] && ok "esqueci minha senha: 202" || falha "esqueci minha senha: $codigo (esperado 202)"
mailpit="http://localhost:${MAILPIT_PORT}/api/v1"
mensagem=""
for _ in $(seq 1 20); do
  mensagem="$(curl -s --max-time 10 -G --data-urlencode "query=to:\"$email\"" "$mailpit/search" | json "d['messages'][0]['ID']")"
  [ -n "$mensagem" ] && break
  sleep 1
done
token=""
[ -n "$mensagem" ] && token="$(curl -s --max-time 10 "$mailpit/message/$mensagem" | json "d['Text'].split('/redefinir-senha#token=')[1].split()[0]")"
[ -n "$token" ] && ok "Mailpit: e-mail com o link de redefinição" || falha "Mailpit: nenhum e-mail com o link em 20 s"
pedido="$(printf '{"token":"%s","password":"%s"}' "$token" "$nova")"
codigo="$(printf '%s' "$pedido" | curl -s -o /dev/null -w '%{http_code}' --max-time 10 -H 'Content-Type: application/json' --data-binary @- "$base/password/reset" 2>/dev/null)"
[ "$codigo" = "204" ] && ok "redefinição: 204" || falha "redefinição: $codigo (esperado 204)"
for par in "$senha:401" "$nova:200"; do
  pedido="$(printf '{"email":"%s","password":"%s"}' "$email" "${par%:*}")"
  codigo="$(printf '%s' "$pedido" | curl -s -o /dev/null -w '%{http_code}' --max-time 10 -H 'Content-Type: application/json' --data-binary @- "$base/login" 2>/dev/null)"
  [ "$codigo" = "${par##*:}" ] && ok "login depois da redefinição: $codigo" || falha "login depois da redefinição: $codigo (esperado ${par##*:})"
done

# 10. M-0017: os comandos do «Cadastro e login em 5 minutos» do README, como estão escritos, duas vezes. Mata: roteiro que
#     não funciona. Gasta 2 dos 10 cadastros por hora do IP.
APP_PORT="$APP_PORT" bash tests/docs/roteiro.sh && ok "roteiro do README" || falha "roteiro do README"

# 11. M-0058: o comprovante sobrevive à recriação do contêiner da API. É o único passo que mexe no compose, e só no `app`,
#     sem `--build` e sem tocar em volume; fica no fim para não zerar o que os passos acima leem. O token é o do passo 7,
#     que o logout e a troca de senha (de outras sessões) não revogam e que vale 15 min.
#     Mata: compose sem o volume dos comprovantes, ou com a pasta da aplicação fora dele.
antes="$(docker compose ps -q app 2>/dev/null)"
docker compose up -d --wait --force-recreate --no-deps app > /dev/null 2>&1 || falha "recriar o app: não voltou saudável"
depois="$(docker compose ps -q app 2>/dev/null)"
[ -n "$depois" ] && [ "$depois" != "$antes" ] && ok "contêiner do app recriado" || falha "o contêiner do app não foi recriado"
baixar 'baixar depois de recriar o app'
rm -f "$anexo_dir/recibo.pdf" "$anexo_dir/baixado" "$anexo_dir/cabecalhos"
rmdir "$anexo_dir"

if [ "$falhas" -gt 0 ]; then
  echo "$falhas verificação(ões) falharam"
  exit 1
fi
echo "smoke: tudo respondeu"
