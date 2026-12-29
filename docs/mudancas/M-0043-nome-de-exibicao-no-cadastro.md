---
id: M-0043
titulo: Aplicar no cadastro a mesma regra do nome de exibição do `PATCH /users/me`
origem: TODO.md («Nome do cadastro aceita quebra de linha e inversor de escrita»); decisão 7 da M-0033; `@NomeDeExibicao` da M-0012
status: fechada
expectativa_commit: 6cf71ea
ultimo_commit: 3d3518d
arquivos:
  - backend/src/main/java/com/fintrack/shared/web/NomeDeExibicao.java
  - backend/src/main/java/com/fintrack/shared/web/NomeDeExibicaoValidator.java
  - backend/src/main/java/com/fintrack/shared/web/TextoEstrito.java
  - backend/src/main/java/com/fintrack/users/api/NomeDeExibicao.java            # sai daqui
  - backend/src/main/java/com/fintrack/users/api/NomeDeExibicaoValidator.java   # sai daqui
  - backend/src/main/java/com/fintrack/users/api/TextoEstrito.java              # sai daqui
  - backend/src/main/java/com/fintrack/users/api/UpdateProfileRequest.java      # só os imports
  - backend/src/main/java/com/fintrack/users/api/GrantConsentRequest.java       # só o import
  - backend/src/main/java/com/fintrack/auth/api/CadastroRequest.java
  - backend/src/main/resources/messages*.properties                             # só openapi.cadastro.displayName
  - docs/artifacts/api.yml
fora_do_escopo:
  - "A regra em si (o que o validador recusa, o teto de 100) e o `PATCH /users/me`: nenhum comportamento muda lá"
  - "Os outros campos do cadastro (`email`, `password`, `consents`), inclusive a coerção de número para texto"
  - "Contas já gravadas: sem migration, sem limpeza e sem validar o que sai (decisão 5)"
  - "`shared/problem/**`, `shared/openapi/**`, `security/**`, `application`, `infrastructure`, `db/migration/**`, `TODO.md`"
testes:
  - backend/src/test/java/com/fintrack/testsupport/NomesDeExibicao.java
  - backend/src/test/java/com/fintrack/auth/api/CadastroWebTest.java
  - backend/src/test/java/com/fintrack/users/api/EditarPerfilWebTest.java
  - backend/src/test/java/com/fintrack/users/NomeDeExibicaoE2E.java
artefatos:
  - docs/artifacts/api.yml
regras: []
---

## O quê

`POST /api/v1/auth/register` trata o `displayName` como o `PATCH /users/me`: só texto JSON, pontas aparadas (`strip`), depois
de 1 a 100 caracteres, com algo que se desenhe e sem controle, quebra de linha ou inversor de escrita. O que foge disso é 400
`validation` com um único erro, no campo `displayName`, sem criar conta e sem gastar o limite de cadastro.

## Por quê

`auth/api/CadastroRequest.java` valida o nome só com `@NotBlank @Size(min = 1, max = 100)`; `users/api/UpdateProfileRequest.java`
usa `@NomeDeExibicao`, `TextoEstrito` e `strip`. Um nome com U+202E entra pelo cadastro e aparece invertido na lista do
administrador. A M-0033 deixou o caso fora (decisão 7).

### O que cada rota faz hoje

Medido em 2026-12-29 sobre a `m-0033` (`586fa9d`), com uma sonda temporária (apagada) contra a aplicação e o Postgres reais.
«Regra» é `validation.nome`; «formato» é `validation.tipo`; «tamanho» é o `Size`.

| `displayName` enviado | Cadastro | `PATCH /users/me` |
|---|---|---|
| vazio | 400, **dois erros** (tamanho e «não pode ficar em branco») | 400, regra |
| só espaços ASCII | 400, «não pode ficar em branco» | 400, regra |
| só NBSP, ZWSP/ZWJ, U+3164 ou acento solto | **201** | 400, regra |
| `\n`, TAB, DEL, U+0085, U+2028 no meio | **201** | 400, regra |
| U+202E, U+200F | **201** | 400, regra |
| `\n` na ponta | **201**, grava o `\n` | 200, grava sem |
| espaços nas pontas | **201**, grava com os espaços | 200, grava sem |
| NBSP nas pontas | 201, mantém | 200, mantém |
| U+0000, surrogate solto | 400, formato (M-0033) | 400, formato |
| 100 caracteres / 101 | 201 / 400, tamanho | 200 / 400, regra |
| 100 caracteres com espaços em volta | **400**, tamanho | 200 |
| 50 emojis (100 unidades UTF-16) / 51 | 201 / 400 | 200 / 400 |
| 51 `e` com acento decomposto (102) | 400 | 400 |
| emoji com ZWJ; `Jose` + U+0301 | 201, como veio | 200, como veio |
| número, decimal, booleano | **201**, grava `"123"`, `"1.5"`, `"true"` | 400, formato |
| lista | 400, formato | 400, formato |
| `null` explícito | 400, «não pode ficar em branco» | 400, formato |

O teto conta unidades UTF-16 nas duas rotas (`String.length()`), sem normalização Unicode. O `maxLength: 100` do OpenAPI conta
pontos de código: 51 emojis cabem no contrato e a aplicação recusa. Já é assim hoje; a ficha não muda.

## Como

- **Uma regra, um lugar:** `NomeDeExibicao`, `NomeDeExibicaoValidator` e `TextoEstrito` passam de `users/api` para `shared/web`,
  públicos (anotação, classe e construtor), ao lado do `TextoDeEntrada`. `auth` não pode importar `users.api` (R4: entre módulos
  só `application.port.in` e `domain.event`), `shared` é acessível aos dois e não acessa módulo (ADR-0001, seção 2). O
  `GrantConsentRequest` também usa o `TextoEstrito` e só troca o import.
- `CadastroRequest.displayName`: `@NotNull @NomeDeExibicao @JsonDeserialize(using = TextoEstrito.class)`, sem `@NotBlank` e
  sem `@Size` (manter qualquer um dá dois erros no campo ou outra mensagem). O `@Schema` fica como está. O `strip` entra no
  construtor compacto do record, com `null` preservado (o campo ausente chega nulo).
- **Descrição publicada:** `openapi.cadastro.displayName` passa a ter o texto de `openapi.perfil.displayName`, nos dois
  bundles; `task api:export` regrava o `api.yml`.

### O que muda para o cliente

- Passam a ser 400: controle, quebra de linha, inversor, nome sem nada visível, número e booleano.
- Passam a ser aparados: espaços, tabulação e quebra de linha nas pontas (100 caracteres com espaços em volta passam a ser 201).
- Mensagem: vazio, em branco e longo passam a dizer `validation.nome` («Use de 1 a 100 caracteres visíveis, sem quebra de
  linha nem caracteres de controle.»), um erro só. `validation.nome` não muda e não há chave nova. Campo ausente ou `null`
  explícito dizem «não pode ser nulo» no lugar de «não pode ficar em branco» (nenhum teste fixa esse texto).

### `api.yml` e oasdiff

Medido com a referência: o único diff do `api.yml` é a `description` de `CadastroRequest.displayName`; `required`,
`minLength` e `maxLength` ficam iguais.

O `task api:check` da referência passou: `OpenApiSnapshotIT` verde e `oasdiff breaking` contra a `origin/main` (`e2701e2`) sem
quebra. O `oasdiff changelog` contra a base desta ficha responde «No changes to report, but the specs are different».

**É quebra de comportamento mesmo sem o oasdiff acusar:** pedido que hoje recebe 201 passa a receber 400. Não há cliente
publicado (o front não existe e o `smoke.sh` cadastra `Smoke`), então não pede versão nova da API.

## Contas já gravadas

Sem migration e sem mudar leitura. O `NomeDeExibicaoE2E` fixa o que já acontece hoje:

| Ação | Resultado |
|---|---|
| login | 200 |
| `GET /users/me` | 200, o nome como está gravado |
| `PATCH` de outro campo | 200; a regra só vale para campo que vem no corpo e o nome fica como está |
| `PATCH` reenviando o mesmo nome | 400 `validation` (um formulário que mande tudo de volta obriga a corrigir o nome) |
| exportação | `data.users[0].display_name` como está gravado |
| lista do administrador | mostra como está gravado (leitura do código, `UserDirectoryJdbc`; não medido) |

A conta se corrige sozinha por um `PATCH` com um nome válido. Para achar candidatas, se um dia houver base com dado real:
`select id from users where deleted_at is null and display_name ~ '[[:cntrl:]\u061C\u200E\u200F\u2028-\u202E\u2066-\u2069]'`
(não medida; não alcança os nomes só com invisíveis).

## Testes

Vermelhos em 2026-12-29 (`task test:filtro -- 'CadastroWebTest,EditarPerfilWebTest,NomeDeExibicaoE2E'`): 227 casos, 39
falhas, 0 erros. `EditarPerfilWebTest` 123 verdes, `CadastroWebTest` 34 de 98, `NomeDeExibicaoE2E` 5 de 6.

| Teste | prova · mata | Hoje |
|---|---|---|
| `deve_recusar_no_cadastro_o_nome_que_o_perfil_recusa` (30) | mesma lista do perfil, um erro, caso de uso e limite intocados · só `@Size`/`@NotBlank`, regra pela metade, anotação antiga mantida ao lado | 27 vermelhos; os 3 de U+0000 e surrogate já passam (M-0033) |
| `deve_recusar_no_cadastro_o_nome_que_nao_e_texto_sem_converter` (3) | só string · coerção de número e booleano | vermelho |
| `deve_aparar_as_pontas_do_nome_antes_de_medir_e_de_entregar` (4) | o mesmo `strip` · validar sem aparar, `trim()`, medir antes | vermelho |
| `deve_entregar_como_veio_o_nome_legitimo` (14) | não endurecer além do perfil · recusar ZWJ, marca ou emoji; normalizar | **fixa o atual** |
| `NomeDeExibicaoE2E.deve_recusar_no_cadastro_como_o_perfil_recusa_e_nao_criar_conta` (3) | o defeito na aplicação real, `errors[]` igual nas duas rotas · regra só no `PATCH` | vermelho (201) |
| `NomeDeExibicaoE2E.deve_gravar_e_responder_o_nome_sem_os_espacos_das_pontas` | aparo no 201, no banco e no `GET` · aparar só para validar | vermelho |
| `NomeDeExibicaoE2E.deve_publicar_no_cadastro_a_mesma_descricao_do_nome_que_no_perfil` | o contrato avisa · mudar o comportamento sem o contrato | vermelho |
| `NomeDeExibicaoE2E.deve_deixar_a_conta_antiga_entrar_ler_editar_outro_campo_e_exportar` | conta antiga · validar a saída, revalidar no `PATCH` parcial, `CHECK` no banco | **fixa o atual** |

As listas do `EditarPerfilWebTest` foram movidas para `testsupport/NomesDeExibicao`, para as duas rotas lerem as mesmas; os
valores são os mesmos, mais 51 emojis. Nenhum caso dele saiu.

**Implementação de referência:** houve, num clone descartável, porque o vermelho não mostra dois riscos (a fronteira R4 e o
que muda no `api.yml`). Com ela passaram os três testes
acima, `CadastroE2E`, `PerfilE2E`, `TextoDeEntradaE2E`, `ConsentimentoE2E`, `AdminUsersE2E`, `OpenApiCompletudeIT`, `task test`
(1227 casos), `task lint` e `task api:check`. Não rodaram `task cover`, o `mutation:diff` nem os mutantes (são do confronto).

## Raio

- `grep -rln 'NomeDeExibicao\|TextoEstrito' --include=*.java --include=*.md --include=*.xml --include=*.yml .`: os três
  arquivos que saem de `users/api`, `UpdateProfileRequest`, `GrantConsentRequest`, um comentário no `TextoDeEntradaE2E`,
  fichas M-0012 e M-0033 e o `TODO.md`. Nada em `pom.xml`, `Taskfile.yml` ou `.claude/**`.
- `grep -rn 'validation.nome' backend/src/main`: a anotação e os dois bundles.
- `grep -rn 'displayName' tests/ .github`: `tests/smoke/smoke.sh:105` (`Smoke`) e `:178` (`Smoke Editado`), válidos.
- `grep -rn 'Cadastros.corpoCom([^,]*, "displayName"' backend/src/test/java`: `CadastroE2E:266` (só espaços, segue 400) e
  `TextoDeEntradaE2E:129` (verde na referência).
- `grep -rn 'display_name' backend/src/test/java`: testes que gravam `Teste …` direto no banco; não passam pela regra.
- `grep -rn -i 'displayName' docs/adr docs/artifacts/README.md README.md docs/references`: nada sobre a regra. Não há front.

## Conflito previsto

- **M-0034** (em execução): mexe em `messages*.properties` e `api.yml`. Aqui é uma linha em cada bundle e a `description` de
  um campo; quem entrar depois resolve o texto e roda `task api:export`. Ela passa a exigir `currentPassword` no `POST` da
  exportação: o E2E da conta antiga já manda o corpo (hoje ignorado), então não deve quebrar; não foi rodado junto.
- **M-0035**: mexe no `api.yml`, mesma resolução. **M-0037** mexe em `shared/web/CorrelationIdFilter`, sem sobreposição.
- Esta ficha está sobre a `m-0033`, ainda sem merge: entra depois dela.

## O que a ficha não cobre, e por quê

- **Gate de mutação:** `shared.web` e `users` não estão nos pacotes do `mutation:diff`; o PIT não vê o validador. Vê o
  `CadastroRequest` (`auth.api`), coberto pelo `CadastroWebTest`.
- Teto em pontos de código, normalização NFC/NFD, NBSP nas pontas: iguais nas duas rotas hoje, não mudam.
- Ausente e `null` no cadastro: só o campo e o status são fixados (`CadastroWebTest`, «nome ausente»), não a mensagem.

## Decisões (recomendada → alternativa)

**Gate de 2026-12-29:** seguiram as recomendadas, sob a autorização geral do Arthur.

Nenhuma cria ou altera ADR.

1. Pontas: **aparar, como o `PATCH`** → recusar ponta com espaço (contraria o perfil) ou não aparar (as rotas seguem diferentes).
2. Tipo: **só texto, como o `PATCH`** → manter `123` → `"123"` no cadastro.
3. Onde: **`shared/web`** → pôr a anotação em `users.application.port.in` (R4 aceita, mas leva validação de HTTP para a porta)
   ou copiar em `auth` (duas regras que divergem).
4. Mensagem: **`validation.nome`, um erro só** → manter as mensagens atuais de vazio e tamanho e somar a regra.
5. Contas antigas: **nada, sem migration** → V10 que limpa os nomes (altera dado do titular sem ele saber, e não há produção)
   ou limpar na leitura.
6. Contrato: **descrever o teto e o aparo também no cadastro** → não tocar em bundles e `api.yml` (menos conflito com a M-0034).

## Pronto quando

- [ ] `task test:filtro -- 'CadastroWebTest,EditarPerfilWebTest,NomeDeExibicaoE2E'` passa (vermelho em `expectativa_commit`)
- [ ] `task test:filtro -- 'CadastroE2E,PerfilE2E,TextoDeEntradaE2E,TextoDeEntradaWebTest,ConsentimentoE2E,ArchitectureRulesTest'` continua verde
- [ ] `docs/artifacts/api.yml` regravado; `task test`, `task lint` e `task api:check` verdes

## Confronto
**Veredito: CONFORME** (2026-12-29), com um caso de teste acrescentado no próprio confronto. Sem causa a propor.

**Base:** a expectativa é o `47423ce`; `expectativa_commit` aponta para o `6cf71ea`, o merge da `main` e da M-0035 feito depois dela
e antes do código. O `task confrontar` mede desde o merge: 9 arquivos, todos em `arquivos:`. O código estava sem commit.

**Evidência:** `task cover` (1243 de unidade, 589 de integração e E2E), `task lint` e `task api:check` (sem quebra acusada) já
tinham rodado neste worktree com este código; li os logs, não repeti. Entre as classes verdes, as do «Pronto quando».

- **O pedido, e só ele:** as duas rotas usam a mesma anotação, o mesmo `TextoEstrito` e o mesmo `strip`, sem cópia da regra em
  `backend/src/main`. A validação lê o valor já aparado. Os três arquivos movidos só mudam pacote, `import` e visibilidade; o
  `api.yml` e os bundles só mudam a descrição do campo.
- **Diferença entre as rotas:** resta a mensagem do `null` explícito («não pode ser nulo» no cadastro, `validation.tipo` no
  `PATCH`), que a ficha declara.
- **Exceção no construtor compacto:** `strip` com o `null` preservado não lança. Lista e objeto no nome, testados no clone, são
  400 `validation` com `validation.tipo`.
- **Cota e conta:** o `@Valid` recusa antes do corpo do controller; o caso de uso e o limite ficam intocados
  (`verifyNoInteractions`) e o E2E conta zero contas.
- **Pacote:** `ArchitectureRulesTest` verde; `shared/web` não importa módulo.
- **Conta antiga:** login, leitura, edição de outro campo e exportação fixados no E2E. A lista do administrador segue sem medição.

**Buraco fechado:** nenhum caso mandava `displayName: null` (a ficha dava o nulo por coberto pelo «nome ausente», que só omite o
campo). Entrou `nome nulo` em `corposInvalidos` do `CadastroWebTest`; o mutante abaixo sobreviveu sem ele e morreu com ele.

**Mutantes** (clone, um por vez, `sha256sum` conferido na volta; só `CadastroWebTest`):

| Mutante | Resultado |
|---|---|
| `TextoEstrito` troca o `null` explícito por um nome fixo | sobreviveu; morto pelo `nome nulo` |
| `trim()` no lugar de `strip()` | morto (espaço ideográfico) |
| `@Size` mantido ao lado de `@NomeDeExibicao` | morto (5 casos da lista de recusados) |
| sem `@JsonDeserialize(using = TextoEstrito.class)` | morto (número, decimal, booleano) |
| sem `@NotNull` | morto (nome ausente e nulo) |
| `strip()` sem a guarda de `null` | morto (nome ausente e nulo) |

**Sem cobertura:** os mutantes declarados que dependem do E2E ou do validador não foram aplicados (teto de 6; o vermelho da
expectativa já mostra o «regra só no `PATCH`»). O `mutation:diff` não vê `shared.web`, como a ficha diz. Depois do caso novo
rodou só o `CadastroWebTest` (99 verdes), não a suíte inteira.

**Para o fecho:** o item do `TODO.md` segue aberto (fora do escopo desta ficha).
