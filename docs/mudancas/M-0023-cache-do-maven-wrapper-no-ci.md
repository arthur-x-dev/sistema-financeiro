---
id: M-0023
titulo: Cacheia o Maven baixado pelo wrapper em todo job de CI que roda Maven
origem: dívida «O Maven Wrapper baixa o Maven em todo job do CI» (TODO.md); falhas do download no noturno 50580326853 (1ª tentativa) e no PR #3, execução 50666544813, job `test`
status: fechada
expectativa_commit: 67140b3
ultimo_commit: 8ffe268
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
- [x] **Verificação manual, só no CI do PR**: na 1ª execução o passo de cache mostra `Cache saved` (ou `Cache not found`); numa 2ª execução (`gh run rerun`, ação do Arthur) o passo de ao menos um job mostra `Cache restored from key: maven-wrapper-Linux-…` e o log do `task` não contém `Downloading https://repo.maven.apache.org/…/apache-maven-3.9.11-bin.zip`. Os testes não provam o cache hit.

## Confronto

**Veredito: CONFORME** (nenhuma divergência; a verificação manual de cache hit segue pendente do CI do PR).

- Mecânico: `task confrontar -- M-0023` CONFORME, 2 arquivos dentro do escopo.
- Diff lido contra «O quê»: 9 passos `actions/cache@v4` (7 em `ci.yml`, 2 em `noturno.yml`), cada um logo depois do `cache: maven` do `setup-java`, antes de `setup-task` e do `run:`, com `path: ~/.m2/wrapper` e a chave por `hashFiles('.mvn/wrapper/maven-wrapper.properties')`, sem `restore-keys`. Nada além do pedido; `fora_do_escopo` intacto.
- Testes: `git diff 67140b3 -- backend/src/test tests` vazio. `task test`: 289, 0 falhas (inclui os 6 casos de `WorkflowsCacheDoWrapperTest`, `WorkflowsCiTest`, `ImagensSincronizadasTest`). `task lint` verde (relatado pelo loop principal).
- Mutantes (um por vez, só em `noturno.yml`, `sha256sum` idêntico após cada restauração: `a611744f…91eb`; `git status --short` igual ao do início):
  | mutante | resultado |
  |---|---|
  | remover o passo no job `propriedades` | morto (4 falhas, 4 dos casos) |
  | chave fixa `maven-wrapper-fixa` no job `mutation` | morto por `deve_chavear_o_cache_pelo_hash_do_properties…` |
  | `path: ~/.m2` no job `mutation` | morto (4 falhas) |
  | passo depois do `run: task mutation` | morto por `deve_restaurar_depois_do_checkout_e_antes_do_primeiro_run…` |
- Não mutado: `ci.yml` (os mesmos testes varrem os 9 jobs pelo mesmo laço; os mutantes em `noturno.yml` provam que o laço morde).
- Pendente, declarado: «Pronto quando» item 4 (cache hit na 2ª execução do CI do PR, ação do Arthur com `gh run rerun`). Os testes não o provam.

Fechada em 2026-12-20 com a implementação em `8ffe268` (commit `ci:`), sobre a expectativa `67140b3`. Sem causas a
confirmar. A verificação manual de cache hit fica para a 2ª execução do CI do PR.

**Verificação manual cumprida (2026-12-20)**, na 1ª execução do CI do PR #4 (50673902461), sem `rerun`: o `lint`
(estágio E0) mostrou `Cache not found for input keys: maven-wrapper-Linux-a8c2…` e `Cache saved with key:
maven-wrapper-Linux-a8c2…`; o `test` e o `test-it`, que rodam depois dele, mostraram `Cache hit for:
maven-wrapper-Linux-a8c2…` e `Cache restored from key: maven-wrapper-Linux-a8c2…` (~9 MB). O log não traz a URL do
`apache-maven-3.9.11-bin.zip` em nenhum job (o `mvnw` não a imprime quando o download dá certo), então a prova é o cache
hit, não a ausência da linha.
