---
id: M-0028
titulo: Tirar os dois instáveis achados na M-0027 (teste do 404 e ordem do exemplo no api.yml)
origem: pedido do Arthur em 2026-12-22; TODO.md («Ficha curta com dois instáveis»); confronto da M-0027, achados 2 e 3
status: expectativa
expectativa_commit:
arquivos:
  - backend/src/main/java/com/fintrack/shared/openapi/OpenApiConfig.java
  - TODO.md
fora_do_escopo:
  - docs/artifacts/api.yml não muda. A ordem fixada é a que já está versionada (message, field).
  - OpenApiConfig.java, CODIGO_POR_STATUS (linha 26, Map.of) só é consultado por get (linha 53), nunca iterado.
  - RegisterUserService.java:86, Map.of de uma chave só, que não tem ordem a trocar.
  - RegisterUserCommand.java:10 (Set.copyOf) e MascaraDeDetalhes.java:14 (Set.of) não alimentam artefato gerado.
  - FabricaDeProblemas e ManipuladorDeProblemas: a resposta real de erro não muda (lá errors[] é o record ErroDeCampo).
  - OpenApiSnapshotIT continua comparando mapas sem olhar a ordem; quem guarda a ordem é o ExemplosDeErroTest.
  - backend/src/test/**: já entrou no commit da expectativa; a implementação não toca.
testes:
  - backend/src/test/java/com/fintrack/shared/openapi/ExemplosDeErroTest.java
artefatos: []
regras: [1]
---

## O quê
O exemplo de `errors[]` que vai para o `api.yml` passa a ter ordem de chaves definida (`message`, `field`) em toda JVM, e
o teste do 404 `not-found` deixa de falhar quando um UUID sorteado contém `403`.

## Por quê
Dois instáveis medidos na M-0027:

- **(a)** `ProblemasDeDominioWebTest` procurava `403` no corpo inteiro do 404, que leva o UUID de `instance` (sorteado pelo
  próprio teste) e o `correlationId`. Falhou num `task check` de 2026-12-22 com `…c61e-403c-…`.
- **(b)** `OpenApiConfig.java:63-64` monta o item de `errors[]` com `Map.of`, cuja ordem de iteração muda de uma JVM para
  outra. Numa amostra de 40 JVMs saíram as duas ordens (16 e 24). `task api:export` suja o `api.yml` em parte das execuções
  (2 de 6 na M-0027), e o `api:check` não pega.

## Como
1. **(a), já feita no commit da expectativa**, porque é correção de teste e só o `qa-tester` edita teste. Não há vermelho
   que a implementação possa tornar verde: o código de produção está certo. A prova está abaixo, em «Medido».
   O teste passa a usar UUIDs fixos que contêm `403` e tira `instance` e `correlationId` do corpo antes da busca; os dois
   continuam conferidos por igualdade no `ProblemaMatchers.problema`. O resto do corpo, inclusive campo novo, é varrido.
2. **(b)**, na implementação: em `OpenApiConfig.exemplo`, trocar o `Map.of` por um `LinkedHashMap` preenchido na ordem
   `message`, `field`. O teste exige `java.util.SequencedMap`, então `Map.of`, `HashMap` e
   `Collections.unmodifiableMap` não servem.
3. Fechar a linha «Ficha curta com dois instáveis» do `TODO.md`, com a ressalva «diff só de ordem se descarta».

## Casos
- `deve_montar_todo_exemplo_com_mapas_de_ordem_definida_…` — prova: nenhum mapa, em nenhum nível de nenhum exemplo, tem
  ordem indefinida · mata: `Map.of` ou `HashMap` em qualquer exemplo, atual ou futuro.
- `deve_listar_message_antes_de_field_…` — prova: a ordem é a do `api.yml` versionado · mata: `Map.of`, `HashMap` e
  `LinkedHashMap` preenchido na ordem `field`, `message`.
- `deve_responder_404_not_found_sem_o_id_…` (corrigido) — prova: o 404 não diz que o recurso é de outro, qualquer que seja
  o UUID · mata: campo extra com `outro usuário`, `403` ou `forbidden`, e detalhe do bundle que diga «é de outro usuário».

## Medido na expectativa (2026-12-22)
Mutantes e correção de referência rodaram numa **cópia descartável** do HEAD, no scratchpad da sessão; o código de
produção do repositório não foi tocado.

- **(a) a instabilidade existia:** asserção antiga com os UUIDs fixos, 8 testes, 1 falha (`…-403c-…`). Asserção nova com os
  mesmos UUIDs, 8 testes, 0 falhas.
- **(a) a asserção nova morde:** 4 mutantes mortos, um de cada vez (campo `motivo` com `pertence a outro usuário`, com
  `403` e com `forbidden`; `problem.not-found.detail` dizendo «é de outro usuário»).
- **(b) vermelho:** `task test:filtro -- ExemplosDeErroTest` em 8 JVMs, 8 vezes `Tests run: 4, Failures: 2`.
- **(b) alcançável:** com `LinkedHashMap` (`message`, `field`) na cópia, 4 testes e 0 falhas; `task api:export` 10 vezes
  seguidas, 10 vezes o mesmo sha do `api.yml` versionado.
- **(b) a asserção morde:** `LinkedHashMap` na ordem `field`, `message` cai no 2º caso; `HashMap` cai nos dois.

Para o confronto: os mutantes de (a) ficam em arquivos que não estão em `arquivos:`, então não se repetem lá. Os de (b)
estão em `OpenApiConfig.java` e podem ser repetidos.

## Pronto quando
- [ ] `ExemplosDeErroTest` passa (2 casos vermelhos em `expectativa_commit`)
- [ ] `task verify` e `task lint` verdes
- [ ] `task api:check` verde
- [ ] `task api:export` seguido de `git diff --exit-code docs/artifacts/api.yml` sem diff, 6 vezes seguidas (a garantia
      é o teste; a repetição é a conferência no artefato)
- [ ] a linha do `TODO.md` fechada

## Confronto
_Preenchido pelo `qa-tester` depois do diff. Nunca por quem implementou._
