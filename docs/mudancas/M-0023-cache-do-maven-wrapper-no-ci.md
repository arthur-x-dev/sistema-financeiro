---
id: M-0023
titulo: Cacheia o Maven baixado pelo wrapper em todo job de CI que roda Maven
origem: dívida «O Maven Wrapper baixa o Maven em todo job do CI» (TODO.md); falhas do download no noturno 50580326853 (1ª tentativa) e no PR #3, execução 50666544813, job `test`
status: expectativa
expectativa_commit:
arquivos:
  - .github/workflows/ci.yml
  - .github/workflows/noturno.yml
fora_do_escopo:
  - .mvn/wrapper/maven-wrapper.properties, mvnw, mvnw.cmd: `distributionType=only-script` e a versão 3.9.11 ficam; mudar o wrapper é decisão (ver «Retry»).
  - backend/Dockerfile e os jobs `image`, `scan`, `smoke`: o `./mvnw` do `RUN` roda dentro do `docker build`, onde o `actions/cache` não chega; cache ali pede `--mount=type=cache`/BuildKit, que é outra mudança.
  - Taskfile.yml, backend/pom.xml: nenhum alvo novo; o CI continua só chamando `task <alvo>` (regra 1).
  - README.md, ADR-0001/0002: o ADR-0002 seção 9 já prevê «caches de Maven»; nada a ajustar.
  - TODO.md: a dívida é removida no fechamento da ficha (`/session-end`), não na implementação.
  - Jobs sem Java (`secrets`, `db-check`, `image`, `scan`, `smoke`, `novidade`): não rodam Maven direto.
testes:
  - backend/src/test/java/com/fintrack/build/WorkflowsCacheDoWrapperTest.java  # prova: cada job com setup-java restaura ~/.m2/wrapper (só ele), com chave pelo hash do maven-wrapper.properties, depois do checkout e antes do primeiro run, sem tirar o `cache: maven` · mata: faltar o passo em um job, chave fixa ou de outro arquivo, path `~/.m2`, passo depois do `task`
artefatos: []
regras: [1]
---

Id M-0023 escolhido pelo Arthur de propósito: M-0005 a M-0022 estão reservadas pela decomposição em `docs/fases/fase-1.md`.

## O quê

Todo job de `ci.yml` e `noturno.yml` que prepara o Java (`actions/setup-java`) — `lint`, `test`, `test-it`, `test-e2e`,
`api-check`, `cover`, `mutation-diff` no CI e `mutation`, `propriedades` no noturno — tem, entre o `checkout` e o primeiro
`run:`, um passo `actions/cache` com `path: ~/.m2/wrapper` e `key` contendo
`hashFiles('.mvn/wrapper/maven-wrapper.properties')`. O `cache: maven` do `setup-java` permanece.

## Por quê

O `cache: maven` guarda só `~/.m2/repository`; o Maven do wrapper vive em `~/.m2/wrapper/dists/…` e é baixado de
`repo.maven.apache.org` em todo job (9 downloads por execução). O download falhou duas vezes (noturno 50580326853;
PR #3, execução 50666544813, job `test`: `wget: Failed to fetch …/apache-maven-3.9.11-bin.zip`), e cada falha pede
`gh run rerun` manual do Arthur. Com o cache, só a primeira execução (ou a que muda a versão) baixa; as demais reduzem a
janela de falha.

## Como

Em cada job listado, depois do `checkout` e antes do `run:` (ao lado do `setup-java`), acrescentar:

```yaml
      - uses: actions/cache@v4
        with:
          path: ~/.m2/wrapper
          key: maven-wrapper-${{ runner.os }}-${{ hashFiles('.mvn/wrapper/maven-wrapper.properties') }}
```

Sem `restore-keys`: chave exata, para nunca restaurar um Maven de outra versão. Os 9 jobs compartilham a mesma chave
(mesmo conteúdo), então o primeiro a terminar a grava e os outros a reaproveitam.

### Retry (avaliado, fora desta ficha)

Retry do download não cabe sem decisão: o `mvnw` não expõe variável de retry, e um passo `run:` com laço em shell
violaria a regra 1 (todo `run:` é `task`). Um alvo `task` novo para aquecer o wrapper com retry seria possível, mas
mexe no `Taskfile.yml` e na regra de que o job só chama o alvo do estágio — fica como pergunta para o Arthur
(abaixo). O cache já elimina o download nas execuções seguintes.

## Pronto quando
- [ ] `WorkflowsCacheDoWrapperTest` passa (4 dos 6 casos estavam vermelhos em `expectativa_commit`; os outros 2 são guardas já verdes)
- [ ] `WorkflowsCiTest` e `ImagensSincronizadasTest` seguem verdes (não comparam o texto dos steps de `setup-java`)
- [ ] `task test` e `task lint` verdes
- [ ] **Verificação manual, só no CI do PR**: na 1ª execução o passo de cache mostra `Cache saved` (ou `Cache not found`); numa 2ª execução (`gh run rerun`, ação do Arthur) o passo de ao menos um job mostra `Cache restored from key: maven-wrapper-Linux-…` e o log do `task` não contém `Downloading https://repo.maven.apache.org/…/apache-maven-3.9.11-bin.zip`. Os testes não provam o cache hit.

## Confronto
_Preenchido pelo `qa-tester` depois do diff. Nunca por quem implementou._
