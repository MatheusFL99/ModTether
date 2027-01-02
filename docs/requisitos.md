# Requisitos e fluxo do jogador

## Escopo solicitado

| ID | Comportamento esperado | Aceite observável |
| --- | --- | --- |
| R01 | Verificar os requisitos ao tentar entrar em um servidor com o mod instalado nos dois lados. | O jogador recebe um diagnóstico útil mesmo quando um mod obrigatório está ausente. |
| R02 | Sincronizar apenas mods obrigatórios tanto no cliente quanto no servidor. | Mods exclusivos de um lado, opcionais e de obrigatoriedade desconhecida ficam fora da lista de exigências. |
| R03 | Oferecer download de mod ausente. | A tela identifica o mod, a versão do servidor e a ação de instalação. |
| R04 | Oferecer a versão do servidor quando a local for diferente. | A tela mostra as duas versões e permite atualizar ou retornar a uma versão anterior. |
| R05 | Oferecer um gerenciador dentro do Minecraft. | O jogador consegue pesquisar, baixar e gerenciar mods da instância sem precisar entrar em um servidor. |
| R06 | Manter e alternar perfis locais por servidor salvo. | Salvar, comparar, editar e excluir preferências sem alterar mods. Aplicar versões locais em ação separada com revisão, backup e reinício. |

### Recuperação após rejeição em R03

Quando o servidor publicar um inventário compatível, cruzar somente os IDs ausentes apontados pelo NeoForge com os dados da mesma tentativa. Mostrar a versão automaticamente e permitir revisar o arquivo por SHA-512, sem busca por nome ou escolha de versão. A presença de um mod no inventário não basta para recomendar instalação. Preservar o consentimento para consultar o provedor e a confirmação separada antes do download.

No NeoForge 1.21.1, agrupar canais ausentes no cliente por ID, preservar o erro original e permitir buscar, escolher a versão e instalar na instância atual. Sem versão confirmada pelo servidor, distinguir o resultado do catálogo de uma exigência exata. Oferecer reinício opcional da mesma instância pelo Prism Launcher após concluir a instalação.

## Fluxo proposto para a primeira versão

1. Ao clicar em **Entrar**, o cliente consulta os requisitos do servidor. Sem suporte ao protocolo, mantém a conexão convencional. Uma falha na consulta deve ser distinguida de compatibilidade confirmada.
2. O cliente compara localmente os requisitos com o inventário ativo. Se tudo corresponder, continua a conexão sem exibir uma tela adicional.
3. Se houver diferenças, apresenta mod, versão local, versão do servidor, fonte, dependências necessárias e ação. Uma diferença de versão, por si só, não comprova que a conexão seria rejeitada.
4. O jogador pode cancelar sem alterar arquivos ou confirmar o conjunto de mudanças. Se não houver uma origem verificável, explicar o impedimento e orientar a instalação manual.
5. Após validar os downloads, preservar os arquivos substituídos, orientar o reinício e oferecer o retorno ao servidor. Revalidar o inventário antes de indicar sucesso.

### Cenário de referência

Servidor com **Create 6.0.10** confirmado como obrigatório nos dois lados, usando a mesma versão de Minecraft e o mesmo loader do cliente.

| Estado do cliente | Resultado esperado |
| --- | --- |
| Create ausente | Oferecer instalação de 6.0.10 |
| Create 6.0.9 | Mostrar a mudança de 6.0.9 para 6.0.10 |
| Create em versão superior | Mostrar que a troca para 6.0.10 é uma reversão |
| Create 6.0.10 e um mod visual exclusivo do cliente | Preservar o mod visual e não solicitar alterações |

## Gerenciador proposto

- **Explorar** com busca, detalhes, seleção de provedor, filtros por Minecraft e loader e escolha de versão.
- **Instalados e atualizações** com dependências, ativação, desativação, remoção, atualização e fixação de versão.
- **Downloads** com fila, progresso, cancelamento, nova tentativa e histórico.
- **Servidores** com requisitos conhecidos, comparação e sincronização manual.

A restrição de R02 rege a sincronização solicitada pelo servidor. A instalação voluntária pelo catálogo e a configuração local de um perfil são ações separadas.

### Perfis locais de R06

O suporte continua restrito ao alvo exato do build. Em R01 e R06, comparar versão de Minecraft, loader e versão do loader. Recusar loaders desconhecidos e impedir a aplicação de versões divergentes. Perfis legados identificam NeoForge e devem continuar legíveis. A simples leitura ou exportação não pode migrar o arquivo local.

- Acessar o perfil de cada servidor salvo sem consultar a rede. Renomear a entrada preserva a associação. Endereços ou portas diferentes mantêm perfis independentes.
- Escolher mods diretamente carregados da pasta da instância. Comparar a seleção com o inventário após reiniciar e distinguir versões correspondentes, ausentes, diferentes e extras. Um mod fora da seleção continua ativo.
- Revisar antes de salvar e confirmar antes de excluir. Cancelar preserva o perfil anterior. A seleção salva não autoriza downloads nem movimentações.
- Exportar o perfil salvo sem identificar o servidor e importar no destino escolhido. Validar o formato e as versões de Minecraft e NeoForge. Mostrar inclusões, remoções, mudanças de versão e divergências em relação aos mods carregados. Exigir confirmação para substituir a seleção e recusar conteúdo alterado desde a revisão.
- Alternar mediante confirmação específica. Preservar extras por padrão, exigir escolha explícita para desativar cada JAR e respeitar fixações. Exigir versões locais exatas e dependências compatíveis em todo o conjunto final. Fazer backup completo após a saída, permitir recuperação e orientar o reinício pelo launcher.

### Seleção de fonte de R05

Por decisão do usuário, Explorar oferece somente Modrinth nesta etapa. Os critérios a seguir permanecem para a retomada da F5.

- Em Explorar, deixar claro qual provedor receberá a próxima busca. Mudar a fonte deve preservar o termo e a fila e descartar os resultados anteriores.
- Identificar a origem de cada arquivo na revisão. Pedir confirmação antes de substituir uma escolha do mesmo projeto. Recusar instalação duplicada mesmo quando o arquivo local foi renomeado. Nomes parecidos não comprovam identidade.
- Respeitar restrições de distribuição. Se a transferência não for autorizada ou verificável, orientar a obtenção pela página oficial sem tentar baixar de outra fonte automaticamente.

### Ações locais de R05

- **Ativar ou desativar** deve preservar o arquivo e sua versão. O jogador precisa identificar os mods afetados, cancelar antes da confirmação e reverter a desativação sem baixar o arquivo novamente.
- **Remover** deve funcionar para arquivos ativos e desativados, com confirmação explícita e backup recuperável. Recusar uma operação que quebraria uma dependência obrigatória na próxima inicialização.
- **Fixar ou desafixar** deve persistir entre reinícios. Enquanto a versão estiver fixada, impedir troca e remoção pelo gerenciador ou pela sincronização com um servidor. Preservar a fixação ao desativar e reativar.
- As quatro ações locais devem estar disponíveis sem consulta ao catálogo. O [guia do mod](../mod/README.md) descreve o efeito das ações que abrangem vários IDs no mesmo JAR.

### Dependências, atualizações e downloads de R05

- Exibir as dependências declaradas e distinguir a versão carregada neste cliente dos requisitos do servidor. Informar o envio de hashes antes de consultar atualizações. Respeitar versões fixadas e arquivos desativados.
- Permitir selecionar projetos diferentes e revisar todos os arquivos do lote, inclusive dependências e substituições, antes de baixar. Permitir retirar escolhas, cancelar e retomar o arquivo que falhou sem perder os arquivos já verificados do lote.
- Exibir o histórico das operações da instância. Deixar explícito quando uma escolha ou uma tentativa vale apenas para a sessão atual.

### Servidores de R05

- Comparar os requisitos de um servidor salvo por iniciativa do jogador, sem login. Exibir as versões carregadas e as exigidas, inclusive as que já conferem. Distinguir lista vazia, ausência de suporte, erro e plataforma incompatível.
- Permitir repetir a consulta e voltar à lista. O resultado de uma consulta anterior é apenas informativo. Uma nova seleção deve consultar novamente o servidor.
- Oferecer a revisão da sincronização somente quando todas as diferenças tiverem identificação de arquivo. Aplicar R02–R04 e os mesmos controles de origem, confirmação, preservação e reinício do fluxo de conexão. Cancelar a revisão deve voltar à comparação. Entrar no servidor depois do reinício requer confirmação separada.
