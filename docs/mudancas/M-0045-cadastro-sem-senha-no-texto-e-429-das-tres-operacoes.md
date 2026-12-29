---
id: M-0045
titulo: Tirar a senha do toString do cadastro e dizer no 429 que a contagem é das três operações
origem: pedido do Arthur em 2026-12-29 (dois itens do TODO.md, achados no confronto da M-0034)
status: expectativa
expectativa_commit:
arquivos:
  - backend/src/main/java/com/fintrack/auth/api/CadastroRequest.java
  - backend/src/main/resources/messages.properties
  - backend/src/main/resources/messages_pt_BR.properties
  - docs/artifacts/api.yml
fora_do_escopo:
  - a chave e a contagem do bloqueio (`troca-de-senha:<usuario>`), o teto, o `Retry-After` e o `detail` do 429
  - os outros records, que já escondem o segredo (a varredura só acusou o `CadastroRequest`)
  - "`NovoRefreshToken` sem `toString` próprio: o `hash` é `byte[]` e o texto gerado mostra só a referência do vetor"
  - os 429 de login, cadastro e esqueci a senha, que têm contagem própria
testes:
  - backend/src/test/java/com/fintrack/auth/api/PedidosSemSegredoNoTextoTest.java
  - backend/src/test/java/com/fintrack/contract/ContratoPublicadoTest.java
artefatos:
  - docs/artifacts/api.yml
regras: []
---

## O quê
O `CadastroRequest` virado texto não traz senha, e-mail nem nome; e o contrato diz, no 429 das três rotas que pedem a senha
atual, que a contagem de erros é uma só para a troca de senha, a exclusão da conta e o pedido de exportação.

## Por quê
- `auth/api/CadastroRequest.java:17` usa o `toString()` gerado, que escreve a senha. É o único pedido com senha assim.
- `openapi.troca.429` diz que «só a troca de senha fica bloqueada», mas `ChangeOwnPasswordService`,
  `DeleteOwnAccountService` e `RequestOwnDataExportService` contam na mesma chave. As outras duas descrições dizem que a
  contagem é a da troca, sem citar uma à outra.

## Como
- `CadastroRequest.toString()` devolve `CadastroRequest[]`, como `LoginRequest` e `ResetPasswordRequest`.
- As três chaves (`openapi.troca.429`, `openapi.exclusao.429`, `openapi.exportacao.pedir.429`), nos dois bundles, recebem o
  mesmo texto, por exemplo: «Muitos erros na senha atual; a contagem é uma só para a troca de senha, a exclusão da conta e
  o pedido de exportação, e o login não fica bloqueado.» O `api.yml` é regenerado por `task api:export`.
- O teste exige os trechos «troca de senha», «exclusão da conta», «pedido de exportação» e «login não».

## Decisões
**Gate de 2026-12-29:** seguiram as recomendadas, sob a autorização geral do Arthur.

1. Texto do `CadastroRequest`: **`CadastroRequest[]`** → esconder só a senha (e-mail e nome continuariam indo a log).
2. Como não esquecer um record novo: **varrer por reflexão os records de `com.fintrack` cujo componente de texto, `char[]`
   ou `byte[]` tem nome de segredo, com duas exceções escritas (`LoginResponse.tokenType`, `Campo.chave`)** → só a lista
   explícita. Hoje a varredura não tem falso positivo além das duas.
3. Descrições do 429: **o mesmo texto nas três rotas** → corrigir só a da troca, que é a única errada.

## Limites declarados
- A varredura decide pelo nome do componente: um segredo chamado `body`, `value` ou `data` passa. O `Email.body` tem teste próprio; o
  `DataExportResponse.data` já fica fora do `toString`, mas sem teste que o segure. Classe que não é record não ganha `toString` com campos e não é varrida.
- O hook de segredos recusa código que concatene a senha em texto. Mutante dessa forma não se aplica no confronto; apagar o
  `toString()` novo é equivalente e é o que se usa.
- `toString()` do `CadastroRequest` está em `auth`, alcançado pelo `task mutation:diff`; os textos dos bundles não.

## Varredura (antes do gate)
- Records de `backend/src/main/java` (`grep -rnE "record \w+"`): os que levam segredo em texto já têm `toString` próprio,
  menos o `CadastroRequest`.
- `git grep -i "só a troca"` e `git grep CadastroRequest` fora de `src/main/java`: o texto antigo está só nos dois bundles e
  no `api.yml`; nenhum teste compara o texto antigo nem o `toString` antigo.
- Sem implementação de referência: o vermelho mostra o risco inteiro.

## Pronto quando
- [ ] `PedidosSemSegredoNoTextoTest.deve_dizer_so_o_tipo_no_corpo_do_cadastro` passa (vermelho antes)
      · mata: o `toString` gerado; texto com e-mail ou nome
- [ ] `PedidosSemSegredoNoTextoTest.nao_deve_imprimir_segredo_em_nenhum_record_da_aplicacao` passa (vermelho antes)
      · mata: apagar o `toString` de um record com segredo em texto
- [ ] `ContratoPublicadoTest.deve_dizer_em_todo_429_da_senha_atual_que_a_contagem_e_das_tres_operacoes` passa (vermelho
      antes) · mata: o texto antigo da troca; corrigir só o `api.yml` ou só um bundle
- [ ] `docs/artifacts/api.yml` no mesmo commit, com o `OpenApiSnapshotIT` verde

## Confronto
_Preenchido pelo `qa-tester` depois do diff. Nunca por quem implementou._
