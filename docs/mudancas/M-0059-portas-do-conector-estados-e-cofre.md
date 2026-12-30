---
id: M-0059
titulo: Fixar as portas do conector bancário, os estados da conexão e o cofre de credenciais
origem: docs/fases/fase-3.md, seção «M-0059», com as decisões D2 e D3 (aprovadas pelo Arthur em 2026-12-30)
status: fechada
# expectativa_commit: o hash do commit `test(...)`, preenchido ao commitar a expectativa.
expectativa_commit: 060b1ab
ultimo_commit: 7fa166a
arquivos:
  - backend/src/main/java/com/fintrack/integrations/domain/**
  - backend/src/main/java/com/fintrack/integrations/infrastructure/crypto/**
  - backend/src/main/resources/application.yml   # só o bloco `fintrack.integrations.crypto`
  - backend/pom.xml                              # só `targetClasses` e `excludedClasses` do PIT
  - Taskfile.yml                                 # só o filtro de pacotes do `mutation:diff`
  - README.md                                    # só a linha do `task mutation`, que passa a descrever alcance antigo
fora_do_escopo:
  - "Migration, rota, `api.yml`, `messages*.properties`: a ficha não tem nenhum. A V17 é da M-0064"
  - "Adaptadores, `aggregator.http`, escolha do provedor e a recusa de partir com provedor escolhido e sem chave: M-0060"
  - "`docker-compose.yml` e `.env.example` (as duas variáveis do cofre): M-0063. Sem elas, a aplicação sobe sem cofre"
  - "`StatementParser`: M-0062"
  - "JaCoCo no `pom.xml`: a lista crítica não muda (D3)"
  - "`docs/security.md` e `docs/integrations.md`: M-0074; `docs/adr/**`: do `tech-lead`"
testes:
  # vermelhos
  - backend/src/test/java/com/fintrack/integrations/domain/ConnectionStatusTest.java
  - backend/src/test/java/com/fintrack/integrations/domain/ProviderIdTest.java
  - backend/src/test/java/com/fintrack/integrations/domain/port/PortasDoConectorTest.java
  - backend/src/test/java/com/fintrack/integrations/domain/port/TiposSemSegredoNoTextoTest.java
  - backend/src/test/java/com/fintrack/integrations/infrastructure/crypto/ChavesDeCifra.java
  - backend/src/test/java/com/fintrack/integrations/infrastructure/crypto/CredentialCipherTest.java
  - backend/src/test/java/com/fintrack/integrations/infrastructure/crypto/CredentialCipherPropriedadeTest.java
  - backend/src/test/java/com/fintrack/integrations/infrastructure/crypto/CredentialCipherConfigTest.java
  - backend/src/test/java/com/fintrack/build/PitAlcanceTest.java
  - backend/src/test/java/com/fintrack/architecture/ArchitectureRulesTest.java
  - backend/src/test/java/com/fintrack/architecture/FintrackArchRules.java
  # passam desde a expectativa: provam a R14 nas amostras, e a varredura de segredo aprende a montar o `Handoff`
  - backend/src/test/java/com/fintrack/architecture/FintrackArchRulesTest.java
  - backend/src/test/java/exemplo/plantadas/integrations/application/UsaAdaptadorDeFora.java
  - backend/src/test/java/exemplo/plantadas/integrations/domain/port/PortaComHttp.java
  - backend/src/test/java/exemplo/plantadas/integrations/infrastructure/aggregator/alfa/AdaptadorAlvo.java
  - backend/src/test/java/exemplo/plantadas/integrations/infrastructure/aggregator/alfa/AdaptadorLimpo.java
  - backend/src/test/java/exemplo/plantadas/integrations/infrastructure/aggregator/alfa/AdaptadorUsaOutroModulo.java
  - backend/src/test/java/exemplo/plantadas/integrations/infrastructure/aggregator/beta/AdaptadorBetaUsaAlfa.java
  - backend/src/test/java/exemplo/plantadas/integrations/infrastructure/aggregator/http/ClienteHttpComum.java
  - backend/src/test/java/com/fintrack/auth/api/PedidosSemSegredoNoTextoTest.java
artefatos:
  - README.md
regras: [7]
---

## O quê
O módulo `integrations` nasce com as portas do conector e os tipos delas em Java puro, a máquina de estados da conexão e o cofre
AES-256-GCM da credencial, sem rede, banco nem rota; o PIT passa a medir o módulo inteiro.

## Por quê
A porta é o que fica caro de mudar na troca do agregador (Fase 3, seções 3 e 4, «M-0059»), e a credencial de conexão não pode
ser gravada em claro (ADR-0001, seção 5). Hoje não há nenhuma classe do módulo, nenhum AES no projeto, e o PIT só mira
`integrations.domain` (`backend/pom.xml`, `targetClasses`).

## Como
- **`domain`:** `ConnectionStatus` com `boolean changesTo(destino)`: `true` na transição do diagrama (as 11, com as quatro da nota
  de 2026-12-30), `false` no próprio estado, `IllegalStateException` com os dois nomes no resto. `ProviderId(value)`,
  `^[a-z][a-z0-9-]{1,30}$`, sem converter caixa.
- **`domain.port`:** os tipos da seção 3.1, como os testes os declaram. `ConnectionState(status, consentExpiresAt)`;
  `VerifiedWebhook(eventId, type, providerRef, occurredAt)`; `WebhookHeaders.all(nome)`, sem caixa e com todas as repetições;
  `Cursor(value)`; `TransactionPage(items, next, skipped)`, `next` nulo na última; `BankConnectorException` selada com os quatro
  erros, nenhum com construtor que receba causa; `InvalidSignatureException` fora dela. `credential`, `token`, `url` e os
  cabeçalhos não aparecem no `toString`; nem valor, saldo, descrição, estabelecimento, nome e últimos 4 em
  `ExternalTransaction`, `ExternalAccount` e no que os contém (id externo, tipo, estado e moeda podem aparecer). Os `record`s recusam só o que os testes pedem: eles são montados com nulo pela
  varredura de segredo.
- **Porta a mais que a 3.1:** `CredentialCipher` (`encrypt(connectionId, credencial)`, `decrypt(connectionId, cifrado)`),
  `EncryptedCredential(kid, data)` e `UnreadableCredentialException`. A aplicação da M-0064 não pode importar `infrastructure`
  (R2). O componente chama-se `kid`, que não é segredo, e vai para `credentials_key_id`.
- **`infrastructure.crypto`:** `AesGcmCredentialCipher(String keys, String activeKid)`.
  - `FINTRACK_CRYPTO_KEYS` = `kid:base64,kid:base64`; `kid` em `^[A-Za-z0-9_-]{1,32}$`; chave de 32 bytes. Recusados: `kid`
    repetido, a mesma chave em dois `kid`, ativo ausente. `IllegalArgumentException` com o nome da variável, nunca o valor.
  - Gravado: `0x01 ‖ nonce(12) ‖ cifrado+etiqueta(16)`. Dado autenticado: `0x01 ‖ kid ‖ 0x00 ‖ 16 bytes do id da conexão`.
    Nonce de `SecureRandom` a cada gravação.
  - `CredentialCipherConfig`: as duas variáveis vazias, não há cofre; alguma preenchida, o cofre nasce ou a partida falha.
- Literal de texto em `src/main` sem acento (`SemMensagemSoltaTest`), inclusive nas mensagens de configuração do cofre.
- **`ArchitectureRulesTest`:** `integrations` saiu de `NAO_NASCIDOS`, e a R14 (seção 3.2) já está nos testes.
- **PIT:** **acrescentar** `com.fintrack.integrations.*` ao `targetClasses` (a linha de `integrations.domain.*` fica, que o
  `PomGatesTest` a cobra), `integrations.*Jdbc*` e `integrations.*Config*` ao `excludedClasses`, e trocar `integrations\.domain`
  por `integrations` no `mutation:diff`. A M-0061 mexe nas mesmas listas: quem entrar depois junta as duas.

- O SpotBugs cobra cópia defensiva em `EncryptedCredential.data` e no mapa de `WebhookHeaders` (`EI_EXPOSE_REP`).

**Referência de implementação:** houve, num clone descartado, por ser criptografia. Com ela e os tipos mínimos para compilar, o
`task test` deu 2658 de 2659; a falha era um literal acentuado da própria referência, e a classe passou depois de corrigido.

## Decisões para o gate
| # | Decisão | Recomendada (é a que os testes fixam) | Alternativa |
|---|---|---|---|
| 1 | `EXPIRED` com o provedor trocado (fase, seção 8) | fica `EXPIRED`, só com o motivo `PROVIDER_DISABLED`; o diagrama não ganha `EXPIRED` → `ERROR` | nova transição, por nota no ADR |
| 2 | `PENDING` que o provedor diz vencida (fase, seção 8) | vai a `ERROR` | nova transição `PENDING` → `EXPIRED`, por nota no ADR |
| 3 | `ERROR` → `EXPIRED` quando é o provedor que diz que venceu | sim, é o mesmo fato; a nota fala em «prazo vencido», e não muda o teste | só pelo relógio |
| 4 | Repetir o estado atual | `false`, sem exceção, inclusive em `REVOKED`: revogar duas vezes é sucesso, e não há evento repetido | exceção |
| 5 | Partida e chaves | sem as duas variáveis, sobe sem cofre; com alguma, têm de valer, com ou sem agregador | exigir sempre: o `task up` e o CI param até a M-0063 |
| 6 | Forma de `FINTRACK_CRYPTO_KEYS` | `kid:base64` separados por vírgula | JSON, ou uma variável por `kid` |
| 7 | A mesma chave com dois `kid` | recusada: é rotação que não trocou nada | aceita |
| 8 | Porta `CredentialCipher`, fora da 3.1 | entra em `domain.port` | a aplicação dependeria da infraestrutura, o que a R2 proíbe |
| 9 | Causa nos quatro erros | sem construtor com `Throwable`: a causa traz trecho de corpo | com causa, e a máscara de log como única defesa |

**Gate de 2026-12-30:** seguiram as recomendadas, sob a autorização geral do Arthur.

## Pronto quando
- [x] os testes de `testes:` passam (vermelhos em `expectativa_commit`, salvo os marcados)
- [x] `task test` e `task lint` verdes
- [x] `task mutation:diff` mede `integrations` e passa dos 70%
- [x] `README.md` diz que o `task mutation` mede `integrations`

### Vermelho
`task test:filtro` com os testes novos: a compilação dos testes falha, porque `com.fintrack.integrations` não existe (`cannot find
symbol` e `package ... does not exist`). Sem eles, para o resto poder compilar, 8 falhas em 98:

```
ArchitectureRulesTest.deve_isentar_do_vazio_exatamente_os_modulos_sem_nenhuma_classe
ArchitectureRulesTest.deve_limitar_o_acesso_entre_modulos_...  R4: integrations ... failed to check any classes
ArchitectureRulesTest.deve_manter_o_adaptador_do_agregador_isolado_...  R14b ... failed to check any classes
PitAlcanceTest: deve_mirar (integrations), deve_excluir (SyncStoreJdbc e CredentialCipherConfig), deve_medir (AesGcmCredentialCipher)
FintrackArchRulesTest.deve_acusar_r14_...  (defeito da própria amostra, corrigido antes do commit: hoje passa)
```

A R14 sobre o código de produção passará a ter o que olhar só com os adaptadores da M-0060; até lá, quem a prova são as
amostras.

### Varredura do raio
| Comando (na raiz) | Achou |
|---|---|
| `grep -rn "integrations"` em `backend/src/main`, `pom.xml`, `Taskfile.yml`, `.github` | só `pom.xml` (`targetClasses`) e `Taskfile.yml` (`mutation:diff`), os dois em `arquivos:` |
| `grep -rn "integrations\.domain\|NAO_NASCIDOS\|CredentialCipher\|ConnectionStatus\|BankConnector\|FINTRACK_CRYPTO"` em testes, docs, compose, `.env.example` | `FintrackArchRules`, `ArchitectureRulesTest` e `PitAlcanceTest` (em `testes:`); `PomGatesTest` (cobra `integrations.domain`, fica como está); `archunit.properties` (só comentário) |
| `grep -rn "PIT\|mutation" README.md` | a linha do `task mutation` (em `arquivos:`) |
| Varreduras que alcançam classe nova | `PedidosSemSegredoNoTextoTest` monta todo `record` com nome de segredo, com nulo no resto, e quebrava no `Handoff`: ajustado |

Nenhum texto antigo muda: não há mensagem, código de erro nem log que deixe de existir.

## Confronto
_Preenchido pelo `qa-tester` depois do diff. Nunca por quem implementou._

### Confronto, 2026-12-30 (`060b1ab`..`7fa166a`): **CONFORME**

**Conferido**
- Diff dentro de `arquivos:`, sem teste alterado; `application.yml` só ganhou o bloco do cofre, e o PIT só ganhou alvos.
- Portas contra a seção 3.1 (com a D2) e `docs/integrations.md`: cabem as seis operações, a página com itens pulados, a espera do
  429, o cabeçalho repetido, o corpo cru e a referência e a credencial ausentes. Estados: os 25 pares, com as quatro transições novas.
- Partida no contexto real, por sonda descartada (perfis `test` e `openapi`): sem as variáveis, ou em branco, sobe sem cofre; par
  válido publica o cofre, inclusive base64 sem preenchimento; quebra de linha ou espaço no valor, variante de URL e só uma das duas
  derrubam a partida, com o nome da variável e sem o valor.
- Antes dos mutantes, classes novas e afetadas, com os casos novos e a sonda: 190 de 190 (`task test:filtro`).

**Testes acrescentados (verdes):** cofre com várias threads; cifrado de `kid` retirado não abre sob a ativa; cada byte do nonce
varia; recusa sem causa; argumento nulo sem segredo no erro; cabeçalho em duas grafias. Antes deles, nenhum caso mirava `Cipher`
em campo, o recuo para a chave ativa, o nonce só em parte sorteado, a causa do decodificador nem a grafia dupla.

**Mutantes (um de cada vez, em clone, com `sha256sum` conferido):**

| Mutante | Quem matou (`*Test`) |
|---|---|
| `Cipher` guardado em campo | só o caso novo das threads |
| `kid` desconhecido lido com a chave ativa | `CredentialCipherTest`, com o caso novo do `kid` retirado |
| id da conexão fora do dado autenticado | `CredentialCipherTest` |
| `kid` fora do dado autenticado | `CredentialCipherTest` |
| só metade do nonce sorteada | só a asserção nova, byte a byte |
| causa do decodificador na recusa | só o `hasNoCause` novo |
| cabeçalho em outra grafia sobrescreve o anterior | só a asserção nova |
| cofre só com as duas variáveis preenchidas (`\|\|` por `&&`) | `CredentialCipherConfigTest` |
| `EXPIRED` → `ERROR` no diagrama | `ConnectionStatusTest` |
| `lookingAt` no lugar de `matches` em `ProviderId` | `ProviderIdTest` |
| final da conta no `toString` | `TiposSemSegredoNoTextoTest` |
| porta que devolve `HttpClient` (sonda da R14b em produção) | `ArchitectureRulesTest`, R14 |

Nenhum sobreviveu aos testes como ficaram.

**Declarados `mata:` não aplicados à mão:** os demais, mecânicos; ficam para o `mutation:diff`, que não vê
`CredentialCipherConfig` (excluída do PIT).

**Lacunas, nenhuma contra a ficha**
- A partida real com o cofre não tem caso na suíte: `CredentialCipherConfigTest` usa `ApplicationContextRunner`.
- Valor com quebra de linha no fim falha a partida dizendo «fora de base64» (ou `kid` ativo sem chave): falha fechada, mensagem
  pouco clara. Para a M-0063 e o guia.
- `Handoff` aceita `type` nulo: o adaptador da M-0060 tem de recusar tipo desconhecido antes. `ProviderUnavailableException` aceita
  espera negativa, também do adaptador.
- Os erros da porta não têm construtor com causa, mas `initCause` e `addSuppressed` seguem possíveis: a suíte de contrato da
  M-0060 deve cobrar `getCause()` nulo.
- M-0064: sem as chaves não há bean `CredentialCipher`; o serviço que o exigir derruba a aplicação que hoje sobe sem ele.
- Rotação (M-0069): a porta não diz qual é o `kid` ativo, que o job precisa para escolher as linhas a regravar.
- `EncryptedCredential.equals` compara a referência do vetor; a cópia defensiva só é cobrada pelo SpotBugs.

**Suíte completa, loop principal, com os casos do confronto:** `cover` 2664 + 978, `lint` e `api:check` verdes; `mutation:diff` 59 de 60 (98%).
