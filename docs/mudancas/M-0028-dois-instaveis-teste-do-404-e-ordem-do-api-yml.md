---
id: M-0028
titulo: Tirar os dois instáveis achados na M-0027 (teste do 404 e ordem do exemplo no api.yml)
origem: pedido do Arthur em 2026-12-22; TODO.md («Ficha curta com dois instáveis»); confronto da M-0027, achados 2 e 3
status: fechada
expectativa_commit: 34b8aa7
ultimo_commit: bf02709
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
- [x] `ExemplosDeErroTest` passa (2 casos vermelhos em `expectativa_commit`)
- [x] `task verify` e `task lint` verdes
- [x] `task api:check` verde
- [x] `task api:export` seguido de `git diff --exit-code docs/artifacts/api.yml` sem diff, 6 vezes seguidas (a garantia
      é o teste; a repetição é a conferência no artefato)
- [x] a linha do `TODO.md` fechada

## Confronto
_Preenchido pelo `qa-tester` depois do diff. Nunca por quem implementou._

**Relatório mecânico** (`task confrontar -- M-0028`, desde `34b8aa7`): CONFORME. Dentro do escopo: `TODO.md` e
`OpenApiConfig.java`; nada fora. `artefatos: []` confere (o `api.yml` não muda). `regras: [1]`: o diff não cria comando
fora do `Taskfile.yml`.

**Suíte** (2026-12-22, sobre o working tree, semente `261222230812`):

- `task verify`: 428 de unidade e 159 de IT/E2E, 0 falhas, 0 pulados, gates do JaCoCo atendidos. `task lint`: verde.
- `ExemplosDeErroTest` 4/4 (os 2 casos vermelhos ficaram verdes), `ProblemasDeDominioWebTest` 8/8,
  `OpenApiSnapshotIT` 2/2.
- Nenhum teste alterado depois de `34b8aa7` (`git diff 34b8aa7 -- backend/src/test tests frontend` vazio, sem arquivo novo).
- `task api:check`: conferido no log do loop principal (código 0, `No changes detected`); não repetido aqui, mas o
  `OpenApiSnapshotIT` rodou no `verify`.
- `task api:export`: 6 execuções do loop principal com código 0 e sem diff (logs conferidos), mais 1 minha, também sem diff.

**Mutantes de (b)**, um de cada vez, com `task test:filtro -- ExemplosDeErroTest`. Aplicados na cópia de
`OpenApiConfig.java` do `git worktree` descartável (idêntica à do repositório, conferida com `cmp`), para rodar junto
com o `verify`. O arquivo do repositório não foi mutado. sha256 antes e depois de cada restauração: `31868918…bd5cee`.

| # | Mutante | Resultado | Quem matou |
|---|---|---|---|
| M1 | `Map.of("field", …, "message", …)` no item de `errors[]` (o código antigo) | morto, 2 falhas | os dois casos novos |
| M2 | `HashMap` no lugar do `LinkedHashMap` | morto, 2 falhas | os dois casos novos |
| M3 | `LinkedHashMap` na ordem `field`, `message` | morto, 1 falha | `deve_listar_message_antes_de_field_…` |
| M4 | `Collections.unmodifiableMap(erro)` | morto, 2 falhas | os dois casos novos |
| M5 | `HashMap` no mapa de topo dos exemplos que não são `validation` | morto, 1 falha | `deve_montar_todo_exemplo_com_mapas_de_ordem_definida_…` |

Os de (a) não foram repetidos (decisão do gate).

**Análise**

- O diff faz o pedido: `LinkedHashMap` preenchido na ordem `message`, `field`, igual à do `api.yml` versionado.
- Só o pedido: a mais, o `import` e um comentário de uma linha, correto e útil (diz por que não é `Map.of`).
- `TODO.md`: a linha foi fechada e a ressalva «diff só de ordem se descarta» saiu, trocada pela afirmação contrária. O
  item 3 do «Como» admite as duas leituras; li como fechar a ressalva junto, porque ela valia só «até lá».
- Os itens de «Pronto quando» estão atendidos.

**Observações, sem efeito no veredito**

- O teste guarda a ordem dos exemplos montados pelo customizer. Exemplo declarado pela própria rota não passa por ele, e
  o resto do `api.yml` (gerado pelo springdoc) não tem teste de ordem: para isso há só a repetição do `api:export`. A
  frase do `TODO.md` «Diff no `api.yml` depois de exportar volta a ser mudança de verdade» é um pouco mais larga que a
  garantia do teste.
- O item da M-0027 no `TODO.md` ainda diz «ver a ficha curta abaixo»; o item abaixo agora se chama M-0028.

**Veredito: CONFORME.**

- Commits: `34b8aa7` (test(openapi), expectativa e correção de (a)) e `bf02709` (fix(openapi), implementação, `causa: M-0006 I`,
  confirmada pelo Arthur). `task check` verde (428/0) no fechamento. Fechada em 2026-12-22.
