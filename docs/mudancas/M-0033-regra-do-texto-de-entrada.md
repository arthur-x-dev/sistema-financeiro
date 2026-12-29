---
id: M-0033
titulo: Recusar o texto que o sistema não guarda e gravar o e-mail na caixa que o banco compara
origem: TODO.md (U+0000 no cadastro; e-mail com Σ; sort= vazio, causa `M-0004 ?`); achados nos confrontos da M-0007 e da M-0015
status: fechada
expectativa_commit: d2907fe
ultimo_commit: cf7a487
arquivos:
  - backend/src/main/java/com/fintrack/shared/web/**
  - backend/src/main/java/com/fintrack/users/api/TextoEstrito.java
  - backend/src/main/java/com/fintrack/users/application/RegisterUserService.java
  - backend/src/main/java/com/fintrack/users/infrastructure/UserStoreJdbc.java
fora_do_escopo:
  - "`shared/problem/**`, `shared/openapi/**`, `messages*.properties`, `docs/artifacts/api.yml`: a M-0016 mexe neles, e esta ficha não precisa"
  - "`shared/paging/**`: `sort=` vazio fica como está (decisão 6)"
  - "Assinatura do porto `UserStore` (o `VerifyCredentialsServiceTest` o implementa à mão)"
  - "`ChavesDoLimite`, `security/**`, `db/migration/**` (a V10 continua livre)"
  - "Controle, quebra de linha e inversor de escrita no nome do cadastro (decisão 7)"
  - "Erro do Tomcat em `%00` no caminho (M-0032)"
testes:
  - backend/src/test/java/com/fintrack/shared/web/TextoDeEntradaWebTest.java
  - backend/src/test/java/exemplo/fundacaohttp/ControladorDeTexto.java
  - backend/src/test/java/com/fintrack/shared/TextoDeEntradaE2E.java
  - backend/src/test/java/com/fintrack/auth/EmailUnicodeE2E.java
  - backend/src/test/java/com/fintrack/shared/paging/PedidoDePaginaTest.java
  - backend/src/test/java/com/fintrack/shared/paging/PaginacaoWebTest.java
artefatos: []
regras: []
---

## O quê
1. Nenhum texto do corpo JSON com U+0000 ou surrogate solto passa da entrada: 400 `validation`, com o campo em
   `errors[]`. Vale para qualquer string de qualquer rota, sem anotação no campo, senha inclusive.
2. O e-mail é gravado com o `lower` do próprio banco: quem se cadastra entra e recupera a senha com o texto que digitou.
3. `sort=` vazio continua sendo «sem ordem» (200), agora fixado por teste.

## Por quê
Medido em 2026-12-29 em `origin/main` (`23e6b5c`), com uma sonda temporária contra a aplicação e o `postgres:16.16-alpine`.

### Texto de entrada
| Campo | U+0000 | Surrogate solto |
|---|---|---|
| cadastro `displayName` | **500** | 201; grava `Ana?` e responde o original |
| cadastro `email` | 400 | 201; grava `?` no lugar |
| cadastro `password` | 201, e entra | **500** (BouncyCastle) |
| login `email` | 400 | 401 |
| login `password` | 200 com a mesma senha do cadastro | 401 |
| esqueci `email` | 400 | 202 |
| redefinir `token` | 400 | 400 |
| redefinir `password` | 400 (token inválido) | 400 com token inválido; **500** com token válido |
| troca `currentPassword` | não medido (a sonda usou o método errado) | 400 |
| troca `newPassword` | não medido | **500** |
| exclusão `currentPassword` | 400 | 400 |
| consentimento `policyVersion` | **409** | 4xx (`ConsentimentoE2E`) |
| `consents`, `purpose`, chave desconhecida | 400 | não medido |
| perfil `displayName`, `locale`, `timezone` | 400 (`PerfilE2E`) | 400 no `displayName` (`PerfilE2E`) |

Fora do corpo, nada medido dá 500: `%00` no caminho (`{purpose}`, `{id}`) é 400 em HTML do Tomcat (M-0032); cookie
`fintrack_rt=%00abc` é 401; `X-Correlation-Id` inválido é substituído. `If-Match`, `Authorization` e
`X-Correlation-Id` só passam por expressão regular, o cookie vai ao banco como SHA-256, `User-Agent` não é lido
(leitura do código). Na `main` não há parâmetro de consulta que leve texto ao banco; o `q` da M-0016 já recusa U+0000
por conta própria (lido, não medido). No Redis só entram HMACs.

### E-mail
`RegisterUserService.java:79` grava `comando.email().toLowerCase(Locale.ROOT)`; o banco compara `lower()` dos dois lados.

| Parte local digitada | Gravada | Login com o digitado | Esqueci | Outra grafia cadastra? |
|---|---|---|---|---|
| `ΟΔΟΣ`, `Σ`, `AΣ-` | com `ς` | 401 | nenhum e-mail | 201, segunda conta |
| `İSA` | `i` + U+0307 | 401 | nenhum e-mail | 201, segunda conta |
| `ΟΔΟΣ.X` | com `σ` | 200 | chega | 409 |

A causa do TODO está **confirmada** para o `Σ` em fim de palavra, e há uma segunda da mesma família (`İ`). A terceira
descarta a saída «minúscula ponto a ponto» (`Character.toLowerCase`, a da chave do Redis): comparados todos os pontos de
código, o Java baixa 69 que o banco não baixa (`Ⓐ`, U+2C2F, U+A7C0, U+10570…), e nenhum o contrário. Medido: `Ⓐ` é
gravado `ⓐ` hoje, e o login com o digitado falha (vermelho do `EmailUnicodeE2E`).

Login e esqueci comparam no banco com o texto digitado (`cast(? as citext)`), e não mudam. A cota e o bloqueio usam
`ChavesDoLimite.normalizar`, que baixa **pelo menos** tudo o que o banco baixa: nunca dá balde novo à mesma conta; nos 69
pontos, duas contas distintas dividem o balde (aceito).

### `sort=`
`PedidoDePagina.de` trata nulo e em branco igual. A nota da M-0004 («nenhum teste decide») é imprecisa: o
`PedidoDePaginaTest` já fixava `"   "`; faltava o `""`.

Uma referência descartável do **Como**, num clone fora da árvore, deixou verdes 377 casos (os novos, `CadastroE2E`,
`PerfilE2E`, `EditarPerfilWebTest`, `ConsentimentoE2E`, `LoginE2E`, `ArchitectureRulesTest`, `OpenApiSnapshotIT` e
outros) e o `task lint`. Nela não rodaram `task test`, `task api:check` nem o `VerifyCredentialsServiceTest`.

## Como
- **Uma regra, um lugar**, em `shared/web`: desserializador de `String` registrado no Jackson da aplicação
  (`@JacksonComponent` ou módulo), que recusa U+0000 e surrogate sem par com `InputMismatch` do próprio Jackson. O
  `ManipuladorDeProblemas` já converte isso em 400 com o campo e `validation.tipo`. A coerção que o padrão faz hoje
  (número para texto onde não há `TextoEstrito`) não muda. O valor recusado pode ser senha: não o pôr na mensagem nem
  em log.
- `TextoEstrito` tem desserializador próprio por anotação: chama a mesma verificação.
- **E-mail:** o `insert` do `UserStoreJdbc` grava `lower(cast(? as text))`; o `RegisterUserService` não chama mais
  `toLowerCase` e devolve o e-mail **lido** depois do `insert`, na mesma transação (`buscarPerfil`), sem mudar o porto.
- **Contas já gravadas:** sem migration. Continuam como estão: entram pela grafia gravada (a que o cadastro devolveu) e
  o que se digitava em maiúsculas continua 401. Risco: um cadastro novo da mesma caixa postal cria uma segunda conta.
  Para achar as afetadas: `select id from users where deleted_at is null and (strpos(email::text, 'ς') > 0 or
  strpos(email::text, U&'\0307') > 0)` (não alcança as dos 69 pontos; `ς` digitado de propósito também aparece).

## Conflito previsto com a M-0016
A M-0016 mexe em `ManipuladorDeProblemas`, `OpenApiConfig`, `api.yml` e bundles. Esta ficha não toca em nenhum. Se o
gate escolher mensagem própria (decisão 3, alternativa), passa a tocar em `ManipuladorDeProblemas` e nos bundles, e
entra depois dela. `AdminUsersController` troca o `sort` vazio pelo padrão antes de chamar `PedidoDePagina`, então nem
manter nem recusar no kernel a quebraria; o `AdminUsersE2E` omite o parâmetro no caso «vazio», não manda `sort=`.

## Decisões (recomendada → alternativa)

**Gate de 2026-12-29:** seguiram as recomendadas, sob a autorização geral do Arthur. Na 5, sem migration: ainda não há produção.
1. Texto que não se guarda: **400** → apagar o caractere em silêncio (muda o dado sem avisar).
2. Alcance: **U+0000 e surrogate solto em toda string, senha inclusive** → isentar a senha do U+0000. Consequência da
   recomendada: uma conta cuja senha tenha U+0000 só sai dele pelo «esqueci».
3. Mensagem: **`validation.tipo`, que já existe** → chave nova (`validation.texto`).
4. Caixa do e-mail: **`lower` do banco** → minúscula ponto a ponto no Java (simples, mas erra nos 69).
5. Contas antigas: **sem migration** → V10 que troca `ς` por `σ` e `i`+U+0307 por `i` (colide no índice único se já houver
   as duas, e não distingue o `ς` digitado de propósito). Pergunta ao Arthur: existe base com dado real? O repositório
   não tem deploy, mas isso não foi medido.
6. `sort=` vazio: **manter** (é parâmetro não informado, como `q` e `status` da M-0016) → 400 (mexe em
   `PedidoDePagina` e inverte dois testes daqui e o da M-0004).
7. Nome do cadastro aceita `\n` e U+202E (201, medido), e o `PATCH` recusa: **fora desta ficha**, registrar no `TODO.md`
   → aplicar `@NomeDeExibicao` também no cadastro (move a anotação para `shared` e muda o contrato de erro da rota).

## O que a ficha não cobre, e por quê
- **Consulta, caminho e cabeçalho:** a regra é do corpo JSON. Rota nova que leve texto de parâmetro ao banco precisa
  verificar por conta própria, como a M-0016 faz.
- Chave de mapa e corpo lido como `JsonNode`/`Object`: nenhuma rota tem.
- **Gate de mutação:** `users` e `shared.web` não estão nos pacotes do `mutation:diff`; o PIT não vê esta mudança.
- Parte de domínio não ASCII e normalização Unicode (NFC/NFD): não medidas; o banco não normaliza.
- `validation.tipo` diz «formato esperado», genérico para este caso.
- Comentário de `ChavesDoLimite.normalizar` («como o `citext` a vê») fica impreciso nos 69 pontos.

## Pronto quando
- [ ] `task test:filtro -- TextoDeEntradaWebTest,TextoDeEntradaE2E,EmailUnicodeE2E` passa (vermelho em `expectativa_commit`)
- [ ] `task test:filtro -- PedidoDePaginaTest,PaginacaoWebTest,CadastroE2E,PerfilE2E,EditarPerfilWebTest,ConsentimentoE2E,VerifyCredentialsServiceTest,ArchitectureRulesTest` continua verde
- [ ] `task test`, `task lint` e `task api:check` verdes, sem diff em `docs/artifacts/api.yml`

## Confronto

**Veredito: CONFORME.** O diff faz o **O quê** e o **Como**, e só eles: 4 arquivos, todos em `arquivos:`; nenhum teste
mudou desde `d2907fe` até este confronto (a emenda abaixo acrescenta um). `task test`, `task cover` (1159 e 461 casos),
`task lint` e `task api:check` eram da implementação. A seção `sort=` não tem código novo nem mutante (`shared/paging` fica fora de `arquivos:`).

Mutantes, um por vez, num clone, com o sha256 conferido após cada restauração:

| Mutante | Quem matou |
|---|---|
| deixar o U+0000 passar | `TextoDeEntradaWebTest` (4) |
| deixar o surrogate solto passar | `TextoDeEntradaWebTest` (3) |
| tirar o `@JacksonComponent` | `TextoDeEntradaWebTest` (7) |
| `TextoEstrito` sem a verificação | `TextoDeEntradaE2E` (409 na versão da política) |
| recusar todo surrogate, par inclusive | `TextoDeEntradaWebTest` (texto legítimo) |
| pôr o valor recusado na mensagem da exceção | sobreviveu no confronto; morto na emenda pelo `TextoDeEntradaWebTest` (2) |
| `insert` sem o `lower` do banco | `EmailUnicodeE2E` |
| resposta com o e-mail digitado | `EmailUnicodeE2E` (4) |
| voltar o `toLowerCase(Locale.ROOT)` | `EmailUnicodeE2E` |
| minúscula ponto a ponto no Java | `EmailUnicodeE2E` (caso `Ⓐ`) |

Achados que não mudam o veredito:
- Em sondas temporárias, a senha recusada não apareceu na resposta nem no log.
- Sondas com tipos que nenhuma rota usa: `String[]`, `Set`, lista aninhada, mapa (valor e chave), `Object` e construtor
  `@JsonCreator` com propriedade nomeada recusam; `char[]`, `StringBuilder`, `CharSequence` e `@JsonCreator` delegante
  **aceitam** o surrogate solto. Rota nova com um deles fica fora da regra. No corpo, hoje, não há nenhum.
- A regra não alcança JSON interno: a aplicação não lê JSON do Redis, da trilha nem da exportação pelo Jackson registrado.
- E-mail, medido na aplicação real: redefinição e login com `Σ`, `İ`, `Ⓐ` e maiúsculas passam; o bloqueio soma as duas
  caixas; a corrida de 20 cadastros iguais segue com um 201; o `lower` do banco é idempotente em todos os pontos de
  código. `Ⓐ` e `ⓐ` agora são duas contas (antes, a segunda dava 409): é a caixa do banco (decisão 4).
- Pendência para o fechamento: a decisão 7 (controle e inversor no nome do cadastro) ainda não está no `TODO.md`.

**Emenda (teste apenas).** O `TextoDeEntradaWebTest` ganhou dois casos (U+0000 e surrogate solto, 8 para 10): o valor
recusado não aparece na exceção resolvida, em nenhuma causa dela, nem na resposta. Com o valor na mensagem, os dois
falham; o sha256 do arquivo voltou ao de antes. Já com a `main` (M-0016) na branch: `task cover` com 1175 e 517 casos,
0 falhas e cobertura atingida, `task lint` e `task api:check` verdes. O `task confrontar -- M-0033` responde DIVERGE
mecânico só porque a janela desde `d2907fe` traz os 20 arquivos do merge da M-0016; contra a `main`, o código alterado
são os 4 arquivos de `arquivos:`.

**Veredito final: CONFORME.**
