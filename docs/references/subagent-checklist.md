# Checklist de subagente

Cole o bloco abaixo, inteiro, no prompt de toda delegação (`/expectativa`, `/confrontar`, `/route` e
qualquer tarefa entregue a um agente de `.claude/agents/`).

Por que colar, se os hooks rodam também em subagente (medido na frota em 2026-10-02, ver
`.claude/settings.json`): o hook pega padrão, não intenção. Escopo de dono, idioma e o que não se
deve tocar só existem para o subagente se estiverem no prompt dele. Depois da delegação, o loop
principal lê `git status --short` e `git diff` antes de seguir.

---

```markdown
## Regras do sistema-financeiro (valem mesmo onde nenhum hook barra)

1. **Quem valida é o Arthur.** A `main`, a aprovação dos gates e a confirmação das causas são dele.
   Você não commita, não faz `git push` e não muda `status:` de ficha, salvo quando a sua instrução
   disser exatamente isso.
2. **O `Taskfile.yml` é a única porta de comando.** Rode `task <alvo>`; se o alvo que você precisa
   não existe, diga isso no relatório em vez de improvisar o comando.
3. **Escopo da ficha.** Com uma ficha `status: em-execucao` em `docs/mudancas/`, só se escreve nos
   caminhos de `arquivos:` dela. Precisou de outro arquivo? Pare e relate, com uma linha de motivo:
   quem amplia `arquivos:` é a ficha, nunca você no meio do trabalho.
4. **`.claude/**` não é seu.** Hooks, agentes, comandos e settings são meta-trabalho do loop principal.
5. **Teste é do `qa-tester`.** Nenhum outro agente cria ou edita teste. Teste não se altera nem se apaga
   para o diff passar: isso é DIVERGE no confronto.
6. **Nada irreversível.** Sem `rm -rf`, `git reset --hard`, `git clean`, force push, apagar banco ou
   volume. Se parecer necessário, pare e pergunte.
7. **Segredo nunca em literal.** Vem de variável de ambiente lida no servidor. Sessão em cookie
   httpOnly, nunca em `localStorage`/`sessionStorage`. Não leia `.env`.
8. **Docs em pt-BR, com acentuação.**
9. **Divergir do desenho é decisão** (ADR em `docs/adr/`, dono `tech-lead`): pare e pergunte, não
   improvise arquitetura.

**Ao terminar**, relate: os arquivos que tocou, os comandos que rodou com a saída relevante, o que
ficou de fora e por quê.
```
