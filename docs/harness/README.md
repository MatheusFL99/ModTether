# Harness Codex — MC-Mod-Downloader

Abra a raiz **MC-Mod-Downloader** em uma nova sessão do Codex no VS Code e envie:

```
$coordenar <sua demanda>
```

O chat principal atua como Coordenador de Engenharia. Os sete especialistas usam apenas o contexto deste projeto. A [skill de coordenação](../../.agents/skills/coordenar/SKILL.md) define roteamento e Git. Todos seguem a regra de documentação do [AGENTS.md](../../AGENTS.md) e começam pelo [índice do projeto](../README.md).

## Smoke test do harness (somente leitura)

```
$coordenar Delegue a qa_validacao uma proposta de testes para validação de um download de mod
e a revisor_independente uma leitura independente das regras do harness e dos riscos de
compatibilidade. Rode em paralelo, somente leitura, sem editar arquivos ou chamar serviços
externos. Aguarde e consolide os resultados, identificando os perfis que realmente rodaram
e quais verificações continuam pendentes.
```

Aceite: sessão na raiz correta, ambos os perfis iniciados pelo nome, evidências consolidadas pelo Coordenador e nenhum arquivo alterado. Se algum perfil ou modelo não estiver disponível, sinalize sem substituição silenciosa. Para validar o produto, consulte o [projeto do mod](../../mod/README.md).

Git iniciado localmente na branch `main`. Confira a branch atual com `git status --short --branch`. Antes do primeiro commit não há base remota para PR. Commit, push, criação de remoto e publicação não foram autorizados neste bootstrap.
