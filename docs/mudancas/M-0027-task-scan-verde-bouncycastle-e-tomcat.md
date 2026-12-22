---
id: M-0027
titulo: Deixar o task scan verde, atualizando o BouncyCastle e o Tomcat
origem: pedido do Arthur em 2026-12-22 (job scan vermelho na main, no PR #9 e nos noturnos 50819992435 e 51069824622); ADR-0002 S4 e seção 5
status: fechada
expectativa_commit: 25fc05d
ultimo_commit: 5f9efcb
arquivos:
  - backend/pom.xml
  - TODO.md
fora_do_escopo:
  - .trivyignore: continua sem nenhuma exceção; as três CVEs têm correção publicada.
  - Taskfile.yml, .github/workflows/*.yml, backend/Dockerfile: o task scan, o job scan e a imagem não mudam; só o que vai dentro do jar.
  - backend/src/main/**: nenhuma mudança de código. Se o upgrade exigir uma, a ficha para e relata.
  - backend/src/test/**: da suíte, não da implementação.
  - docs/adr/**: o ADR-0001 fixa «Spring Boot 4.x», não o patch; ADR aceito não se reescreve. As menções ao Tomcat nos ADR-0003 e 0004 não dependem da versão.
  - docs/fases/fase-1.md: «Spring Boot 4.2» continua verdade; a menção ao BouncyCastle no pom é o plano da M-0006, sem versão.
  - docs/mudancas/M-0001, M-0002, M-0006 e M-0024: registro histórico do que foi feito (4.2.0, 1.84).
  - README.md: diz só «Spring Boot 4».
  - backend/src/test/java/com/fintrack/shared/ConteudoGrandeIT.java e ErroForaDoDispatcherMedicaoIT.java: citam o Tomcat, não a versão; a medição só afirma 4xx. Rodam sem mudança.
  - Imagem base (distroless, eclipse-temurin): 0 achados hoje.
  - Outras dependências com versão própria (springdoc, shedlock etc.): sem achado.
testes:
  - backend/src/test/java/com/fintrack/build/DependenciasSemCveTest.java
artefatos: []
regras: [2]
---

## O quê

`task scan` termina sem achado HIGH/CRITICAL: o `app.jar` leva `tomcat-embed-core` 11.0.29 ou mais novo e
`bcprov-jdk18on` 1.85 ou mais novo, sem exceção no `.trivyignore` e sem mudança de comportamento da aplicação.

## Por quê

O gate S4 do ADR-0002 (0 HIGH/CRITICAL com correção disponível) está vermelho. Trivy 0.77.0 em `app/app.jar`,
reproduzido localmente em 2026-12-22 (imagem debian: 0 achados):

| Biblioteca | Resolvida | CVE | Severidade | Corrigida em | De onde vem |
|---|---|---|---|---|---|
| `tomcat-embed-core` | 11.0.27 | CVE-2026-118028 | CRITICAL | 11.0.29 | BOM do Spring Boot 4.2.0 (`backend/pom.xml`, `<parent>`) |
| `bcprov-jdk18on` | 1.84 | CVE-2026-8763 | CRITICAL | 1.85 | versão inline no `backend/pom.xml:130` (M-0006) |
| `bcprov-jdk18on` | 1.84 | CVE-2026-13506 | HIGH | 1.85 | idem |

Pela seção 9 do ADR-0002, CVE CRITICAL vista no noturno passa a falhar o E3: nenhum PR fica verde até isto entrar.

## Como

1. `backend/pom.xml`, `<parent>`: `spring-boot-starter-parent` de `4.2.0` para `4.2.1` (patch; o BOM traz
   `tomcat.version` 11.0.30). Sem sobrescrever `tomcat.version`.
2. `backend/pom.xml`: `<bouncycastle.version>1.87</bouncycastle.version>` em `<properties>`, no bloco das versões fora
   do BOM, e `<version>${bouncycastle.version}</version>` na dependência (pergunta de gate P1).
3. `TODO.md`: fechar a dívida «BouncyCastle com versão inline no `pom.xml`».
4. `task api:export` só para conferir: não se espera diff em `docs/artifacts/api.yml`. Se houver, a ficha para e relata.

**Medido na expectativa** (clone descartável da branch, com parent 4.2.1 e BouncyCastle 1.87; o `backend/pom.xml`
do repositório não foi tocado):

- `task verify`: 425 testes de unidade e 159 de IT/E2E, 0 falhas, gates do JaCoCo atendidos;
- `task lint` e `task api:check` verdes (o `OpenApiSnapshotIT` confirma o OpenAPI igual ao versionado);
- `task scan`: 0 achados na imagem e em `app/app.jar`;
- `task image:test`: ok.

## Pronto quando
- [x] `DependenciasSemCveTest` passa (os 3 casos estavam vermelhos em `expectativa_commit`)
- [x] `task scan` termina com código 0, com 0 achados em `app/app.jar` e na imagem
- [x] `.trivyignore` sem diff
- [x] `task check` verde
- [x] `task verify` verde (unidade, IT, E2E e gates do JaCoCo)
- [x] `task lint` verde
- [x] `task api:check` verde e `task api:export` sem diff em `docs/artifacts/api.yml` (ressalva aceita: o diff de ordem é anterior à ficha, ver Confronto)
- [x] `task image:test` verde
- [ ] CI do PR verde, inclusive os jobs `scan` e `smoke`

## Perguntas de gate

- **P1. Qual versão do BouncyCastle?** Recomendação: **1.87**, a mais nova no Maven Central (publicada em 2026-11-11,
  seis semanas atrás). A mínima que corrige é a 1.85 (2026-07-12), que já tem 1.85.2 e 1.86 depois dela; ficar no
  mínimo só adia o próximo upgrade. O teste afirma piso 1.85, então qualquer escolha acima passa.
- **P2. Tomcat pelo parent ou por `tomcat.version`?** Recomendação: **parent 4.2.1**. A sobrescrita ficaria esquecida no
  pom e prenderia o Tomcat quando o BOM passasse dela. O custo é que o 4.2.1 move junto as demais versões do BOM, e é
  por isso que o Pronto quando pede a suíte completa.
- **P3. O teste de piso fica?** Recomendação: **fica**. O `task scan` prova a correção, mas precisa de Docker, roda no
  E3 e não está no `task check`; o teste responde em segundos no `task test` e impede a versão de voltar.
- **P4. Ordem de entrada com o PR #9 (M-0026)?** Recomendação: **a M-0027 entra primeiro** na `main`; depois o PR #9
  se atualiza a partir dela e o `scan` dele fica verde. Os dois mexem no `TODO.md`: conflito pequeno a resolver no #9.

## Buraco declarado

- **O teste de piso não acha CVE nova.** Quem acha é o `task scan` (PR e noturno). O piso só cobre as duas bibliotecas
  desta ficha.
- **O teste lê o classpath de teste, não o jar.** As duas dependências são de escopo `compile`; quem confere o jar
  empacotado é o `task scan`.
- **A resolução de nenhuma das CVEs é exercida por teste.** Não há teste que reproduza o `RewriteValve` (a aplicação não
  o configura) nem as falhas de ASN.1 e Name Constraints (o projeto usa o BouncyCastle pelo Argon2). A prova é a
  versão.

## Confronto

2026-12-22, pelo `qa-tester`, sobre `25fc05d` mais o não commitado.

### Relatório mecânico

`task confrontar -- M-0027`: **CONFORME (mecânico)**, 2 arquivos dentro do escopo (`TODO.md`, `backend/pom.xml`). A
ficha também está modificada (`status:`, `expectativa_commit:` e esta seção). `git diff 25fc05d` vazio em
`backend/src/**`, `.trivyignore` e `docs/artifacts/`: nenhum teste foi alterado para passar.

### Suíte (rodada de novo neste confronto)

| Alvo | Resultado |
|---|---|
| `task check` | 0: hooks, lint, 425 testes de unidade (0 falhas), `db:check` |
| `task verify` | 0: 425 de unidade e 159 de IT/E2E, 0 falhas, gates do JaCoCo atendidos |
| `task lint` | 0 |
| `task api:check` | 0, oasdiff «No changes detected» |
| `task scan` | 0: 0 achados na imagem (debian 13.8) e em `app/app.jar` |
| `task image:test` | 0 |

Os 3 casos do `DependenciasSemCveTest` passam. O vermelho deles em `25fc05d` não foi conferido por checkout; foi
reproduzido caso a caso pelos mutantes 1, 3 e 4, que devolvem ao `pom.xml` os três pontos de antes.

**Falha na 1ª execução do `task check` do loop principal** (425 testes, 1 falha; a 2ª execução e a deste confronto
passaram): `ProblemasDeDominioWebTest:54` faz `doesNotContain("403", …)` sobre o corpo inteiro, que leva dois UUIDs
aleatórios (`instance` e `correlationId`), e o de `instance` saiu `…c61e-403c-…`. É teste instável anterior à ficha, sem
relação com o upgrade; pela contagem de posições do UUID, falha em cerca de 1% das execuções. Não corrigido aqui.

### Mutantes

Um de cada vez, em `backend/pom.xml`, com `task test:filtro -- DependenciasSemCveTest`. `sha256sum` antes:
`1c57fb0d…4e3d51`; o mesmo depois de cada restauração. `git status --short` igual ao do início.

| # | Mutante | Quem matou |
|---|---|---|
| 1 | parent `4.2.1` → `4.2.0` | `deve_resolver_tomcat_11_0_29_…` (resolvido 11.0.27.0) |
| 2 | `<tomcat.version>11.0.27</tomcat.version>` | `deve_resolver_tomcat_11_0_29_…` (resolvido 11.0.27.0) |
| 3 | `<bouncycastle.version>` `1.87` → `1.84` | `deve_resolver_bouncycastle_1_85_…` (resolvido 1.84) |
| 4 | `<version>1.87</version>` inline | `deve_tirar_a_versao_do_bouncycastle_de_uma_propriedade_…` |
| 5 | propriedade removida de `<properties>` | o Maven, antes dos testes: `'${bouncycastle.version}'` não é versão válida |

Nenhum sobreviveu.

### `task api:export`: o diff é anterior à ficha

O loop principal viu diff em `docs/artifacts/api.yml`: só a ordem de `field` e `message` no exemplo de `errors`.
Repetido aqui, restaurando o arquivo ao HEAD depois de cada execução:

- com as versões novas (4.2.1 e 1.87): 4 execuções sem diff e 2 com o mesmo diff;
- com o parent em 4.2.0 (mutante 1, BouncyCastle em 1.87): 1 sem diff e 2 com o mesmo diff (mesmo sha, `a0187c20…`).

A mesma versão dá os dois resultados, e a versão anterior do Boot também. A causa é o `Map.of` em
`OpenApiConfig.java:63-64` (commit `eb2e7e0`), cuja ordem de iteração muda de uma JVM para outra. O `api:check` não
pega porque o `OpenApiSnapshotIT` compara mapas, sem olhar a ordem das chaves.

**Julgamento do item do Pronto quando:** `api:check` verde está cumprido. «`api:export` sem diff» **não se cumpre de forma
garantida**: passa ou falha conforme a JVM, com ou sem o upgrade. O que o item queria provar (o upgrade não mexe no
contrato) está provado. A cláusula do Como 4 («a ficha para e relata») fica atendida por este relato; aceitar o item
nesses termos é do Arthur.

### O diff faz o pedido?

- Faz o **O quê**, e só ele: parent `4.2.1`, `<bouncycastle.version>1.87</bouncycastle.version>` usada na dependência, sem
  sobrescrever `tomcat.version`, e a dívida do BouncyCastle removida do `TODO.md`. Nada a mais, nada de fora no código.
- `.trivyignore` sem diff; nada em `backend/src/main/**`.
- `artefatos: []` confere: o `api.yml` não muda por causa da ficha. `regras: [2]` confere: comandos pelo `Taskfile.yml`,
  e o upgrade de patch continua dentro de «Spring Boot 4.x» do ADR-0001, sem ADR novo.
- **Pendente:** «CI do PR verde, inclusive `scan` e `smoke`» só se verifica depois do push. `task smoke` não foi rodado.

### Veredito

**CONFORME**, com duas ressalvas: o CI do PR está pendente, e o item «`api:export` sem diff» só vale com a leitura acima.

### Achados que não são divergência, com causa proposta

1. **Item do Pronto quando que a ficha não tinha como garantir.** Causa proposta: `E`. Evidência: a linha do Pronto quando
   e o Como 4 esperam `api:export` sem diff, e a lista «Medido na expectativa» não inclui o `api:export`.
2. **`api:export` não determinístico.** Causa proposta: `I`, da M-0006. Evidência: `Map.of` em
   `OpenApiConfig.java:63-64`, `git blame` `eb2e7e0`, e as execuções acima.
3. **`ProblemasDeDominioWebTest:54` instável.** Causa proposta: `E` (teste da suíte). Evidência: a asserção olha o corpo
   inteiro, com UUIDs aleatórios, e a falha em `…-403c-…` no `check` do loop principal.

Os achados 2 e 3 pedem ficha ou linha no `TODO.md`; nenhum dos dois foi corrigido aqui.

### Fechamento

- Ressalva do `api:export` aceita pelo Arthur em 2026-12-22, ao pedir o fechamento. As causas acima seguem propostas, para
  a sessão de manutenção. Os achados 2 e 3 estão no `TODO.md`.
- **Pendente:** CI do PR, inclusive `scan` e `smoke`.
- Commits: `25fc05d` (test(build), expectativa) e `5f9efcb` (fix(build), implementação). `task check` verde (425/0) e `task secrets` limpo no fechamento. Fechada em 2026-12-22.
