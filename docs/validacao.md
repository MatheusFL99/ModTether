# Plano de validação

Os cenários abaixo definem o aceite futuro dos [requisitos](requisitos.md). Os resultados de cada execução ficam no [histórico](historico.md). Utilize instâncias descartáveis e respostas simuladas dos provedores nos testes automatizados.

| ID | Cenário | Resultado esperado |
| --- | --- | --- |
| V01 | Servidor exige Create 6.0.10 e cliente sem Create | Exibir nome, versão e opção de instalação antes de perder a oportunidade de diagnóstico. |
| V01a | NeoForge 1.21.1 rejeita canais de Deep Seas e High Seas sem versão confirmada | Agrupar canais repetidos, mostrar os nomes, permitir revisar um único projeto, cancelar e recuperar a tela original. Não interceptar ausência do lado servidor ou ID já carregado. |
| V02 | Cliente com Create 6.0.9 ou versão superior à exigida | Mostrar ambas as versões e oferecer a direção correta da troca, sem presumir rejeição. |
| V03 | Versões coincidentes e mod visual exclusivo do cliente | Prosseguir sem solicitar alterações e preservar o mod visual. |
| V04 | Servidor com mod exclusivo, opcional ou de lado desconhecido | Nenhum deles aparece como exigência automática. |
| V05 | Servidor sem o mod e, separadamente, consulta interrompida | Preservar a entrada convencional no primeiro caso. Não indicar compatibilidade verificada no segundo. |
| V06 | Jogador cancela a revisão | Nenhum download ou alteração dos arquivos ativos. |
| V07 | Dependência necessária, opcional ausente, embutida, cíclica ou incompatível | Resolver somente o necessário para o lado correto, sem duplicatas ou recursão infinita. Explicar conflitos. |
| V08 | Projeto ambíguo, versão indisponível ou loader incompatível | Impedir substituição por arquivo semelhante e indicar o motivo. |
| V09 | Servidor fornece URL, caminho externo ou arquivo não autorizado | Recusar a entrada, sem executar arquivos nem escrever fora da instância. |
| V10 | Hash divergente, interrupção ou limite de requisições | Interromper com diagnóstico e preservar os arquivos ativos. |
| V11 | Falha durante a substituição ou arquivo bloqueado | Restaurar o conjunto anterior ou manter a troca pendente sem deixar duas versões ativas. |
| V12 | Jogador aceita a correção e reinicia | Confirmar versão efetivamente carregada e entrada real no servidor com o cliente corrigido. |
| V12a | Instalação em uma instância do Prism | Aguardar confirmação do auxiliar e clique do jogador. Reabrir a mesma instância só após saída e APPLIED. Nunca relançar em rollback, troca pendente ou mudança de processo. Repetir no Create+ completo. |
| V13 | Pesquisa e gerenciamento dentro do jogo | Filtrar por loader e jogo, escolher versão, revisar a fila, cancelar, gerenciar instalados e comparar e sincronizar por servidor salvo. |
| V14 | **Pendente** · Mesmo projeto em duas fontes ou distribuição restrita | Mostrar a origem, evitar instalação duplicada e orientar obtenção manual quando aplicável. |
| V15 | Perfis locais por servidor salvo | Manter seleções independentes por endereço e porta. Comparar, editar e excluir com confirmação, preservando mods pessoais, fila e transações. |
| V16 | Alternância local de perfis | Cancelar sem efeito, preservar extras, bloquear conflitos e aplicar o lote com backup após a saída. Reabrir e alternar de volta. |
| V17 | Exportação e importação | Exportar sem endereço, rejeitar incompatibilidade, revisar, cancelar e confirmar apenas no destino. Preservar JARs, origem e diário. |
| V18 | Artefato por alvo | Executar `testMatrix`. Conferir classes e recursos no JAR, versões contra a matriz e TOML, sem duplicatas, bibliotecas embutidas ou classes de ensaio. |
| V19 | Inicialização | Iniciar servidor dedicado e cliente separadamente no laboratório. Conferir os marcadores e o encerramento de ambos. |
| V20 | Inventário | Comparar o alvo empacotado com o inventário real de cada lado e rejeitar divergências. |
| V21 | Diagnóstico | Verificar manifesto legado, publicação dupla, divergência, limite de tamanho e consulta real em loopback. Repetir a conexão antes de homologar um novo alvo. |
| V22–V24 | Instalação | Conferir filtros, origem, dependências, recusa de loader alheio, hashes, backup e reinício em cada alvo candidato. |
| V25–V26 | Migração e incompatibilidade | Ler v1 preservando os bytes, salvar v2 após confirmação, recusar formatos mistos e loaders desconhecidos. |
| V27–V28 | Regressão por alvo | Repetir a interface em pt-BR e en-US e V01–V17 aplicáveis. Manter V14 separado. |

Na [F6.6](fase-6.md#f66--fabric-em-1211), confira as quatro linhas da matriz e a distribuição remapeada. Valide esquema 1 de fabric.mod.json, ambientes, dependências, aliases, mods embutidos, versão exata do loader, manifesto v2, perfis e filtros de catálogo. Execute cliente e servidor Fabric em loopback, abra o gerenciador e confirme o diagnóstico antes da entrada no mundo. Para o aceite do [Fabric com Lithium](fase-6.md#homologação-funcional-do-fabric), execute [Test-FabricAcceptance.ps1](../mod/Test-FabricAcceptance.ps1) após a saída dos clientes e o encerramento do servidor. Exija as duas transações aplicadas, backup, dois logins com 80 ticks, manifesto e hashes conferidos, 34 etapas por idioma e revisão das capturas. Registre separadamente os casos com dados simulados.

## Fundação e evidência por execução

Na [F6.5](fase-6.md#f65--porte-inicial-para-2612), confira as três combinações do JSON, os relatórios JUnit e o JAR de cada uma. Confirme a versão de Java da JVM de testes e dos mixins, a presença de um único adaptador de tela e de status, a rejeição de perfis divergentes e os metadados FML 4 e 11. Em laboratório, exija publicação v1/v2, resposta TCP compatível, abertura e fechamento do gerenciador pelo botão do menu e saída do cliente. Na [homologação funcional local](fase-6.md#homologação-funcional-local), exija o mesmo SHA-256 entre JAR produzido e instalado, entrada no mundo com 80 ticks jogáveis, cancelamento sem escrita, instalação e atualização verificadas por SHA-512 após a saída, backup e 34 capturas por idioma nas dez telas. Registre o modo de autenticação e separe cenários simulados de downloads reais.

Para reproduzir a contenção do diário no Windows, use `./mod/gradlew.bat -p mod --console=plain test --tests '*SwapLocalTest.recoveryRetries*'`. Verifique que o bloqueio persistente mantém o estado anterior e que a liberação permite recuperar a transação. Confira também a matriz com `--parallel --continue`.

Na [F6.4](fase-6.md#f64--dois-patches-do-neoforge), exija as linhas 21.1.268 e 21.1.269 no resultado de `testMatrix`. Confira o JAR e o relatório de cada projeto. Em ambos os sentidos, uma dependência que exige o outro patch deve falhar, assim como o inventário divergente e a revisão de um perfil incompatível. Confira a preservação dos arquivos e do diário. Valide cada log de inicialização com `Test-SmokeLog.ps1 -Log <arquivo> -NeoForge <versão>`.

A [matriz da F6.3](fase-6.md#f63--módulos-e-matriz-de-testes) automatiza V18 e compila os ensaios. Registre separadamente a execução real de V19 e V20, indicando se usou classes de desenvolvimento ou uma instalação do JAR. V18–V28 são critérios por combinação. Uma resposta simulada de outro jogo não homologa um novo alvo.

Para [V17](fase-6.md#v17--transferência-de-perfis), transfira um JSON entre duas portas. Confira os valores anteriores e novos na revisão. Teste também formato, campos, tamanho, caminhos externos, plataforma divergente e alteração da origem ou do destino durante a revisão.

Para [V16](fase-6.md), exercite dois perfis em três inicializações do cliente. Confira os JARs antes da saída, os backups por SHA-512, o histórico e o inventário carregado. Em testes isolados, cubra JAR compartilhado, dependência de mod pessoal, versões ausentes e ambíguas, fixações, alterações concorrentes, interrupção e restauração de lote misto.

Para [V15 na F6](fase-6.md), abra o gerenciador com uma chave fictícia e exija ausência do seletor. Crie perfis diferentes em dois servidores de mesmo nome e portas distintas. Cancele uma gravação e uma exclusão. Reinicie, confira as versões, edite e exclua o perfil de um sem alterar o outro. Compare o hash do JAR ativo e o estado do diário. Em JUnit, cubra conflitos, dados inválidos, limites, plataforma diferente, arquivos externos, mods embutidos e diferenças de versão. Mantenha V14 pendente enquanto a interface pública oferecer só Modrinth.

Para [V14 na F5](fase-5.md), alterne a fonte sem enviar o termo automaticamente. Confira o aviso na ausência de chave, a origem de cada item, o cancelamento da substituição e a rejeição de arquivos iguais sob nomes diferentes. Simule autorização revogada depois da revisão, ausência de URL, hash divergente, HTTP 429 e redirecionamento. Exija preservação dos ativos, ausência de agendamento e nenhuma tentativa de contornar a recusa. Na rodada autenticada, compare os dois catálogos, confira a página manual de um projeto restrito e teste a transferência autorizada e o reinício em instância descartável.

Para [V13 na F4](fase-4.md), abra o gerenciador pelo menu, pesquise o projeto e escolha a versão pelo ID. Exija revisão e cancelamento sem mudança de estado, nova confirmação, troca após sair e conferência no inventário do próximo início. Repita pela lista de instalados, verificando identidade do projeto, hash do backup, versão carregada e recusa de duplicata.

Para **Servidores**, parta do menu e selecione uma entrada salva. Compare as versões, repita a consulta, revise, cancele e exija retorno à comparação sem alteração dos JARs ou do diário. Confira o resumo na lista. Abra de novo e confirme a instalação somente após verificar origem, versões, hash e backup previsto. Exija `WAITING` antes da saída e `APPLIED` depois, nova consulta ao aceitar o retorno e entrada no mundo confirmada nos dois lados. Em outra abertura confira os requisitos atendidos sem oferecer download nem iniciar login. Exercite instalação em en-US e atualização em pt-BR. Nos controles em loopback, confira lista vazia, ausência da extensão, consulta interrompida, plataforma divergente, hashes incompletos e filtro entre versões correspondentes e diferentes.

Para as ações locais de V13, fixe o arquivo e confirme que remoção e troca ficam bloqueadas. Cancele a desativação, compare inventários e diário e repita com confirmação. Exija ausência no loader e presença na lista de desativados após reiniciar. Ative sem download, valide a mesma versão e a fixação, desafixe e teste cancelamento e confirmação da remoção. Verifique a ausência na próxima inicialização e restaure o último lote pelo JAR. Compare o SHA-512 de cada backup. Em JUnit, cubra remoção de desativado, dependências, arquivo compartilhado, alteração após revisão, tentativa de substituir versão fixada pelos dois fluxos e recuperação interrompida.

Para a fila de V13, abra as dependências, cancele a consulta de atualizações e depois confirme. Combine uma troca sugerida com um segundo projeto. Confira a revisão conjunta e o backup, cancele, confira o histórico, repita a revisão e retire só um item. Compare os hashes e diários antes e depois. Repita em pt-BR e en-US. Nos testes simulados, confira os hashes enviados, bloqueio após HTTP 429, versões estáveis, dependências compartilhadas, colisões e falhas no meio da transferência. Exija que a retomada confira os arquivos anteriores sem transferi-los novamente e recuse qualquer mudança no lote ou no inventário local.

Na [F3](fase-3.md), V01–V12 combinam JUnit, controles locais e conexão ao servidor dedicado. Exija na instalação real o cancelamento antes da transferência, uma nova confirmação, o estado `APPLIED` após a saída da JVM, SHA-512 dos arquivos, versão carregada e entrada no mundo confirmada nos dois lados. Na atualização, confira o backup e a restauração do original. Uma saída bem-sucedida do Gradle sem os marcadores de jogo não comprova entrada.

Na [F2](fase-2.md), V01–V06 têm verificações de diagnóstico em níveis distintos. A instalação oferecida nessa etapa era manual. O teste com resposta de status simulada observa a intenção de login e encerra a conexão antes de autenticar.

Na F1, execute o [procedimento do mod](../mod/README.md). Exija o build, os testes de versão exata, ausência, imutabilidade e entradas em branco e um JAR com ambos os lados e sem classes de teste. No ambiente de desenvolvimento, exija os registros de inicialização do servidor em loopback, salvamento do mundo, chegada ao menu principal no cliente e encerramento normal dos dois processos. Confira a ordem com o [verificador de log](../mod/Test-SmokeLog.ps1). Esse teste não cobre V01–V14.

Na [Fase 0](fase-0.md), V01 e V05 foram exercitados parcialmente com consulta e rejeição reais, sem botão de instalação. O controle desativou o anúncio no mesmo servidor. V02, V03 e V04 tiveram verificações de lógica isoladas. V11 foi simulado em arquivos fictícios. A aprovação desses experimentos não encerra os cenários completos do produto.

Registre cenário, ambiente e versões, comando ou passos, resultado esperado e observado e limitações. Separe inspeção estática, testes automatizados, inicialização do cliente e do servidor dedicado e entrada efetiva no mundo. O sucesso de uma etapa não comprova as demais. Consulte também os [casos de metadados e dependências](harness/mc-mod-downloader.md).
