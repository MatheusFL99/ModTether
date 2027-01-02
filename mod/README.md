# ModTether · Diagnóstico e instalação

O projeto Gradle em `mod/` é independente da [prova F0](../poc/README.md). Escolha **somente o JAR da combinação exata de Minecraft, loader e versão do loader**. Minecraft 1.21.1 usa Java 21. Minecraft 26.1.2 usa Java 25 e passou pela [homologação funcional local](../docs/fase-6.md#homologação-funcional-local). Cada arquivo serve para o cliente e o servidor dedicado do mesmo patch. Perfis e manifestos continuam exigindo correspondência exata.

O NeoForge mantém anúncios v1 e v2. O Fabric Loader 0.20.1 usa o esquema v2, requer Java 21 e funciona sem Fabric API. O suporte permanece limitado às [combinações da matriz](../docs/fase-6.md#matriz-de-compatibilidade).

## Gerenciador no menu principal

Abra **Gerenciador** no menu principal. No Fabric, o botão divide a linha com **Realms**. No NeoForge, o botão divide a linha com **Mods** ou, quando essa linha já está dividida, com **Realms**. A interface acompanha o idioma do Minecraft em pt-BR e en-US.

1. Em **Explorar**, digite o nome e pressione Enter ou **Buscar**. A busca vazia navega pelo Modrinth. Os filtros seguem a versão de Minecraft e o loader do JAR. Selecione um projeto e navegue pelas versões em ordem de publicação. Confira o canal, o nome do arquivo e os IDs.
2. Em **Instalados**, selecione um arquivo ativo ou desativado. A lista e as ações locais funcionam sem consultar o Modrinth. Para trocar a versão de um arquivo ativo e sem fixação, use **Versões compatíveis**. Essa consulta envia o SHA-512 do arquivo ao Modrinth. Apenas versões identificadas no mesmo projeto podem substituí-lo.
3. Em **Downloads**, confira sua fila e o histórico. Para instalar um único projeto, também é possível escolher **Revisar só este** diretamente na tela de versões.
4. Em **Servidores**, selecione o nome para [comparar e sincronizar](#comparar-com-um-servidor-salvo) sem iniciar o login. O botão **Perfil** abre suas [preferências locais](#perfis-por-servidor) sem consultar o servidor.

Veja os [limites e o ensaio da F4](../docs/fase-4.md). As instruções de recuperação abaixo também se aplicam ao catálogo.

O Modrinth é a única fonte visível. O seletor e o CurseForge estão temporariamente ocultos, mesmo com chave configurada. A [validação V14](../docs/fase-5.md) permanece pendente.

### Perfis por servidor

1. No **Gerenciador → Servidores**, use **Perfil** ao lado do servidor salvo. Selecione **Criar perfil**. A seleção inicial inclui os mods ativos carregados diretamente de JARs da instância, exceto o próprio gerenciador e a plataforma.
2. Clique nas linhas para incluir ou retirar mods da seleção. **Usar ativos** refaz a seleção com as versões em uso. **Revisar** mostra o conjunto antes de **Salvar perfil**. Cancelar a revisão volta à edição. Cancelar a edição descarta o rascunho.
3. Reabra **Perfil** para comparar as versões salvas com as carregadas. Se um mod mudou, retire-o e inclua-o novamente para adotar a versão ativa. Um mod desativado ou ausente aparece como não carregado. **Excluir perfil** pede confirmação e mantém o servidor na lista.

O perfil pertence à instância, ao endereço e à porta. Renomear o servidor mantém o perfil. Duas entradas com o mesmo endereço e porta compartilham a seleção. Ao remover o servidor da lista, o perfil local continua salvo. Para excluí-lo pela interface, faça isso antes de remover a entrada ou cadastre o mesmo endereço novamente.

Salvar um perfil mantém os arquivos intactos. Para confirmar requisitos atuais, consulte o servidor pelo nome.

### Exportar e importar

Perfis antigos do esquema 1 continuam legíveis. A leitura mantém o original intacto. Novas gravações confirmadas e exportações usam o esquema 2, que identifica o loader. Antes de atualizar, guarde uma cópia dos arquivos antigos se precisar abri-los em versões anteriores do gerenciador.

1. Abra **Gerenciador → Servidores → Perfil** no servidor de origem. **Exportar perfil** cria um novo JSON na pasta `.mcmoddownloader/profile-exchange/` da instância e mostra o nome na tela. O arquivo inclui versões de Minecraft e do loader e a seleção de IDs e versões dos mods. Ele não inclui endereço, JARs nem fixações.
2. Para usar o arquivo em outra instância, copie o JSON para a mesma pasta nela. Abrir **Importar perfil** cria a pasta se necessário. Você pode renomear o arquivo, por exemplo para `aventura.json`.
3. Abra **Perfil** no servidor de destino, mesmo que ainda não tenha perfil salvo. Clique em **Importar perfil**, atualize a lista se necessário e escolha o arquivo. Minecraft, loader e versão precisam coincidir exatamente com a instância.
4. Confira inclusões, versões alteradas e itens que sairão da seleção. **Cancelar** volta à lista. **Confirmar importação** substitui apenas as preferências desse endereço e porta. Exporte a seleção antiga antes se quiser guardar uma cópia.

É possível salvar uma preferência por um mod ausente. Para modificar os JARs, use a alternância abaixo. Consulte os [limites e exemplos](../docs/fase-6.md#v17--transferência-de-perfis).

### Alternar para outro perfil

1. Em **Servidores → Perfil**, escolha **Alternar para este perfil**. O gerenciador procura as versões exatas entre os arquivos ativos e desativados da instância. Se faltar uma versão, obtenha-a separadamente antes de tentar de novo.
2. Os extras começam em **Manter**. Clique apenas nos JARs que quer desativar, incluindo versões conflitantes. Deixe seus mods pessoais em **Manter**. Cada escolha vale para todos os IDs do JAR. Arquivos fixados ficam onde estão.
3. Se houver extras, clique em **Revisar**. Confira as ativações e desativações. Se uma dependência ficar incompatível, ajuste a seleção ou resolva a pendência em **Instalados**. Cancelar antes de confirmar preserva os arquivos.
4. Confirme e feche o jogo pelo botão oferecido. Aguarde [APPLIED](#estado-recuperação-e-restauração) antes de reabrir pelo launcher. Confira o perfil e os mods carregados. Para voltar, repita o fluxo no outro servidor. Os [backups e a recuperação](../docs/fase-6.md) cobrem o lote inteiro.

### Verificar atualizações e montar a fila

1. Em **Instalados**, use **Verificar atualizações**. Ao confirmar, você envia ao Modrinth os hashes dos arquivos ativos sem fixação. A lista destaca primeiro a versão estável compatível publicada mais recentemente após a instalada. Arquivos desconhecidos e falhas de consulta aparecem separadamente. Selecione uma sugestão para ver a versão ou use **Instalados** para voltar à lista completa.
2. Em uma versão, use **Adicionar à fila** e repita a escolha em outros projetos. Mudar a versão do mesmo projeto pede confirmação. Em **Downloads**, selecione um arquivo para revisar só aquele projeto ou **Tirar da fila**. Para incluir todos, use **Ver fila** e **Revisar fila**. As escolhas ficam disponíveis até fechar o jogo.
3. A revisão envia hashes ao Modrinth para resolver as dependências. Confira as versões, os arquivos adicionais e cada backup. **Cancelar** ou Esc na revisão volta sem baixar arquivos. **Baixar e instalar** autoriza o lote inteiro. Se um arquivo falhar durante a transferência, **Tentar novamente** confere os arquivos já recebidos e retoma naquele item. Cancelar durante o download impede o agendamento. Arquivos temporários podem permanecer fora de `mods`.
4. Depois da verificação, feche o jogo quando solicitado. Confira `APPLIED` antes de reabrir e verifique as versões em **Instalados**. A instalação voluntária não gera convite para entrar em servidor.

**Downloads → Histórico** permite repetir a revisão de tentativas canceladas ou com falha nesta sessão. Até 50 tentativas ficam em memória. O histórico também exibe as 50 transações mais recentes com diário na instância, inclusive operações locais e restaurações. Selecione uma transação para conferir os arquivos. Uma nova revisão pelo histórico volta a consultar o catálogo e exige outra confirmação.

### Gerenciar um arquivo instalado

Cada linha representa um JAR. A tela mostra o nome do arquivo, os IDs diretos e suas versões. A ação afeta o arquivo inteiro, inclusive bibliotecas embutidas. O gerenciador, o jogo e o loader ficam fora da lista.

| Ação | Efeito |
| --- | --- |
| **Dependências** | Mostra declarações do JAR, tipo, lado, faixa e versão carregada neste cliente. Inclui mods embutidos. Para uma dependência incompatível, estar dentro da faixa indica conflito no lado correspondente. |
| **Fixar versão** | Protege o arquivo exato contra troca e remoção, inclusive em correções de servidor. Vale imediatamente e persiste entre reinícios. |
| **Desafixar versão** | Libera as ações de troca e remoção sem modificar o JAR. |
| **Desativar** | Guarda o arquivo fora de `mods`, em `.mcmoddownloader/disabled/<sha512>/`. O mod continua na lista de instalados. |
| **Ativar** | Devolve o mesmo arquivo à pasta `mods`, sem novo download. Ativar ou desativar mantém a fixação. |
| **Remover** | Retira o arquivo ativo ou desativado da lista e guarda um backup local. Não apaga configurações nem mundos. Para restaurar o último lote, consulte **Estado, recuperação e restauração** abaixo. |

Para ativar, desativar ou remover, confira os IDs, o nome e o SHA-512. **Cancelar** ou Esc antes da confirmação deixa os arquivos como estavam. Se a ação quebrar uma dependência, confira os mods indicados e ajuste primeiro os que dependem do arquivo. Após **Confirmar**, feche o jogo quando solicitado e aguarde `APPLIED` antes de reiniciar. Só pode haver uma operação de arquivos pendente por vez.

A fixação protege as operações deste mod. Edições externas podem trocar o arquivo e mudar seu hash. Evite alterar `mods` ou `.mcmoddownloader` durante uma operação. Os backups ficam na instância até que sejam gerenciados manualmente.

### Comparar com um servidor salvo

A lista publicada mostra os requisitos que o administrador declarou. Um servidor pode exigir outros mods durante a conexão. No NeoForge 1.21.1, se uma tentativa pelo diagnóstico falhar por canais ausentes, **Servidores** também mostra os nomes e IDs detectados naquele endereço e porta durante a sessão. Entrar com sucesso limpa o aviso. Reconsultar o status não testa a conexão.

Com o ModTether atualizado nos dois lados, **Servidores** cruza os IDs ausentes da última rejeição com o inventário atual do servidor. Quando todos têm arquivo identificado e as exigências declaradas já estão atendidas, é possível revisar as adições nessa tela. Se o inventário estiver indisponível, a versão aparece como desconhecida.

1. Salve o servidor na lista do modo multijogador. Abra **Gerenciador → Servidores** e selecione o nome. A consulta usa o status do servidor. Seu inventário permanece no cliente.
2. Confira o total de requisitos e diferenças. A tela mostra primeiro o que falta ou precisa de troca e depois as versões que já conferem. Quando houver os dois grupos, alterne **Só diferenças** e **Ver todos**. **Reconsultar** busca um novo resultado. **Voltar** mostra na lista o resumo da última consulta enquanto o gerenciador estiver aberto.
3. Se houver diferenças, use **Consultar Modrinth e revisar** para conferir o lote. O aviso informa os dados enviados ao catálogo. **Cancelar** na revisão retorna à comparação sem transferir arquivos. Para confirmar, siga as [instruções de instalação](#instalação-pelo-modrinth). Uma versão fixada continua protegida.
4. Aguarde o término da troca após fechar o jogo. No próximo início, confira a oferta de retorno. **Consultar e entrar** verifica os requisitos outra vez antes da conexão. Você pode cancelar a oferta e usar a aba **Servidores** para repetir a comparação sem entrar.

Uma lista vazia significa que o servidor publicou zero exigências. Sem extensão, com falha na consulta ou em outra versão do Minecraft ou do loader, a compatibilidade fica sem verificação. Se faltar o SHA-512 de algum arquivo necessário, a tela indica quais IDs precisam de atenção e orienta a instalação manual. A correspondência dos requisitos declarados não garante a entrada no mundo.

## Diagnóstico antes do login

O administrador declara os requisitos em `config/mcmoddownloader.properties` no servidor dedicado. Use UTF-8 e uma entrada por ID. Reinicie o servidor após editar. O exemplo exige Create somente se a versão interna carregada for exatamente 6.0.10.

```properties
create=required_both@6.0.10
ponder=exclude
flywheel=client_only
```

Confirme a necessidade nos dois lados antes de publicar. A regra `exclude` registra uma exceção administrativa. Também são aceitos `optional`, `client_only`, `server_only` e `unknown`. Sem arquivo, a lista de requisitos é vazia. IDs sem regra, ausentes ou com confirmação de outra versão ficam fora da lista. Confira os motivos no log. Uma regra inválida torna o diagnóstico indisponível. A lista é pública para quem consultar o status do servidor.

**Visibilidade do inventário.** Mesmo sem regras manuais, o servidor também publica uma referência dos mods identificáveis em arquivos locais. Quem consultar o status poderá ler IDs, versões, nomes quando houver espaço e hashes SHA-512 disponíveis. Para omitir um ID, use `id_do_mod=exclude`. As classificações `optional`, `client_only` e `server_only` também o omitem. A configuração vale por ID. Outros IDs do mesmo JAR podem compartilhar seu hash. A presença no inventário não torna o mod obrigatório.

Ao entrar pela lista de servidores ou pela conexão direta, o cliente compara localmente os requisitos. Sem extensão ou sem diferenças, o login continua. Em caso de falha, é possível cancelar ou tentar entrar sem verificação. Quick Play e transferências automáticas ficam fora desse caminho.

## Instalação pelo Modrinth

### Quando a conexão já foi recusada

No NeoForge 1.21.1, se faltarem canais de um mod ausente no cliente, o ModTether mostra o nome informado pelo servidor. Vários nomes podem pertencer ao mesmo arquivo. Por exemplo, **Create Deep Seas** e **Create High Seas** fazem parte do mesmo JAR do Deep Seas 3.4.9.

1. Se o ID ausente estiver no inventário recebido nesta tentativa, confira a versão do servidor. Com SHA-512 disponível, clique em **Revisar instalação** para localizar o arquivo exato no Modrinth sem escolher uma versão. A revisão envia o hash exigido e hashes locais ao Modrinth para verificar dependências. **Erro original** volta aos detalhes do NeoForge.
2. Sem a identificação do arquivo, use **Buscar no Modrinth** e confira o autor e a versão antes de revisar. Por exemplo, `Create Tracks+` aparece como `Create: Tracks+`. A busca manual pode ser necessária em servidores antigos ou quando o inventário ultrapassa o espaço disponível no status.
3. Confira os arquivos e clique em **Baixar e instalar**. A instalação só adiciona arquivos e exige que o JAR escolhido forneça o ID ausente. Se a busca for ambígua ou falhar, confira o projeto com o administrador.
4. Escolha **Reiniciar pelo Prism** para fechar o jogo e solicitar a reabertura da mesma instância após a instalação. O launcher pode encerrar junto do jogo; o auxiliar reabre a instância somente se o executável verificado não mudou. Se o botão não aparecer ou a reabertura falhar, aguarde a conclusão e reabra a instância manualmente. Tente entrar novamente no servidor.

### Quando o servidor anuncia versões e arquivos

1. Confira as diferenças. Se todas tiverem identificação de arquivo, **Consultar Modrinth e revisar** envia os hashes dos arquivos exigidos e dos JARs locais preservados ao catálogo. O servidor do jogo não recebe seu inventário. Sem identificação, use **Instalação manual**.
2. Confira todos os arquivos, dependências, versões, projetos, hashes e backups. **Cancelar** ou Esc na revisão não baixa JARs. Use **Baixar e instalar** somente se confiar nas fontes. A verificação de integridade não garante que um mod seja seguro.
3. Aguarde a validação e feche o jogo quando solicitado. A troca é feita por um processo Java após a saída. Não edite a pasta nem inicie outro cliente durante a troca. Confira o estado antes de reabrir pelo launcher.
4. Após o reinício, o cliente confere as versões carregadas e oferece uma nova consulta ao servidor. O retorno depende de confirmação.

### Estado, recuperação e restauração

Na raiz da instância, com Java 21 e a versão correspondente do mod, use PowerShell. Substitua o nome do JAR se necessário. Execute somente o comando desejado. Para recuperar ou desfazer, feche o jogo antes.

```powershell
# Ajuste o nome conforme o JAR instalado na instância.
$jar = 'mods/modtether-0.1.0-beta.3-mc1.21.1-neoforge-21.1.269.jar'
java -cp $jar dev.mcmoddownloader.install.Swap status .
java -cp $jar dev.mcmoddownloader.install.Swap recover .
java -cp $jar dev.mcmoddownloader.install.Swap rollback .
```

`NONE` indica ausência de lote. `WAITING` aguarda a saída da JVM. Se o processo auxiliar falhar, `recover` retoma o lote aprovado. Em `RECOVERY_REQUIRED` após uma interrupção, use `recover` para recuperar o estado consistente. `APPLIED` permite reiniciar. `rollback` cancela uma troca pendente ou desfaz o último lote e restaura os originais. Confira `ROLLED_BACK`. Se houver conflito, preserve os arquivos e veja `helper.log` e `backup/` em `.mcmoddownloader/transactions/<id>/`. Não apague o diário de uma operação pendente.

Veja os [testes da F2](../docs/fase-2.md), a [reprodução da F3](../docs/fase-3.md) e o [roteiro](../docs/roteiro.md).

## Build e testes

Use PowerShell 7 na raiz do repositório. A matriz completa requer os JDKs 21 e 25. Aponte `JAVA_HOME` para o JDK 25 e `JDK21` para o JDK 21. Se ambos já forem detectados pelo Gradle, a configuração de caminhos é opcional. O wrapper fixa Gradle 9.2.1 e verifica o SHA-256 da distribuição no primeiro download. O primeiro build precisa de acesso aos repositórios de dependências.

```powershell
./mod/gradlew.bat -p mod --console=plain testMatrix build --continue
```

O build inclui a [matriz de alvos habilitados](targets.json). Para executar apenas a matriz, verificar um alvo ou gerar somente seu JAR, escolha o comando correspondente. Com as dependências já em cache, acrescente `--offline`.

```powershell
./mod/gradlew.bat -p mod --console=plain testMatrix
./mod/gradlew.bat -p mod --console=plain :neoforge-1.21.1:verifyPlatform
./mod/gradlew.bat -p mod --console=plain :neoforge-1.21.1-268:verifyPlatform
./mod/gradlew.bat -p mod --console=plain :neoforge-1.21.1:jar
./mod/gradlew.bat -p mod --console=plain :neoforge-1.21.1-268:jar
./mod/gradlew.bat -p mod --console=plain :neoforge-26.1.2:verifyPlatform
./mod/gradlew.bat -p mod --console=plain :neoforge-26.1.2:jar
./mod/gradlew.bat -p mod --console=plain :fabric-1.21.1:verifyPlatform
./mod/gradlew.bat -p mod --console=plain :fabric-1.21.1:remapJar
```

| Loader | ID do módulo | Arquivo em `mod/platforms/<id>/build/libs/` |
| --- | --- | --- |
| NeoForge 21.1.269 | `neoforge-1.21.1` | `modtether-0.1.0-beta.3-mc1.21.1-neoforge-21.1.269.jar` |
| NeoForge 21.1.268 | `neoforge-1.21.1-268` | `modtether-0.1.0-beta.3-mc1.21.1-neoforge-21.1.268.jar` |
| NeoForge 26.1.2.130 | `neoforge-26.1.2` | `modtether-0.1.0-beta.3-mc26.1.2-neoforge-26.1.2.130.jar` |
| Fabric 0.20.1 | `fabric-1.21.1` | `modtether-0.1.0-beta.3-mc1.21.1-fabric-0.20.1.jar` |

Para Fabric, instale o arquivo de `build/libs` gerado por `remapJar` na pasta `mods` de ambos os lados. Os artefatos de desenvolvimento e do laboratório ficam fora da distribuição. Confira os [limites do leitor](../docs/fase-6.md#f66--fabric-em-1211) e a [homologação com Lithium](../docs/fase-6.md#homologação-funcional-do-fabric). O JAR inclui traduções em pt-BR e en-US mesmo sem Fabric API.

Confira cada relatório em `mod/platforms/<id>/build/reports/tests/test/index.html`. O build compila os ensaios sem incluí-los no JAR. Consulte a [reprodução da F6.4](../docs/fase-6.md#f64--dois-patches-do-neoforge) e o [ensaio da F6.5](../docs/fase-6.md#f65--porte-inicial-para-2612) para executar o jogo por alvo. Os comandos de inicialização sem prefixo de módulo continuam usando o 21.1.269.

Distribua somente o JAR gerado em `mod/platforms/<id>/build/libs/`. Ele já inclui os módulos internos `core` e `common`. Arquivos de builds antigos em `mod/build/libs/` podem estar desatualizados. Consulte a [automação por plataforma](../docs/fase-6.md#f63--módulos-e-matriz-de-testes).

## Inicialização isolada dos dois lados

Use uma sessão gráfica e a porta local 25586 livre. O comando abre o servidor e, após o encerramento dele, o cliente. A primeira execução prepara os recursos do jogo. Use instâncias de teste sem outros mods. Execute este bloco uma única vez em uma área nova.

```powershell
$ErrorActionPreference = 'Stop'
if (Test-Path build/f1) { throw 'Já existe uma área de teste F1.' }
New-Item -ItemType Directory -Path build/f1/server,build/f1/client | Out-Null
@('server-ip=127.0.0.1','server-port=25586','enable-rcon=false','enable-query=false',
  'online-mode=true','motd=F1 local','view-distance=2','simulation-distance=3',
  'generate-structures=false','max-players=1') |
    Set-Content -Encoding ascii build/f1/server/server.properties
@('version:3955','onboardAccessibility:false') |
    Set-Content -Encoding ascii build/f1/client/options.txt
```

O operador precisa ler e aceitar a [EULA do Minecraft](https://www.minecraft.net/eula) para iniciar o servidor. Somente após esse aceite, registre `eula=true` em `build/f1/server/eula.txt`. A opção do cliente pula a tela de acessibilidade apenas nesta instância.

Com a área preparada, execute ou repita o teste abaixo. O log é substituído em cada rodada.

```powershell
./mod/gradlew.bat -p mod --console=plain -Psmoke smokeClasses runServer runClient > build/f1/smoke.log 2>&1
if ($LASTEXITCODE -ne 0) { throw 'Consulte build/f1/smoke.log' }
./mod/Test-SmokeLog.ps1
```

Com dependências em cache, pode-se acrescentar `--offline` ao Gradle. O preparador de recursos e o próprio Minecraft ainda podem consultar serviços externos.

O [verificador](Test-SmokeLog.ps1) espera logs em inglês com três entradas no inventário de cada lado (Minecraft, NeoForge e o próprio mod). Confere o início em loopback, a execução do servidor até o tick 20, o salvamento, a chegada do cliente ao menu principal e o encerramento. Os eventos de teste em `src/smoke/` e o limite de cinco minutos por execução são ativados com `-Psmoke`. Para uso interativo, execute `runClient` ou `runServer` sem essa propriedade.

Essas execuções usam as classes do ambiente de desenvolvimento. A instalação do JAR empacotado em outra instância, a conexão entre os lados e a entrada no mundo ficam fora desse teste.
