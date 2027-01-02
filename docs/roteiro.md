# Roteiro de desenvolvimento

**Inventário automático (02/01/2027)** — [Identificação automática da versão](fase-4.md#identificação-automática-da-versão-em-02012027) concluída localmente: 196 referências, apenas uma exigência administrativa, duas instalações exatas de Tracks+ e duas entradas no mundo. Matriz dos quatro alvos: 992 aprovados, 27 ignorados. A beta.3 publicada não contém essas mudanças. A beta.4 foi autorizada para publicação e a matriz final passou localmente; pendem PR/CI, merge, tag e verificação da release. Sem deploy.

**Correção local após a preparação da beta.3** — [Create+ completo em servidor local](fase-4.md#create-completo-em-servidor-local) aprovado na recuperação, fila e aba Servidores. O JAR de teste mantém a versão da base. As duas instalações permitiram entrar no mundo após reiniciar. O servidor externo ficou fora do ensaio.

**Estado atual** — Create+ Beta 2 entrou no [mundo de laboratório](fase-3.md#create-em-servidor-dedicado-local) após instalar Deep Seas 3.4.8 e reiniciar pelo Prism. A [beta.3](releases/v0.1.0-beta.3.md) foi publicada em 01/01/2027 ([release](https://github.com/MatheusFL99/ModTether/releases/tag/v0.1.0-beta.3)). A matriz de preparação passou com 936 aprovações e 26 testes ignorados. O menu passou em cinco resoluções no Create+. A [CI da release](https://github.com/MatheusFL99/ModTether/actions/runs/53205332243) passou nos quatro alvos. As correções posteriores permanecem locais. **Desenvolvimento:** A [avaliação da F6.7](fase-6.md#resultado-e-decisão-da-f67) foi concluída. Forge ainda não está disponível. O próximo passo é a F6.8 com os quatro alvos atuais. [F6 em andamento](fase-6.md) com [homologação funcional local](fase-6.md#homologação-funcional-local) do Minecraft 26.1.2 com NeoForge 26.1.2.130 e Java 25. O [Fabric Loader 0.20.1](fase-6.md#homologação-funcional-do-fabric) passou pela homologação local em Minecraft 1.21.1. Os três alvos NeoForge continuam na regressão. Explorar usa apenas o Modrinth. A pedido do usuário, o CurseForge fica oculto e V14 permanece pendente, sem bloquear os perfis. Consulte o [histórico](historico.md).

Use os estados **Pendente**, **Em andamento**, **Bloqueada** e **Concluída**. Ao mudar o estado, atualize o resumo acima e vincule a evidência no [histórico](historico.md). As referências R e V apontam para [requisitos](requisitos.md) e [validação](validacao.md).

| Fase | Estado | Entrega e condição de conclusão |
| --- | --- | --- |
| F0 · Viabilidade | Concluída | [Experimento de R01–R02](fase-0.md) com Create ausente e classificação explícita. Implementação geral pendente em F2. |
| F1 · Fundação | Concluída | [Build, testes e inicialização isolada](../mod/README.md) dos dois lados, com núcleo compartilhado. [Evidências](historico.md). |
| F2 · Diagnóstico | Concluída | Manifesto, classificação por confirmação administrativa, exceções, comparação e tela de diferenças. [Cobertura de V01–V06 e limites](fase-2.md). |
| F3 · Instalação | Concluída | Modrinth, dependências, revisão e confirmação, integridade, troca após a saída, backup, recuperação e retorno ao servidor. [Evidências V01–V12 e limites](fase-3.md). |
| F4 · Gerenciador | Concluída | R05 com catálogo, instalados, atualizações, fila e servidores em português e inglês. [Evidências e limites de V13](fase-4.md). |
| F5 · Múltiplas fontes | Pendente | [Seleção e duplicatas](fase-5.md) preservadas. CurseForge oculto. Retomar V14 quando houver chave autorizada. |
| F6 · Expansão | Em andamento | [Perfis locais por servidor e matriz](fase-6.md) em Minecraft 1.21.1 e homologação local do 26.1.2 com JARs separados por alvo. |

O **MVP proposto** termina em F3 com o fluxo de conexão, correção e retorno ao servidor. O gerenciador completo continua no escopo em F4. A ordem representa dependências de entrega, sem autorizar publicação.

## F0 — Evidências necessárias

- [x] Reproduzir a rejeição em cliente e servidor reais e registrar versões e etapa da conexão.
- [x] Identificar Create 6.0.10 antes do login e comparar com o mesmo servidor sem anúncio.
- [x] Exercitar a exclusão de itens opcionais, exclusivos de um lado e inconclusivos por classificação explícita nos testes Java.
- [x] Analisar o Prism Launcher e verificar o arquivo oficial pelo SHA-512 e pela consulta reversa no Modrinth.
- [x] Avaliar bloqueio, troca e restauração com arquivos fictícios e registrar a estratégia no [contexto técnico](harness/mc-mod-downloader.md). Encerramento real verificado em F3.

Se a consulta não funcionar antes da rejeição, registrar o bloqueio e as alternativas avaliadas antes de escolher o protocolo definitivo.

## F1 — Fundação

- [x] Fixar a [stack](harness/mc-mod-downloader.md) e manter o projeto independente de `poc/`.
- [x] Separar os pontos de entrada físicos e compartilhar o inventário local em um JAR.
- [x] Executar o build e os testes automatizados e conferir o conteúdo do artefato.
- [x] Iniciar e encerrar servidor dedicado em loopback e cliente gráfico em instâncias descartáveis. [Procedimento](../mod/README.md).

## F2 — Diagnóstico

- [x] Publicar manifesto versionado no status preservando a descrição do servidor.
- [x] Publicar inventário de referência opcional e identificar versão/hash exatos de IDs ausentes após rejeição, sem criar exigências automáticas. [Evidências](fase-4.md#identificação-automática-da-versão-em-02012027).
- [x] Restringir exigências a confirmações bilaterais por versão com exceções administrativas e motivos locais.
- [x] Comparar no cliente ao entrar, distinguir ausência de extensão de falha e permitir cancelamento.
- [x] Mostrar ausência, atualização, reversão ou troca sem direção conhecida. Oferecer instruções manuais.
- [x] Verificar V01–V06 no escopo do diagnóstico e registrar os [níveis de evidência](fase-2.md). Repetir com instalação em F3.

## F3 — Instalação

- [x] Oferecer [recuperação após rejeição](fase-3.md#recuperação-após-rejeição) no NeoForge 1.21.1 e reinício opcional pelo Prism.
- [x] Validar recuperação com rejeição sintética no Create+ copiado, instalação exata, reabertura no Prism real e carregamento do Deep Seas após reiniciar.
- [x] Homologar [V01a/V12a no Create+](fase-3.md#create-em-servidor-dedicado-local) com rejeição real, cancelamento, instalação, reinício pelo Prism e manual, retorno ao menu e entrada no mundo em ambas as rodadas.

- [x] Consultar o Modrinth pelo SHA-512 do arquivo confirmado e revisar projetos, versões e dependências obrigatórias.
- [x] Separar a consulta do consentimento para download. Validar tamanho, hash, IDs internos, dependências embutidas e mods preservados.
- [x] Criar backups e aplicar depois de encerrar o jogo. Verificar recuperação, concorrência e restauração do lote.
- [x] Revalidar a versão carregada e oferecer o retorno ao servidor. Registrar a entrada real no mundo e a [cobertura de V01–V12](fase-3.md).

## F4 — Gerenciador

- [x] Corrigir a identificação do Create Tracks+, a revisão de adições com JARs sem associação direta e o aviso de ausências por servidor no NeoForge 1.21.1. [Verificação local](fase-4.md#regressão-do-create-tracks).

- [x] Reaplicar a divisão da linha quando o menu do NeoForge reposiciona o botão e restaura a largura original. [Regressão do menu](fase-4.md#regressão-do-menu-no-neoforge).
- [x] Validar coordenadas dos dois botões no Create+ copiado pelo Prism real antes e depois do redimensionamento.
- [x] Confirmar visualmente a abertura do gerenciador e o retorno ao menu após o reinício no pack de laboratório.
- [x] Corrigir a [sobreposição observada em 854 × 480](fase-4.md#verificação-no-create-em-01012027) e validar os cliques de Realms, Mods e Mod manager em cinco resoluções e após o retorno.
- [x] Abrir pelo menu principal, buscar no Modrinth com filtros da instância e escolher uma versão compatível.
- [x] Revisar um projeto e suas dependências, cancelar, repetir a revisão e acompanhar o arquivo em transferência.
- [x] Identificar o JAR instalado por hash, consultar versões por projeto e trocar com backup e reinício.
- [x] Disponibilizar consulta manual dos servidores salvos e separar esse caminho da entrada automática.
- [x] Ativar, desativar, remover e fixar versões em Instalados. Exercitar cancelamento, reinício, bloqueio por dependência e restauração do backup.
- [x] Ampliar Instalados com detalhes das dependências e visão consolidada das atualizações.
- [x] Manter fila com vários projetos escolhidos, histórico e nova tentativa por item.
- [x] Ampliar a visualização dos requisitos conhecidos e validar o fluxo completo da aba Servidores. Repetir V13 nos dois idiomas.

## F5 — Múltiplas fontes (integração preservada fora da interface normal)

- [x] Selecionar Modrinth ou CurseForge em Explorar e distinguir a origem na fila e na revisão.
- [x] Recusar duplicatas e conferir autorização, integridade e preservação dos arquivos em testes simulados.
- [x] Mostrar a página oficial para obtenção manual quando a distribuição automática estiver indisponível.
- [ ] Exercitar V14 com chave autorizada, projeto permitido e projeto restrito no CurseForge real. Conferir a instalação após reiniciar.

## F6 — Perfis de mods por servidor

- [x] Manter apenas Modrinth em Explorar, mesmo com chave do CurseForge configurada.
- [x] Criar e editar uma seleção local de IDs e versões para cada endereço e porta da lista de servidores.
- [x] Comparar o perfil com os mods ativos, revisar alterações, cancelar e excluir só o perfil.
- [x] Exercitar [V15](fase-6.md) em cliente de laboratório com reinício, isolamento por porta e preservação do JAR.
- [x] Alternar conjuntos locais com revisão de dependências, fixações, backups, preservação de mods pessoais e reinício. [V16](fase-6.md).
- [x] Exportar e importar perfis entre servidores com validação de plataforma, revisão e confirmação. [V17](fase-6.md#v17--transferência-de-perfis).
- [x] Avaliar versões e loaders e registrar a [matriz de compatibilidade](fase-6.md#matriz-de-compatibilidade).
- [x] F6.1 · Centralizar plataforma do build e separar inventário, metadados e filtros dos provedores.
- [x] F6.2 · Perfis e manifesto com plataforma explícita, migração confirmada e leitura do esquema 1.
- [x] F6.3 · [Módulos Gradle e matriz de testes](fase-6.md#f63--módulos-e-matriz-de-testes) com JAR por plataforma e validação local do alvo atual.
- [x] F6.4 · [Ensaiar NeoForge 21.1.268 em 1.21.1 mantendo a regressão no 21.1.269](fase-6.md#f64--dois-patches-do-neoforge).
- [x] F6.5 · [Avaliar e iniciar o porte para Minecraft 26.1.2 com NeoForge e Java 25](fase-6.md#f65--porte-inicial-para-2612).
- [x] F6.5 · [Homologar o 26 em launcher](fase-6.md#homologação-funcional-local) com entrada no mundo em servidor local offline, instalação e atualização pelo Modrinth e dez telas em pt-BR e en-US.
- [x] F6.6 · [Adicionar Fabric Loader 0.20.1 em 1.21.1](fase-6.md#f66--fabric-em-1211) com leitor, artefato remapeado, testes próprios e regressão dos três NeoForge.
- [x] F6.6 · [Homologar Fabric com Lithium](fase-6.md#homologação-funcional-do-fabric) pelo launcher, com instalação, atualização, backup, login local e dez telas em pt-BR e en-US.
- [x] F6.7 · [Avaliar Forge 1.20.1 e Java 17](fase-6.md#resultado-e-decisão-da-f67). Prova aprovada em build isolado. Porte e homologação pendentes.
- [ ] F6.8 · Consolidar a matriz automatizada de regressão por combinação aprovada.
