# ModTether (MC Mod Downloader)

O mod permite identificar e baixar as versões exigidas por um servidor, preservando os mods pessoais. O jogador também pode gerenciar a instância pelo menu do Minecraft.

A partir de 0.1.0-beta.1, o nome público é **ModTether**. O mod ID e os caminhos de configuração continuam os mesmos. Consulte o [README](../README.md), [changelog](../CHANGELOG.md) e [fluxo de releases](../CONTRIBUTING.md).

## Início de cada tarefa

Leia as [instruções do repositório](../AGENTS.md), confira a etapa atual no [roteiro](roteiro.md) e leia a última entrega no [histórico](historico.md). Em seguida, consulte os documentos da área afetada.

| Documento | Quando consultar e atualizar |
| --- | --- |
| [Requisitos e fluxo do jogador](requisitos.md) | Escopo, comportamento da conexão, interface e critérios de aceite |
| [Contexto técnico](harness/mc-mod-downloader.md) | Arquitetura, decisões, provedores, riscos, versões e comandos reproduzíveis |
| [Plano de validação](validacao.md) | Planejamento de mudanças, implementação, revisão e testes |
| [Roteiro](roteiro.md) | Ordem das entregas, dependências, estado e próximo passo |
| [Projeto do mod](../mod/README.md) | Build, testes unitários e inicialização isolada do cliente e do servidor dedicado |
| [Perfis e plataformas da Fase 6](fase-6.md) | Preferências, alternância, transferência, migração, módulos Gradle, matriz NeoForge e Fabric, homologações locais do 26.1.2 e do Fabric 1.21.1 |
| [Múltiplas fontes da Fase 5](fase-5.md) | Integração do CurseForge oculta, duplicatas e validação V14 pendente |
| [Gerenciador da Fase 4](fase-4.md) | Catálogo, gestão local, dependências, atualizações, fila de projetos, histórico, sincronização pela lista de servidores e reprodução de V13 |
| [Instalação da Fase 3](fase-3.md) | Modrinth, consentimento, troca após a saída, recuperação e evidências V01–V12 |
| [Diagnóstico da Fase 2](fase-2.md) | Manifesto, critérios V01–V06, reprodução da consulta real e controles em loopback |
| [Resultados da Fase 0](fase-0.md) | Evidências da conexão, pesquisa no Prism e limites da prova com Create |
| [Reprodução da prova](../poc/README.md) | Ambiente isolado, build, testes e comparação de logs |
| [Histórico](historico.md) | Trabalho realizado, evidências, limitações e continuidade |
| [Coordenação dos agentes](harness/README.md) | Delegação e verificação do fluxo de trabalho |

## Como manter o contexto

- Mantenha o comportamento esperado nos requisitos e as escolhas de implementação no contexto técnico. Vincule cada entrega aos identificadores do roteiro e da validação quando aplicáveis.
- Registre propostas como propostas. Ao decidir, indique data, motivo, evidência e impacto. Ao substituir uma decisão, preserve a justificativa anterior no histórico.
- Atualize os documentos no mesmo trabalho que mudou o projeto. Ao adicionar um documento, inclua o link neste índice. Registre os resultados no histórico com a entrada mais recente primeiro.
- Em análises somente de leitura, entregue o registro na resposta. Em trabalhos coordenados, o coordenador consolida os relatos dos especialistas em uma única entrada.
