---
id: M-0027
titulo: Deixar o task scan verde, atualizando o BouncyCastle e o Tomcat
origem: pedido do Arthur em 2026-12-22 (job scan vermelho na main, no PR #9 e nos noturnos 50819992435 e 51069824622); ADR-0002 S4 e seção 5
status: expectativa
expectativa_commit:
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
- [ ] `DependenciasSemCveTest` passa (os 3 casos estavam vermelhos em `expectativa_commit`)
- [ ] `task scan` termina com código 0, com 0 achados em `app/app.jar` e na imagem
- [ ] `.trivyignore` sem diff
- [ ] `task check` verde
- [ ] `task verify` verde (unidade, IT, E2E e gates do JaCoCo)
- [ ] `task lint` verde
- [ ] `task api:check` verde e `task api:export` sem diff em `docs/artifacts/api.yml`
- [ ] `task image:test` verde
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
