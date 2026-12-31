# Segurança do backend

Este documento descreve o que o backend faz hoje. O porquê de cada escolha está nos [ADRs](adr/README.md). Como subir o
projeto está no [README](../README.md).

## Senhas

- A senha é guardada como hash Argon2id. O texto da senha não é guardado.
- A senha nova, no cadastro, na troca e na redefinição, tem de 12 a 128 caracteres.
- Três ações de quem já entrou pedem a senha atual: trocar a senha, excluir a conta e pedir a exportação dos dados. Assim
  um access token roubado não basta para nenhuma delas.
- Os erros de senha atual nas três ações somam num só contador por usuário, separado do contador do login.
- «Esqueci minha senha» envia por e-mail um link que vale uma vez só. Um pedido novo substitui o link anterior. A resposta
  não diz se a conta existe.
- O login dá a mesma recusa para e-mail desconhecido e para senha errada.

## Tokens de acesso

- O access token é um JWT assinado com ES256. O cabeçalho leva o `kid` da chave.
- As claims são `sub` (o usuário), `roles`, `jti` (o id do token), `iat` e `exp`.
- Ele sai só no corpo da resposta. O backend não o põe em cookie, e o cliente não deve guardá-lo em `localStorage` nem em
  `sessionStorage`.
- O cliente o envia no cabeçalho `Authorization: Bearer`.
- A cada pedido autenticado o backend confere:
  - a assinatura, o algoritmo, o `kid` e a validade;
  - se o `jti` foi revogado, no Redis; o «não está» do Redis é confirmado no Postgres;
  - o usuário, relido no banco. Conta que deixa de estar ativa, e mudança de papel, valem na
    hora.
- A chave privada e o `kid` vêm de `FINTRACK_JWT_PRIVATE_KEY` e `FINTRACK_JWT_KEY_ID`. Sem eles a aplicação não sobe.

## Cookie de refresh

O refresh token vai só no cookie `fintrack_rt`, com estes atributos:

```
HttpOnly; Secure; SameSite=Strict; Path=/api/v1/auth
```

- O script da página não lê o cookie, e o navegador só o envia para as rotas de autenticação.
- O token é um valor aleatório de 256 bits, sem significado próprio. O banco guarda só o SHA-256 dele.
- A proteção CSRF do Spring está desligada. A API não tem sessão de servidor: as rotas protegidas exigem o access token no
  cabeçalho `Authorization`, que o navegador não envia sozinho. O único cookie é este, e com `SameSite=Strict` um pedido
  vindo de outro site não o leva.

## Rotação e reuso

- Cada refresh token vale uma vez. Usá-lo devolve um par novo.
- O segundo uso do mesmo token indica cópia. A sessão inteira cai, a resposta é 401 `token-reused` e a trilha de auditoria
  ganha uma linha. Não há tolerância para pedido repetido.
- Uma sessão é a sequência de tokens que começa num login. Outras sessões do mesmo usuário não são afetadas pelo reuso.

O que cada ação encerra:

| Ação | Sessões (refresh) | Access tokens já emitidos |
|---|---|---|
| Reuso de refresh token | a sessão daquele token | valem até expirar |
| Logout | a do cookie enviado, se for de quem pede | o do próprio pedido é revogado; os outros valem até expirar |
| Redefinição de senha | todas | valem até expirar |
| Troca de senha | todas, e abre uma nova; os links de redefinição também caem | valem até expirar |
| Exclusão da conta | todas; os links de redefinição também caem | deixam de valer na hora, porque o usuário é relido |

## Rate limit

Há dois freios: cotas e bloqueio progressivo. Os números estão em [Tempos e limites](#tempos-e-limites).

- **Cotas por IP:** login, cadastro e pedido de redefinição de senha.
- **Cota por e-mail:** pedido de redefinição de senha.
- **Bloqueio progressivo do login:** vale por e-mail, exista a conta ou não. Depois de várias senhas erradas o e-mail fica
  bloqueado, e cada nova falha dobra o tempo, até o teto. Bloqueado, nem a senha certa entra. O login certo e a redefinição
  de senha zeram a contagem.
- A senha atual (troca, exclusão e exportação) tem o mesmo bloqueio, contado por usuário.
- Acima do limite a resposta é 429, com o cabeçalho `Retry-After`.
- As chaves de limite e de bloqueio no Redis são calculadas por HMAC. Não há e-mail nem IP em claro nelas.

As cotas por IP podem ser mudadas por `FINTRACK_LOGIN_LIMIT_PER_IP`, `FINTRACK_SIGNUP_LIMIT_PER_IP` e
`FINTRACK_FORGOT_LIMIT_PER_IP`. Zero ou valor negativo impede a partida. O bloqueio e a cota por e-mail são fixos.

## Redis fora do ar

- O limite e o bloqueio continuam valendo, contados na memória de cada instância. Essa contagem não herda o que estava no
  Redis e não é partilhada entre instâncias.
- A métrica `fintrack_ratelimit_fallback_total` conta cada operação atendida na memória, e não o número de quedas.
- A revogação de access token é decidida pelo Postgres. Um token revogado continua recusado.
- Se o banco também estiver fora, o pedido autenticado e o logout respondem 503. O backend não responde 401, porque a sessão
  pode ser válida.

## Matriz de autorização

A API nega por padrão. O que não é público exige um access token válido. Tudo sob `/api/v1/admin` exige o papel `ADMIN`, em
qualquer verbo, exista ou não a rota. O recurso de outro usuário responde 404, como se não existisse.

Nas rotas públicas o cabeçalho `Authorization` é ignorado.

| método | rota | nível |
|---|---|---|
| POST | `/api/v1/auth/register` | PUBLICO |
| POST | `/api/v1/auth/login` | PUBLICO |
| POST | `/api/v1/auth/refresh` | PUBLICO |
| POST | `/api/v1/auth/password/forgot` | PUBLICO |
| POST | `/api/v1/auth/password/reset` | PUBLICO |
| POST | `/api/v1/auth/logout` | USER |
| GET | `/api/v1/users/me` | USER |
| PATCH | `/api/v1/users/me` | USER |
| DELETE | `/api/v1/users/me` | USER |
| PUT | `/api/v1/users/me/password` | USER |
| GET | `/api/v1/users/me/consents` | USER |
| POST | `/api/v1/users/me/consents` | USER |
| DELETE | `/api/v1/users/me/consents/{purpose}` | USER |
| POST | `/api/v1/users/me/data-exports` | USER |
| GET | `/api/v1/users/me/data-exports/{id}` | USER |
| GET | `/api/v1/admin/users` | ADMIN |
| GET | `/api/v1/institutions` | USER |
| GET | `/api/v1/accounts` | USER |
| POST | `/api/v1/accounts` | USER |
| GET | `/api/v1/accounts/{id}` | USER |
| PATCH | `/api/v1/accounts/{id}` | USER |
| DELETE | `/api/v1/accounts/{id}` | USER |
| GET | `/api/v1/category-rules` | USER |
| POST | `/api/v1/category-rules` | USER |
| PATCH | `/api/v1/category-rules/{id}` | USER |
| DELETE | `/api/v1/category-rules/{id}` | USER |
| GET | `/api/v1/categories` | USER |
| POST | `/api/v1/categories` | USER |
| PATCH | `/api/v1/categories/{id}` | USER |
| DELETE | `/api/v1/categories/{id}` | USER |
| GET | `/api/v1/transactions` | USER |
| POST | `/api/v1/transactions` | USER |
| GET | `/api/v1/transactions/{id}` | USER |
| PATCH | `/api/v1/transactions/{id}` | USER |
| DELETE | `/api/v1/transactions/{id}` | USER |
| PUT | `/api/v1/transactions/{id}/category` | USER |
| POST | `/api/v1/transfers` | USER |
| GET | `/api/v1/recurrences` | USER |
| POST | `/api/v1/recurrences` | USER |
| PATCH | `/api/v1/recurrences/{id}` | USER |
| DELETE | `/api/v1/recurrences/{id}` | USER |
| GET | `/api/v1/integrations/providers` | USER |
| GET | `/api/v1/bank-connections` | USER |
| POST | `/api/v1/bank-connections` | USER |
| GET | `/api/v1/bank-connections/{id}` | USER |
| POST | `/api/v1/webhooks/{provider}` | PUBLICO |
| GET | `/api/v1/tags` | USER |
| POST | `/api/v1/transactions/{id}/attachments` | USER |
| GET | `/api/v1/transactions/{id}/attachments` | USER |
| GET | `/api/v1/transactions/{id}/attachments/{attachmentId}` | USER |
| DELETE | `/api/v1/transactions/{id}/attachments/{attachmentId}` | USER |

`PUBLICO` no refresh quer dizer sem access token: a credencial é o cookie.

Quem vira `ADMIN`: só a primeira conta, criada com o banco vazio e `FINTRACK_SIGNUP_MODE=FIRST_USER_ONLY`. Nesse modo, padrão
do perfil `prod`, o cadastro se fecha depois dela. No modo `OPEN`, padrão do compose local, ninguém vira `ADMIN`.

## Dinheiro e saldo

- Nos corpos da API, fora os dados da exportação, todo valor viaja como texto, junto da moeda: `{"amount": "10.50", "currency": "BRL"}`. Número JSON, casas a mais do que a
  moeda tem e mais de 12 dígitos inteiros são recusados com 400. Na entrada, nada é arredondado.
- Cada conta tem uma moeda só, que não muda, e o lançamento tem de usar a mesma. Não há conversão.
- O valor do lançamento é maior que zero. O sentido (`CREDIT` ou `DEBIT`) diz se ele soma ou subtrai.
- O saldo parte do saldo de abertura e soma o que foi efetivado. Mudar a abertura desloca o saldo pela diferença.
- Lançamento, edição e exclusão ajustam o saldo na mesma transação do banco, sem ler o valor antes de somar. Não há rotina
  que recalcule o saldo a partir das transações.
- O lançamento com data depois de hoje, no fuso do perfil, nasce pendente. Enquanto pendente, ele não entra no saldo. Um job
  efetiva de hora em hora o que venceu. A pendente que veio do banco o job não efetiva: quem a efetiva é o banco.
- A transferência liga duas contas diferentes e da mesma moeda, com um débito na origem e um crédito no destino. A data não
  pode passar de hoje.
- Apagar uma perna da transferência apaga as duas. Numa perna só se editam a nota e as tags; o resto é recusado com 409.
- A conta que ainda tem transação, ou recorrência não excluída (mesmo encerrada), não se exclui (409).
- Destes lançamentos, a trilha de auditoria guarda a ação, o id e nomes de campos, nunca valores nem textos.

## Recorrências e parcelas

### Parcelas

- O lançamento parcelado recebe o total e o divide em 2 a 48 transações mensais. A sobra da divisão vai na primeira parcela,
  e um total que deixaria parcela zerada é recusado.
- O dia sai sempre da primeira data: num mês mais curto a parcela cai no último dia, e a seguinte volta ao dia original.
- Cada parcela é uma transação própria. Editar ou excluir uma não muda as outras.
- O limite de data vale para a primeira parcela, que é a data enviada. As seguintes podem passar dele.

### Recorrências

- A recorrência é semanal, mensal ou anual. A primeira data vai de hoje a 5 anos depois.
- O cadastro não lança nada. Um job roda de hora em hora e cria a transação de cada data que já chegou, no fuso do perfil.
- Depois de uma parada, as datas perdidas são lançadas, até 60 por recorrência em cada rodada. O resto sai nas rodadas
  seguintes.
- Cada data é lançada uma vez só. A ocorrência excluída não volta.
- Editar ou excluir a recorrência não mexe no que já foi criado.
- A recorrência encerrada que volta a valer não lança o que ficou entre o fim antigo e hoje.

## Comprovantes

- Os arquivos ficam na pasta de `FINTRACK_ATTACHMENTS_DIR`, que no compose é o volume `attachments-data`. O caminho no disco
  é montado só com ids. O banco guarda nome, tipo, tamanho, datas e o resumo SHA-256, que o download não confere.
- O comprovante tem até 10 MiB, e cada transação guarda até 5.
- Só entram PDF, PNG e JPEG, reconhecidos pelos bytes (começo e fim). O `Content-Type` e a extensão enviados não contam.
- **Não há antivírus:** o arquivo baixado é o que a pessoa enviou.
- **O volume não tem cópia de segurança.** Se ele se perder, os arquivos se perdem.
- O nome enviado só serve para exibir: é limpo de caminho, controles e inversores de direção, e nunca vira caminho no disco.
- Só o dono baixa o arquivo; para outra pessoa a resposta é 404. O download sai como anexo
  (`Content-Disposition: attachment`).
- Apagar o comprovante remove o arquivo. Se a remoção falhar, o arquivo fica no disco, com registro no log.
- Os comprovantes de uma transação excluída deixam de ser acessíveis e ficam guardados até o expurgo da conta.
- O nome do arquivo e o conteúdo não vão para o log nem para a trilha.

## LGPD e retenção

### Consentimentos

- `TERMS` e `DATA_PROCESSING` são obrigatórios no cadastro e não podem ser revogados: para retirá-los, exclui-se a conta.
- `BANK_SHARING` é opcional e pode ser concedido e revogado.
- Cada consentimento grava a versão da política (`FINTRACK_CONSENT_POLICY_VERSION`). O histórico fica enquanto a conta existir.

### Exportação dos dados

- O pedido exige a senha atual. Um job que roda a cada minuto monta o JSON.
- O JSON traz o cadastro, os registros do usuário nas demais tabelas e a trilha de auditoria dele. Entre eles estão as
  contas, as transações, as categorias que a pessoa criou, as regras de categoria, as tags, as recorrências e os
  comprovantes.
- Vai também o que foi excluído e ainda está guardado.
- Dos comprovantes vão os dados, como nome, tipo, tamanho e datas, sem os arquivos.
- Hashes, senhas, tokens e outros campos sensíveis não saem.
- O arquivo pronto tem prazo (ver a tabela). Uma exportação nova apaga a anterior.
- Só o dono o lê.

### Exclusão da conta

- O pedido exige a senha atual. O acesso cai na hora e as exportações são apagadas.
- Depois da carência, um job que roda de hora em hora apaga os dados da conta. Entre eles, também os já excluídos, estão as
  contas, as transações, as categorias, as regras, as tags, as recorrências e os comprovantes.
- O expurgo apaga os arquivos dos comprovantes depois de apagar as linhas no banco. Um arquivo que falha não segura os
  outros.
- Uma varredura, de hora em hora, tenta de novo o que sobrou no disco. Ela cobre também a queda da aplicação entre as duas
  etapas.
- A varredura só apaga pasta de conta expurgada: com o expurgo registrado na trilha e sem o usuário no banco. Cada rodada
  apaga até 100 pastas.
- O arquivo que o disco não deixa sair fica, com registro no log.
- A trilha de auditoria fica. Ela identifica a conta pelo UUID e o IP por um HMAC.
- Não há rota para desistir da exclusão.
- O único administrador ativo não pode se excluir enquanto houver outros usuários (409).

### O que mais é apagado

De hora em hora, um job apaga as revogações de access token vencidas, as sessões inteiramente vencidas e os links de
redefinição vencidos.

### Trilha de auditoria

- No compose, a aplicação conecta ao banco com um papel próprio (`fintrack_app`), que só acrescenta e lê a trilha: não a
  altera nem a apaga. O papel é criado pelos scripts de `docker/postgres/`.
- As migrations, na partida, usam o papel dono do banco.
- O IP é gravado como HMAC, com a chave de `FINTRACK_AUDIT_IP_HMAC_KEY`.
- A retenção decidida é de 5 anos. **Ainda não há job que apague a trilha.**
- Backup e restauração ainda não fazem parte do projeto. A exclusão não alcança cópias feitas por fora.

## Tempos e limites

| item | valor |
|---|---|
| Access token | 15 min |
| Refresh token | 14 dias |
| Teto da sessão | 30 dias |
| Link de redefinição de senha | 30 min |
| Exportação dos dados | 7 dias |
| Carência da exclusão | 30 dias |
| Falhas de senha até o bloqueio | 5 |
| Primeiro bloqueio | 1 min |
| Bloqueio máximo | 15 min |
| Memória das falhas | 24 h |
| Logins por IP por minuto | 30 |
| Cadastros por IP por hora | 10 |
| Pedidos de redefinição por IP por hora | 10 |
| Pedidos de redefinição por e-mail por hora | 3 |
| Tamanho da senha nova | 12 a 128 caracteres |
| Tamanho do comprovante | 10 MiB |
| Comprovantes por transação | 5 |
| Nome do arquivo do comprovante | 255 caracteres |
| Parcelas por lançamento | 2 a 48 |
| Data mais distante de um lançamento | 5 anos depois de hoje |
| Ocorrências por recorrência em cada rodada | 60 |
| Tags por transação | 10 |
| Tamanho da tag | 1 a 40 caracteres |
| Mínimo do padrão de regra de categoria | 3 caracteres |

Cada refresh renova o prazo do refresh token, mas a sessão não passa do teto contado desde o login.

## Entrada e respostas

### Entrada

- Os erros da API saem como `ProblemDetail` (`application/problem+json`). A lista dos valores de `type` está no
  [ADR-0004](adr/0004-catalogo-de-codigos-de-erro-do-problemdetail.md).
- Campo desconhecido no corpo é 400.
- Texto com o caractere U+0000 ou com um surrogate solto é 400.
- O nome de exibição não aceita quebra de linha nem caracteres que invertem a direção da escrita, no cadastro e na edição do
  perfil.
- Numa rota que responde com corpo, um `Accept` que ela não sabe atender é recusado com 406 **antes** de qualquer efeito:
  nada é criado, gravado, enviado nem contado. Rotas que respondem sem corpo atendem qualquer `Accept`.
- Upload (`multipart`) só é aceito no envio de comprovante (`POST /api/v1/transactions/{id}/attachments`), e o corpo só é
  lido depois da autenticação. Numa outra rota que leia parâmetro, um multipart quebrado é 400.

### Cabeçalhos e exposição

- A cadeia de segurança põe nas respostas `Cache-Control` com `no-store` e `Referrer-Policy: no-referrer`.
- No perfil `prod`, as respostas a pedidos por HTTPS levam também o HSTS.
- CORS fechado por padrão. Só as origens exatas listadas em `FINTRACK_CORS_ALLOWED_ORIGINS` são liberadas.
- No compose, as portas são publicadas só em `127.0.0.1`. Ver o [README](../README.md) antes de abrir alguma.
- O Actuator fica só na porta de gestão.
- No perfil `prod` o Swagger e o contrato OpenAPI não são servidos.

## Riscos declarados

São escolhas conhecidas e aceitas.

- **O cadastro revela se um e-mail existe.** Com o cadastro aberto, um e-mail já usado responde 409. O limite por IP freia a
  varredura. A alternativa exigiria confirmar o e-mail antes do primeiro login.
- **Terceiros podem atrapalhar o dono de um e-mail.** Quem sabe o endereço pode provocar o bloqueio do login dele e gastar os
  pedidos de redefinição.
- **Access token vale até expirar.** Trocar ou redefinir a senha encerra as sessões, mas um access token já emitido segue
  válido até o fim do prazo.
- **O cadastro pode reabrir.** No modo `FIRST_USER_ONLY`, se o único usuário excluir a conta, o cadastro volta a aceitar uma
  conta depois da carência, e ela vira administradora.
