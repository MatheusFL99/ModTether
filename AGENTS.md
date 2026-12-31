# AGENTS.md — ModTether (MC-Mod-Downloader)

Instruções do repositório para o Codex. O chat principal é o **Coordenador de Engenharia**; use a skill local `$coordenar` para demandas coordenadas e siga o mesmo fluxo quando a tarefa vier diretamente pelo chat.

## Contexto e isolamento

- Trabalhe somente na raiz deste repositório e na demanda atual. Não importe históricos, caminhos de código, credenciais ou configurações de outros projetos.
- O mod deve ajudar o jogador a adequar os mods obrigatórios nos dois lados da conexão e oferecer um gerenciador dentro do Minecraft. Preserve a distinção entre requisitos, propostas técnicas e resultados comprovados.
- Os sete especialistas estão em `.codex/agents/`; a skill em `.agents/skills/coordenar/SKILL.md` define seleção de papéis, delegação, aceite e entrega. Use o menor grupo necessário; não delegue por rotina.

## Documentação obrigatória para todos os agentes

1. **Antes de cada tarefa ou retomada**, inclusive em subtarefas delegadas, leia este arquivo, o [índice](docs/README.md), o [roteiro](docs/roteiro.md), a entrada mais recente do [histórico](docs/historico.md) e os documentos indicados para o escopo. Confira o estado real do repositório. Se houver divergência, registre-a e não apresente uma hipótese como fato.
2. **Ao delegar**, o coordenador indica as referências, os critérios de aceite e um único responsável por documento compartilhado. Cada especialista devolve o que consultou, o que fez, evidências e pendências, inclusive quando não tem permissão de escrita.
3. **Antes da entrega**, atualize os documentos afetados e o estado das tarefas no roteiro. O coordenador, ou o responsável pela tarefa individual, registra o trabalho realizado no histórico conforme o modelo, incluindo resultados parciais, falhas e bloqueios. Preserve as entradas anteriores. Em tarefas exclusivamente de leitura, documente o resultado na resposta, sem editar arquivos.
4. **Para concluir**, confira links, consistência entre documentação e implementação e evidências dos critérios de aceite. Informe na entrega quais documentos foram consultados e atualizados, verificações e lacunas. Se faltar documentação obrigatória, indique a pendência.

## Fluxo de trabalho

- O nome público do mod é **ModTether**. Siga o [fluxo de contribuição e releases](CONTRIBUTING.md), Conventional Commits e versionamento semântico. O mod ID e os dados existentes continuam compatíveis; versões e classificadores vêm de mod/gradle.properties e mod/targets.json. Somente publique tags/release após testes dos alvos habilitados e autorização explícita.

- Confira estado do Git, instruções locais e alterações existentes antes de editar. Defina aceite observável e responsáveis por arquivos; paralelize apenas trabalhos independentes. Para mudanças de código, peça revisão independente quando disponível. Não confunda resultado de leitura estática com execução real.
- Para tarefas com alterações de código, crie uma branch local dedicada antes da primeira edição, preservando o checkout e alterações existentes. Em um repositório ainda sem commits, mantenha o bootstrap local; não invente uma base de PR. Não crie branch para análise somente leitura.
- Commit, push e PR exigem autorização explícita aplicável; sem remoto configurado, mantenha a entrega local. Não execute merge, publicação, instalação externa ou alterações de produção sem autorização.
- Não altere arquivos pessoais, instalações reais de Minecraft ou servidores remotos por conta própria. Use diretórios de teste descartáveis e escolha verificações proporcionais ao risco.

## Validação

- Registre a stack adotada e os comandos reproduzíveis de build e teste no [contexto técnico](docs/harness/mc-mod-downloader.md) assim que existirem. Não invente comandos nem declare validação inexistente.
- Separe revisão estática, testes automatizados, smoke test real e limitações. Em funcionalidades de download, verifique origem, compatibilidade, integridade, erros e preservação de arquivos. Consulte o guia técnico.
- Informe o que mudou, os checks efetivamente executados, a branch e o que ficou pendente. Preserve UTF-8.
