---
id: M-0053
titulo: Marcar transações com tags, filtrar por tag e listar as tags em uso
origem: docs/fases/fase-2.md, seção «M-0053», com as seções 1, 4.2 e 4.5 e a decisão D2 (`user_id` em `transaction_tags`, nota de 2026-12-29 no ADR-0001)
status: em-execucao
# expectativa_commit: o hash do commit `test(...)`, preenchido ao commitar a expectativa.
expectativa_commit: 281c874
ultimo_commit: 4fec6b9
arquivos:
  - backend/src/main/java/com/fintrack/transactions/**
  - backend/src/main/resources/db/migration/V14__*.sql
  - backend/src/main/resources/messages.properties
  - backend/src/main/resources/messages_pt_BR.properties
  - docs/artifacts/api.yml
  - docs/artifacts/schema.yml
  - docs/artifacts/README.md
  - docs/security.md   # só a linha da matriz de autorização
fora_do_escopo:
  - "`users/**`: o coletor da LGPD acha as tabelas pela coluna `user_id`, e o expurgo é o ouvinte de `transactions`"
  - "`accounts/**`, `categories/**`, `security/**` e `shared/**`: o `TextNormalizer` e o `@NomeDeExibicao` não mudam"
  - "Renomear, apagar ou criar tag avulsa; busca `q` nas tags; filtro por várias tags; tag em regra de categoria"
  - "`backend/pom.xml` e `Taskfile.yml`: `transactions` já está no alcance da mutação"
  - "`README.md` e o texto corrido do `docs/security.md`: M-0058"
testes:
  # novos
  - backend/src/test/java/com/fintrack/transactions/TagsE2E.java
  - backend/src/test/java/com/fintrack/transactions/TagConcorrenteIT.java
  - backend/src/test/java/com/fintrack/transactions/api/TagsWebTest.java
  - backend/src/test/java/com/fintrack/transactions/application/TagsDaTransacaoServiceTest.java
  # casos ou linhas novas em teste que já existe
  - backend/src/test/java/com/fintrack/transactions/ConsultasPorListagemIT.java
  - backend/src/test/java/com/fintrack/migration/IndicesERestricoesIT.java
  - backend/src/test/java/com/fintrack/users/LgpdColetaIT.java
  - backend/src/test/java/com/fintrack/users/LgpdExpurgoIT.java
  - backend/src/test/java/com/fintrack/contract/ContratoPublicadoTest.java
  - backend/src/test/java/com/fintrack/security/MatrizDeAutorizacao.java
  - backend/src/test/java/com/fintrack/security/PreparosDaMatriz.java
  - backend/src/test/java/com/fintrack/shared/web/AcceptNaoAtendidoWebTest.java
  # o campo novo nos construtores, nos dublês e na resposta esperada
  - backend/src/test/java/com/fintrack/transactions/api/TransacoesWebTest.java
  - backend/src/test/java/com/fintrack/transactions/api/BuscaDeTransacoesWebTest.java
  - backend/src/test/java/com/fintrack/transactions/api/CategoriaDaTransacaoWebTest.java
  - backend/src/test/java/com/fintrack/transactions/application/BuscaDeTransacoesServiceTest.java
  - backend/src/test/java/com/fintrack/transactions/application/CategorizacaoServiceTest.java
  - backend/src/test/java/com/fintrack/transactions/application/LivroDeTeste.java
  - backend/src/test/java/com/fintrack/transactions/application/SaldoPropriedadeTest.java
  - backend/src/test/java/com/fintrack/transactions/application/TransacaoServiceTest.java
  - backend/src/test/java/com/fintrack/transactions/infrastructure/TransacaoNaPortaIT.java
artefatos:
  - docs/artifacts/api.yml
  - docs/artifacts/schema.yml
  - docs/artifacts/README.md
regras: [2, 5, 7]
---

## O quê
A pessoa marca as próprias transações com até 10 tags (`tags` no `POST` e no `PATCH`), filtra a busca por `tag` e lista em
`GET /api/v1/tags` as que estão em uso, sem ver nada de outra pessoa.

## Por quê
O ADR-0001 (seção 4) e a fase 2 preveem a rota e o filtro. A M-0050 deixou o `tag` de fora e mediu o B18 sem tags.

## Como
**O texto de uma tag:** `strip()`, depois NFC; de 1 a 40 `code points`; com algo visível e sem controle, quebra de linha,
inversor de escrita, U+0000 ou surrogate solto (a regra do nome de exibição, com outro teto). Espaços internos ficam.

**Iguais** são as que o `lower` do banco iguala: a caixa não conta, o acento conta. O `TextNormalizer` **não serve**: ele tira
o acento e junta «maçã» com «maca». Exibe-se a grafia do **primeiro uso** (no mesmo pedido, a primeira da lista).

**`tags` no pedido:** lista de textos, até 10 itens **enviados**. Na criação, ausente, `null` e `[]` são nenhuma. No `PATCH`,
ausente não muda; `[]` e `null` limpam (como os outros opcionais); a lista substitui a inteira. Item `null` ou que não é texto,
valor que não é lista, item inválido ou 11 itens: 400 `validation` com um erro no campo `tags` (sem índice).

**Resposta:** `tags` sempre presente (`[]` sem tag), em ordem de `lower(name)`, também na correção de categoria.

**`PATCH` só de `tags`** é edição: sobe a versão e a `ETag`, audita `fields: ["tags"]` sem o texto, não mexe no saldo.

**Ordem de trava:** categoria, linha da transação, contas, **tags** (a regra vem depois da linha e a correção não grava tag).
As tags novas são gravadas numa ordem fixa, a de `lower(name)`, e quem perde a corrida de um nome usa a linha do vencedor.
Um comando que insere com `on conflict do nothing` e um segundo que lê resolvem.

**Filtro `tag`** em `GET /transactions`: a tag inteira, sem caixa, `%` e `_` literais, com o mesmo aparo e NFC. Vazio ou em
branco é o mesmo que ausente. Tag inexistente ou só de outra pessoa: 200 vazia (não é id). U+0000, controle ou mais de 40:
400 no campo `tag`. Soma com os outros filtros, na página e na contagem.

**`GET /api/v1/tags`** (`USER`): `Pagina` de `{"name"}`, só das tags com transação viva da pessoa; `page` e `size` como nas
outras listas, `sort` só `name` (`asc` por padrão). `operationId` `listarTags`; 200, 400 e 401; sem trilha. Até 3 comandos.

**A tag que ninguém mais usa** continua gravada: sai da lista, volta com a grafia antiga e vai na exportação da LGPD.

**B18.** As tags vêm agregadas no SQL da própria página (subconsulta `array(...)` ordenada, sem `join` que multiplique linha):
o teto de 3 comandos não muda.

**V14.** `tags` com as colunas «aud» e «sd» do ADR-0001 e único parcial em `(user_id, lower(name))`; `transaction_tags` com
`transaction_id`, `tag_id`, `user_id` e chave nos dois primeiros. FKs `restrict`, cada uma com índice não parcial. O expurgo
apaga os vínculos, depois as tags, antes das transações irem embora de vez.

**Assinaturas que os testes usam** (o resto é do implementador):
- `tags` (`List<String>`) como último componente de `Transaction`, e antes de `ip` em `CreateTransaction.Command` (nunca nulo)
  e em `UpdateTransaction.Command` (nulo não muda, vazia limpa). `tag` como último componente de `SearchTransactions.Query` e de
  `TransactionSearch.Filter`.
- `TransactionStore.replaceTags(userId, transactionId, tags)` devolve o que ficou gravado, na ordem da resposta. O `PATCH` sem
  `tags` não a chama. `insert` e `update` não gravam tag.
- `application.port.in.ListTags.list(userId, PedidoDePagina)` devolve `Pagina<String>`; `api.TagController`.
- `toString()` de resposta, comandos, consulta e filtro sem o texto das tags; nada delas no log nem na trilha.

**Armadilhas:** o `returning` da edição não vê os vínculos gravados depois dele; o contrato pede `maxItems`, `minLength` e
`maxLength` dos itens, e `null` aceito no `PATCH`; o perfil `openapi` precisa do `ListTags` sem banco; o SQL só de constantes;
exemplo de parâmetro é mandado à rota; ver `docs/references/armadilhas-de-rota-e-contrato.md`.

**Referência de implementação:** houve, num clone e fora do commit, só para a corrida da tag nova e a agregação no SQL.

## Varredura (3a)
| Comando | Achado |
|---|---|
| `git grep -lnE "api/v1/transactions\|TransactionResponse" -- backend/src/main tests Taskfile.yml .github docs/artifacts/README.md README.md docs/security.md frontend` | o controller, a resposta, a matriz do `security.md` e o `docs/artifacts/README.md`: todos em `arquivos:` |
| `git grep -nE "implements Transaction(Store\|Search)\|new Transaction(Service\|SearchService)?\(" -- backend/src` | em `main`, só `transactions/**`; nos testes, os nove do grupo «construtores» e o `LivroDeTeste` |
| `grep -rn '"tags"\|tag=' backend/src/test` | **comportamento antigo:** o `TransacoesWebTest` recusava `tags` como campo de ficha futura; saiu da lista |
| `git grep -nwiE "tags?" -- backend/src/main docs/security.md docs/artifacts/README.md README.md` | nada sobre tags de transação |
| leitura do `ColetorDeDadosJdbc` | não ordena por `id`: `transaction_tags` entra sem mudança |

O `ContratoPublicadoTest` fechava a lista de parâmetros da busca: ganhou o `tag`. Não há front com tipos gerados.

## Testes
Cada caso tem a linha `prova: … · mata: …`.

**Medido em 2026-12-30**, sobre a M-0052 fechada, num clone com um esqueleto só de assinaturas e sem a V14 (a expectativa
sozinha não compila: faltam `ListTags`, `TagController`, `replaceTags` e os componentes novos).

| Teste | Vermelho | Saída |
|---|---|---|
| `TagsWebTest` | 23/47 | 201 esperado, 400 «campo desconhecido»; 404 em `/tags`; filtro aceito sem filtrar |
| `TagsDaTransacaoServiceTest` | 4/5 | o serviço não grava tag |
| `TransacoesWebTest` | 1/64 | resposta sem `tags` |
| `BuscaDeTransacoesServiceTest` | 1/12 | o filtro não leva a tag |
| `AcceptNaoAtendidoWebTest` | 12/348 | `/tags` é 404 |
| `ContratoPublicadoTest` | 3/13 | sem `tag`, sem `tags`, sem `TagResponse` |
| `ScriptsDeInfraTest` | 1/3 | `security-secoes.sh`: a matriz do `security.md` não tem a linha |
| `TagsE2E` | 6/7 | o validador recusa `tags` e `/tags` |
| `TagConcorrenteIT` | 16/16 | 400 no lançamento com `tags` |
| `ConsultasPorListagemIT` | 2/3 | sem a tabela e sem a rota |
| `MatrizDeAutorizacaoE2E` | 3/7 | linha sem rota |
| `IndicesERestricoesIT`, `LgpdColetaIT`, `LgpdExpurgoIT` | 3/50, 3/6, 1/1 | `relation "tags" does not exist` |

`task lint` verde com o esqueleto.

**Passam sem a implementação, de propósito:** os 23 casos de recusa do `TagsWebTest` (hoje `tags` é campo desconhecido, no
mesmo campo), o do `toString()` e, no `TagsE2E`, o de recusa sem gravar quando só a V14 existe. Valem contra os mutantes deles.

**Com a referência:** `TagConcorrenteIT`, `ConsultasPorListagemIT`, `IndicesERestricoesIT`, as duas da LGPD,
`MatrizDeAutorizacaoE2E` e `TagsE2E` (sem o validador de contrato, que depende do `api.yml` anotado) verdes. Dois mutantes já
vistos morrer: tags gravadas na ordem do pedido (ordem oposta) e tags antes do saldo só na criação (conta e tag).

**Mutantes do confronto além dos dos casos:** tag procurada sem `user_id` no vínculo; filtro `tag` fora da contagem;
`replaceTags` chamado antes do `update` com versão.

**Sem cobertura:**
- O SQL das tags está em `*Jdbc*`: o gate de mutação não o vê (só IT e E2E).
- `tag` repetido na consulta junta por vírgula, como o `q`.
- Caixa e ordem fora do ASCII seguem o banco; `order by name` sem `lower` pode ser equivalente na collation dele.
- Caractere de formato ao lado de texto visível (ZWSP, ZWJ) faz tag distinta, como nos nomes.
- Sem teto de tags por pessoa; contagem e página de `GET /tags` sem instantâneo; `created_by` de `tags` não é conferido.
- `ExemplosDeErroReaisE2E`, `OpenApiCompletudeIT` e `TransacoesBuscaE2E` pegam a rota e o parâmetro novos sem mudar, e só
  medem com o `api.yml` da implementação.

## Gate (recomendada → alternativa)
- **G1. `tags: null` no `PATCH`:** limpa, como os outros opcionais → 400.
- **G2. Teto de 10:** conta os itens enviados → conta as distintas.
- **G3. Tag inexistente no filtro:** 200 vazia → 400 como id alheio. Valor que nenhuma tag pode ser: 400 → lista vazia.
- **G4. Espaços internos:** ficam, como nos nomes de conta e de categoria → sequências viram um só.
- **G5. `GET /tags`:** `Pagina` de `{"name"}`, como as outras listas → lista solta de textos, sem página.
- **G6. Tag sem uso:** fica gravada → apagada na última desmarcação (mais uma corrida a resolver).

Nenhuma muda ADR nem pede biblioteca.

**Gate de 2026-12-30:** seguiram as recomendadas, sob a autorização geral do Arthur.

## Pronto quando
- [ ] `task test:filtro -- 'Tags*Test,TransacoesWebTest,BuscaDeTransacoes*Test,AcceptNaoAtendidoWebTest,ContratoPublicadoTest'` passa
- [ ] `task test:filtro -- 'TagsE2E,TagConcorrenteIT,ConsultasPorListagemIT,IndicesERestricoesIT,Lgpd*IT,MatrizDeAutorizacaoE2E'` passa
- [ ] página de 50 com tags em até 3 comandos SQL, o mesmo número que a de 1
- [ ] `task test`, `task cover`, `task lint`, `task api:check` e `task mutation:diff` verdes
- [ ] `api.yml`, `schema.yml`, `docs/artifacts/README.md` e a matriz do `docs/security.md` no mesmo commit

## Confronto
_Preenchido pelo `qa-tester` depois do diff. Nunca por quem implementou._
