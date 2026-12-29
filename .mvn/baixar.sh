#!/bin/sh
# Baixa tudo o que os jobs do CI pedem ao Maven Central, repetindo o comando que falhar. Usado pelo `task deps:baixar`
# quando o cache do setup-java não veio: quem o grava é o `lint`, que sozinho não resolve o surefire nem o failsafe.
cd "$(dirname "$0")/.." || exit 1

repetir() {
  tentativa=1
  until ./mvnw -B -f backend/pom.xml "$@"; do
    if [ "$tentativa" -ge 5 ]; then
      echo "baixar: falhou em 5 tentativas: $*" >&2
      exit 1
    fi
    echo "baixar: tentativa $tentativa falhou; nova tentativa em 10 s" >&2
    tentativa=$((tentativa + 1))
    sleep 10
  done
}

repetir dependency:go-offline
# o go-offline não vê o plugin do find-sec-bugs, que o SpotBugs só resolve ao analisar (sem o check: achado não é falha de download)
repetir compile spotbugs:spotbugs
# nem os provedores do surefire e do failsafe, que só se resolvem com um teste para rodar
repetir verify -Dtest=PedidoDePaginaTest -Dit.test=PedidoDePaginaTest -Dsurefire.failIfNoSpecifiedTests=false \
  -Dfailsafe.failIfNoSpecifiedTests=false -Djacoco.haltOnFailure=false
