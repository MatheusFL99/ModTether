# F6 — Perfis locais por servidor

## Primeira entrega de R06

Use **Gerenciador → Servidores → Perfil** para manter uma seleção de mods por endereço e porta. O nome do servidor continua abrindo a consulta de requisitos. Consulte o [guia de uso](../mod/README.md#perfis-por-servidor) e o [contexto técnico](harness/mc-mod-downloader.md).

A comparação mostra primeiro mods do perfil que não estão carregados, depois versões diferentes, mods ativos fora do perfil e correspondências. O jogador pode guardar um conjunto vazio, atualizar sua seleção com **Usar ativos** ou manter uma versão salva mesmo se estiver ausente. A comparação usa o ID e a versão declarada pelo loader. Ela não comprova igualdade dos bytes nem compatibilidade com o servidor.

Salvar o perfil mantém os JARs intactos. A [alternância](#v16--alternância-local) exige uma confirmação separada. Outros loaders e versões permanecem fora da matriz atual. O CurseForge fica oculto no gerenciador e [V14](fase-5.md) permanece pendente.

## V15 — Reprodução

**Resultado em 30/12/2026** — as duas rodadas passaram em Windows 11 com Minecraft 1.21.1 e NeoForge 21.1.269. A repetição final também passou após o ajuste da mensagem de gravação. Os logs locais estão em `build/f6/create.log` e `build/f6/verify.log`. As capturas `build/f6/pt-profile-final.png` e `build/f6/client/profile.png` mostram o mesmo mod primeiro fora da seleção e depois incluído no perfil.

Use PowerShell 7 na raiz com JDK 21 e caches preparados. O cliente de desenvolvimento requer sessão gráfica e uma cópia do Create do [laboratório F4](fase-4.md). Use exclusivamente diretórios descartáveis.

```powershell
./mod/gradlew.bat -p mod --offline --console=plain test --tests '*ServerProfile*' --tests '*CurseForgeTest' --tests '*InstallationTest' --tests '*ServerComparisonTest'
./mod/gradlew.bat -p mod --offline --console=plain test build
```

Os testes do [modelo](../mod/src/test/java/dev/mcmoddownloader/core/ServerProfileTest.java) cobrem inclusão apenas de mods externos diretos, limites, imutabilidade, comparação e plataforma. Os de [persistência](../mod/src/test/java/dev/mcmoddownloader/install/ServerProfilesTest.java) cobrem isolamento, criação, atualização, exclusão, concorrência, corrupção, tamanho, endereços, links e preservação de arquivos.

### Ensaio no Minecraft

Prepare uma pasta de cliente nova. O [ensaio](../mod/src/smoke/java/dev/mcmoddownloader/smoke/ProfilesSmoke.java) cria na lista local dois servidores de mesmo nome com portas 25565 e 25566. Não é necessário iniciar um servidor dedicado. O Gradle injeta um valor fictício na variável do CurseForge apenas nesse cliente para verificar a ausência do seletor. O jogo e outros mods podem fazer suas próprias consultas de rede.

```powershell
$lab = 'build/f6/client'
$jar = 'build/f4/client/mods/create-1.21.1-6.0.10.jar'
$hash = '11cc8fc049d2f67f6548c7abfada6b82a3adb5c7ca410a742de04bbca76e03862c518721b88d806f6e6d768a4d68531fdb903a85859b25d1484d550cc7bafd4b'
if (Test-Path $lab) { throw 'Reserve uma instância nova para o ensaio.' }
if ((Get-FileHash -LiteralPath $jar -Algorithm SHA512).Hash -ne $hash) { throw 'JAR inesperado.' }
New-Item -ItemType Directory "$lab/mods"
Copy-Item -LiteralPath $jar -Destination "$lab/mods"
Set-Content -LiteralPath "$lab/options.txt" -Value 'lang:pt_br','onboardAccessibility:false','tutorialStep:none' -Encoding utf8NoBOM
./mod/gradlew.bat -p mod --offline --console=plain -PprofilesSmoke=create runClient
```

Exija o marcador `F6 profiles smoke: create OK`. Confira que há dois JSONs em `build/f6/client/.mcmoddownloader/profiles/`, um com Create 6.0.10 e outro com seleção vazia. O cancelamento de uma primeira criação e de uma exclusão precisa preservar o estado anterior. Em seguida, reabra o mesmo cliente em inglês.

```powershell
$lab = 'build/f6/client'
$lines = Get-Content -LiteralPath "$lab/options.txt"
$lines -replace '^lang:pt_br$', 'lang:en_us' | Set-Content -LiteralPath "$lab/options.txt" -Encoding utf8NoBOM
./mod/gradlew.bat -p mod --offline --console=plain -PprofilesSmoke=verify runClient
```

Exija o marcador `F6 profiles smoke: verify OK`. A segunda rodada compara as preferências após reiniciar, edita as duas seleções e confirma as exclusões separadamente. Verifique a pasta de perfis vazia, o SHA-512 do único JAR ativo e a ausência de transação. Os resultados e as limitações da execução ficam no [histórico](historico.md).

## V16 — Alternância local

Use [Alternar para este perfil](../mod/README.md#alternar-para-outro-perfil) no servidor de destino. A operação é local e não inicia login nem download. Apenas arquivos desativados pelo gerenciador podem ser reativados. A revisão mostra ação, nome do arquivo, todos os IDs diretos, versões e SHA-512. Um perfil vazio mantém os mods pessoais até o jogador marcar explicitamente o que quer desativar. As escolhas de desativação valem só para aquela troca.

Conflitos de dependência, versão indisponível ou ambígua, arquivo fixado que precise mudar, colisão de nomes e alterações concorrentes podem impedir a troca. O auxiliar guarda os originais em `.mcmoddownloader/transactions/<id>/backup/`. Aguarde a saída do jogo e a conclusão. Consulte [estado e recuperação](../mod/README.md#estado-recuperação-e-restauração) antes de reiniciar pelo launcher. Um arquivo alterado externamente pode exigir intervenção manual.

### Reprodução em três inicializações

Use o preparo de V15 acima, trocando **apenas** o caminho em `$lab` por `build/f6-switch/client` e parando antes do comando Gradle. A pasta precisa estar livre para um novo ensaio. Na raiz com Java 21, execute cada linha separadamente. Aguarde o estado `APPLIED` do lote após cada uma das duas primeiras saídas.

```powershell
./mod/gradlew.bat -p mod --offline --console=plain test --tests '*LocalModsTest' --tests '*SwapProfileTest'
./mod/gradlew.bat -p mod --offline --console=plain -PprofilesSmoke=disable runClient
./mod/gradlew.bat -p mod --offline --console=plain -PprofilesSmoke=enable runClient
./mod/gradlew.bat -p mod --offline --console=plain -PprofilesSmoke=check runClient
```

1. O ensaio grava via API local os perfis de duas portas. Na segunda, marca Create para desativar, cancela a primeira revisão e repete. Exige `WAITING` com arquivos intactos até a saída.
2. Sem Create carregado, verifica o backup por SHA-512 e aplica o perfil da primeira porta. Confere que a reativação também espera a saída.
3. Exige Create 6.0.10 carregado, arquivo original, backup exato, dois lotes aplicados e perfis independentes.

Os testes de [planejamento](../mod/src/test/java/dev/mcmoddownloader/install/LocalModsTest.java) e [transação](../mod/src/test/java/dev/mcmoddownloader/install/SwapProfileTest.java) cobrem também lotes mistos com arquivos pessoais, fixações, recuperação parcial, restauração e conflitos. O ensaio gráfico usa um único JAR externo em pt-BR. Não cobre falha elétrica, outros loaders, conexão remota ou reabertura automática pelo launcher.

## V17 — Transferência de perfis

O [guia de uso](../mod/README.md#exportar-e-importar) explica onde copiar o arquivo e como escolher o servidor de destino. Cada exportação recebe um nome novo em `.mcmoddownloader/profile-exchange/`. O JSON pode ser compartilhado entre instâncias compatíveis. Ele revela a seleção de mods e versões, sem endereço, hash do servidor, JARs ou caminhos locais.

```json
{
  "schema": 2,
  "format": "mcmoddownloader-profile",
  "platform": {
    "minecraft": "1.21.1",
    "loader": "neoforge",
    "loaderVersion": "21.1.269"
  },
  "mods": { "create": "6.0.10" }
}
```

- Use UTF-8, até 128 KiB e 512 IDs. A lista aceita até 512 arquivos JSON. Use nomes simples com até 120 caracteres antes de `.json`, letras ASCII, números, hífen, sublinhado, pontos e espaços internos. Evite nomes reservados do Windows. A tela não navega em subpastas.
- O [leitor](../mod/common/src/main/java/dev/mcmoddownloader/install/ServerProfiles.java) recusa campos desconhecidos, chaves repetidas, IDs protegidos, versões inválidas e arquivos internos de persistência. A revisão exige a mesma versão de Minecraft e NeoForge da instância. A seleção pode estar vazia.
- A [tela](../mod/platforms/neoforge-1.21.1/src/main/java/dev/mcmoddownloader/client/ServerProfileScreen.java) compara a seleção recebida com a anterior e aponta mods ausentes ou carregados em outra versão. A confirmação grava apenas a seleção revisada, se o conteúdo e o destino ainda coincidirem. Cancelar volta à lista. [V16](#v16--alternância-local) continua responsável pelas dependências, fixações e alterações físicas.

### Reprodução da transferência

Use o preparo de V15 com `$lab = 'build/f6-transfer/client'` em uma pasta nova, até a criação de `options.txt`. Na raiz, com JDK 21 e o cache preparado, execute os comandos abaixo.

```powershell
./mod/gradlew.bat -p mod --offline --console=plain test --tests '*ServerProfile*'
./mod/gradlew.bat -p mod --offline --console=plain -PprofilesSmoke=transfer runClient
```

O [ensaio](../mod/src/smoke/java/dev/mcmoddownloader/smoke/ProfilesSmoke.java) cria perfis em duas portas, exporta Create 6.0.10, rejeita uma cópia com NeoForge 21.1.268 e revisa a substituição de Create 6.0.9 e a saída de `visual` da seleção. Cancela, confere o perfil anterior e repete com confirmação. O marcador `F6 transfer smoke: OK` indica que os perfis finais, o JAR e o diário foram conferidos. As versões anteriores e o ID visual são preferências de teste. O único JAR externo carregado é Create 6.0.10.

Em 30/12/2026, o ensaio passou em pt-BR com NeoForge 21.1.269. Veja o log local `build/f6-transfer/client.log` e as capturas `transfer-*.png` na pasta do cliente. Os [testes de persistência](../mod/src/test/java/dev/mcmoddownloader/install/ServerProfilesTest.java) complementam o fluxo com arquivos malformados, limites, plataforma, alterações concorrentes e isolamento.

## Matriz de compatibilidade

As três primeiras linhas estão na matriz automatizada e exigem JARs específicos. As demais são propostas. Revalide as versões candidatas no início de cada porte.

| Minecraft | Loader | Java | Estado e ordem |
| --- | --- | --- | --- |
| 1.21.1 | NeoForge 21.1.269 | 21 | Habilitado. Regressão obrigatória |
| 1.21.1 | NeoForge 21.1.268 | 21 | Habilitado na F6.4. Matriz e inicialização locais aprovadas |
| 26.1.2 | NeoForge 26.1.2.130 | 25 | F6.5, homologação funcional local |
| 1.21.1 | Fabric Loader 0.20.1 | 21 | F6.6, homologação funcional local com Lithium |
| 1.20.1 | Forge 47.4.32 | 17 | F6.7 avaliada, porte pendente e fora da matriz executável |
| 1.21.11 | NeoForge 21.11.48 | 21 | Somente se necessário para a migração |
| 26.1.2 | Fabric a definir | 25 | Avaliar após F6.5 e F6.6 |

Referências da avaliação anterior para revalidar os candidatos em cada etapa incluem o [repositório NeoForge](https://maven.neoforged.net/releases/net/neoforged/neoforge/), o [guia de migração para 26.1](https://docs.neoforged.net/primer/docs/26.1/), o [catálogo Fabric](https://meta.fabricmc.net/v2/versions/loader/1.21.1) e o [catálogo Forge](https://files.minecraftforge.net/net/minecraftforge/forge/index_1.20.1.html). Quilt não tem porte previsto. O [roteiro](roteiro.md) separa a modularização, cada prova de compatibilidade e a automação.

### F6.1 e F6.2 — Reprodução

Use as condições de V15 com `$lab = 'build/f6-migration/client'` em uma pasta nova. Use o [servidor de laboratório da F1](../mod/README.md) em loopback na porta 25586, com as configurações de teste e a EULA já aceita pelo operador. A partir da raiz, com JDK 21 e o cache preparado, execute em sequência.

```powershell
./mod/gradlew.bat -p mod --offline --console=plain test build
./mod/gradlew.bat -p mod --offline --console=plain -PprofilesSmoke=migration runServer runClient
```

- O [servidor](../mod/src/smoke/java/dev/mcmoddownloader/smoke/ServerSmoke.java) compara as duas representações publicadas e consulta o próprio status por TCP em loopback. Exija `F6 platform smoke: dual publication and loopback query OK`.
- O cliente exporta v2, cria uma entrada v1 no laboratório, rejeita o arquivo de plataforma diferente, cancela e confirma a importação legada. Exija `F6 migration smoke: legacy import and schema 2 persistence OK` e `F6 transfer smoke: OK`. A leitura de perfis locais legados sem regravação e a migração após confirmação também estão cobertas por JUnit.
- [V18–V28](validacao.md) orientam a homologação futura. A prova atual cobre o alvo existente, com ensaios de desenvolvimento e respostas simuladas dos provedores. Não exercita um cliente antigo instalado, login completo após a migração, novos loaders ou outras versões de Minecraft.

### F6.3 — Módulos e matriz de testes

A [lista de alvos habilitados](../mod/targets.json) alimenta o Gradle e o [GitHub Actions](../.github/workflows/platform-matrix.yml). A F6.3 começou com Minecraft 1.21.1, NeoForge 21.1.269 e Java 21.

| Projeto | Responsabilidade |
| --- | --- |
| [core](../mod/core/build.gradle) | Inventário, plataforma, políticas, manifesto e protocolo de status. |
| [common](../mod/common/build.gradle) | Perfis, provedores, instalação e recuperação. Depende de core. Inclui o leitor TOML do NeoForge, que opera sem iniciar o jogo. |
| [neoforge-1.21.1](../mod/platforms/neoforge-1.21.1/build.gradle) e [neoforge-1.21.1-268](../mod/platforms/neoforge-1.21.1-268/build.gradle) | Cada projeto compila a integração com o jogo e empacota cliente, servidor, mixins, traduções, metadados e os dois módulos internos. |

A tarefa `testMatrix` chama `verifyPlatform` para cada alvo. JUnit executa contra o JAR distribuível. O [teste de plataforma](../mod/src/test/java/dev/mcmoddownloader/core/PlatformInfoTest.java) confere a origem da classe e as versões declaradas no TOML e nas propriedades. A [verificação do arquivo](../mod/gradle/platform.gradle) exige classes e recursos essenciais e rejeita duplicatas, classes externas, testes, ensaios e JARs internos. Consulte os [comandos e caminhos de saída](../mod/README.md#build-e-testes).

O workflow pode ser iniciado manualmente ou por push e pull request que alterem `mod/**` ou o próprio workflow. Cada alvo roda em Windows com seu JDK. Uma falha mantém os demais trabalhos em execução. Relatórios disponíveis ficam retidos por 14 dias e o JAR só é arquivado após sucesso. A inicialização real do cliente e servidor continua separada da CI.

Para ensaiar outro alvo, crie um módulo em `mod/platforms/<id>` com seu build, adaptadores e recursos. Registre um ID único e uma combinação inédita de jogo, loader e versão do loader. Ajuste as dependências, os testes e as instâncias de ensaio para a plataforma. O formato atual inclui FML e os testes de metadados pressupõem NeoForge. Um porte para outro loader exige rever ambos. Execute a matriz completa e registre [V18–V28](validacao.md) por combinação antes de ampliar o suporte declarado.

### F6.4 — Dois patches do NeoForge

O [build compartilhado](../mod/gradle/neoforge-1.21.1.gradle) compila o adaptador separadamente para cada patch. A versão do NeoForge exigida pelo TOML, o manifesto e a revisão de perfis continuam exatos. Instale apenas o [arquivo correspondente à instância](../mod/README.md#build-e-testes). A matriz não autoriza misturar patches.

Com JDK 21, execute `./mod/gradlew.bat -p mod --console=plain :neoforge-1.21.1:verifyPlatform :neoforge-1.21.1-268:verifyPlatform --continue`. O workflow gera um trabalho por entrada e arquiva somente o JAR cujo sufixo corresponde à combinação. Compare os dois relatórios de teste.

Para os ensaios de inicialização, prepare duas instâncias descartáveis conforme o [guia da F1](../mod/README.md#inicialização-isolada-dos-dois-lados). Mantenha `build/f1` para o 269 e substitua `build/f1` por `build/neoforge-1.21.1-268/f1` em todas as instruções de preparação do 268. Respeite o aceite da EULA pelo operador. Os servidores usam a mesma porta local em sequência. Execute na raiz em uma sessão gráfica.

```powershell
New-Item -ItemType Directory -Force build/f64 | Out-Null
foreach ($target in (Get-Content mod/targets.json -Raw | ConvertFrom-Json).include) {
    if ($target.minecraft -ne "1.21.1") { continue }
    $id = $target.id
    $log = "build/f64/lab$($target.loaderVersion.Split('.')[-1]).log"
    ./mod/gradlew.bat -p mod --console=plain -Psmoke ":${id}:runServer" ":${id}:runClient" > $log 2>&1
    if ($LASTEXITCODE -ne 0) { throw "Consulte $log" }
    ./mod/Test-SmokeLog.ps1 -Log $log -NeoForge $target.loaderVersion
}
```

Em 30/12/2026 os dois JARs passaram na verificação de conteúdo e nos testes contra o arquivo distribuível. Cada alvo teve 246 testes aprovados e dois omitidos por links simbólicos. As classes de desenvolvimento passaram pela inicialização do servidor dedicado, consulta de status em loopback com publicação dupla, validação do inventário e abertura do menu do cliente. O log de 268 foi rejeitado quando verificado como 269.

A homologação completa de [V21–V28](validacao.md) segue parcial. A rodada não incluiu login, instalação em launcher, sincronização completa com Create nem repetição de todas as telas nos dois idiomas. A geração da matriz foi exercitada localmente. O workflow remoto ainda não foi executado.

### F6.5 — Porte inicial para 26.1.2

**Alvo da F6.5** — Minecraft 26.1.2, [NeoForge 26.1.2.130](https://maven.neoforged.net/releases/net/neoforged/neoforge/26.1.2.130/), FML 11 e Java 25. A escolha confere com o [MDK](https://github.com/NeoForgeMDKs/MDK-26.1.2-ModDevGradle) e o [guia de migração](https://docs.neoforged.net/primer/docs/26.1/). O build mantém Gradle 9.2.1 e ModDevGradle 2.0.151. Java 21 continua obrigatório para os módulos compartilhados e os dois alvos anteriores. Use os [comandos da matriz e os nomes dos JARs](../mod/README.md#build-e-testes).

| Área | Mudança avaliada e implementada |
| --- | --- |
| Telas e teclado | As dez telas usam uma base por geração do jogo. O 26 usa `GuiGraphicsExtractor` e `KeyEvent`. A tela inicial divide a linha de Mods quando há espaço e usa a linha de Realms quando o ambiente de desenvolvimento já ocupa a outra metade. |
| Protocolo | O pacote deixou de ter o método de escrita usado pelo mixin anterior. O [mixin do 26](../mod/platforms/neoforge-26.1.2/src/main/java/dev/mcmoddownloader/mixin/StatusResponseMixin.java) estende o JSON entregue ao construtor do pacote de resposta. O conteúdo dos manifestos v1 e v2 permanece o mesmo. |
| Metadados | O [leitor NeoForge](../mod/common/src/main/java/dev/mcmoddownloader/install/NeoForgeMetadata.java) admite a seleção automática de linguagem do FML 11 e mantém as exigências do FML 4. Versão de linguagem sem loader, loader desconhecido e plataforma divergente são recusados. |
| Empacotamento | Cada módulo exige o jogo e o patch exatos. O build verifica o nível de bytecode das classes essenciais, o nível dos mixins e os metadados. A CI executa uma linha por alvo. A inicialização do jogo é separada. |

#### Reprodução do ensaio

Na raiz do projeto, prepare a [instância isolada](../mod/README.md#inicialização-isolada-dos-dois-lados) substituindo `build/f1` por `build/neoforge-26.1.2/f1` em todas as instruções. Use o aceite prévio da EULA pelo operador. Para o cliente novo, grave apenas `onboardAccessibility:false` e `lang:pt_br`, um por linha em `options.txt`. Use sessão gráfica e porta 25586 livre. Defina `JAVA_HOME` para o JDK 25 e `JDK21` para o JDK 21. O primeiro ensaio pode exigir acesso à rede para dependências e recursos do jogo.

```powershell
New-Item -ItemType Directory -Force build/f65 | Out-Null
$log = 'build/f65/smoke26.log'
./mod/gradlew.bat -p mod --console=plain -Psmoke :neoforge-26.1.2:runServer :neoforge-26.1.2:runClient > $log 2>&1
if ($LASTEXITCODE -ne 0) { throw "Consulte $log" }
./mod/Test-SmokeLog.ps1 -Log $log -NeoForge 26.1.2.130
```

Repita os [ensaios do 1.21.1](#f64--dois-patches-do-neoforge) em sequência. Em cada log procure também `F6.5 manager smoke: opened and closed`. A consulta de status usa TCP local. O cliente usa o botão real do menu, aguarda a tela do gerenciador, fecha e confere o retorno ao título.

**Resultado local de 30/12/2026** — a matriz paralela passou com três artefatos independentes. Cada combinação teve 250 aprovações, duas omissões por links simbólicos e nenhuma falha. Os três ensaios de desenvolvimento passaram com consulta local e abertura do gerenciador. O [histórico](historico.md) registra as falhas iniciais e a correção da escrita do diário no Windows.

#### Homologação funcional local

Em 31/12/2026, o cliente do [PortableMC 5.0.6](https://github.com/theorzr/portablemc/releases/tag/v5.0.6) carregou o JAR de distribuição com o mesmo SHA-256 do build. Em duas partidas, o observador separado abriu o gerenciador pelo botão, confirmou a interceptação do login pelo diagnóstico e acompanhou 80 ticks com jogador, mundo e conexão multiplayer ativa. O servidor dedicado de desenvolvimento registrou entrada e saída. A segunda partida usou o Jade atualizado pelo gerenciador.

| Ensaio no cliente de desenvolvimento | Evidência |
| --- | --- |
| Modrinth, projeto Jade `nvQzSEkH` | Instalação de 26.1.11 (`5jKeKXwB`) e atualização para 26.1.12 (`Pr1h4azo`), ambas NeoForge para Minecraft 26.1.2. A leitura de metadados aceita `loaderVersion="*"` com javafml no FML 11, preservando as restrições do FML 4. |
| Cancelamento e confirmação | Em cada revisão, cancelar preservou arquivos e diário. A confirmação preparou o arquivo de cdn.modrinth.com. Após a saída, estado `APPLIED`, SHA-512 conferido, backup íntegro da versão anterior na atualização e nenhuma transação pendente. |
| pt-BR e en-US | Dez telas, 34 etapas e 216 traduções carregadas por idioma a 427 × 240 unidades de interface. Conferidos limites dos controles, sobreposição dos botões, navegação, cancelamentos e diagnóstico do Jade sem diferenças. Capturas em `accept/ui-<idioma>/screenshots`. Dados controlados exercitam fila, paginação, seleção manual, divergência e erro de catálogo vazio. |

**Reprodução** — use somente pastas de teste novas, com o ambiente Java do ensaio anterior. Na raiz, execute `./mod/gradlew.bat -p mod testMatrix build :neoforge-26.1.2:launcherProbe`. O diretório base do laboratório é `build/neoforge-26.1.2/accept`. Para cada cliente, configure `options.txt` como no smoke, com o idioma correspondente.

1. Comece com `client/mods` vazio. Execute os dois cenários abaixo separadamente. Aguarde a aplicação pelo processo auxiliar antes de iniciar o seguinte. Confira `.mcmoddownloader/latest`, o estado e o backup em `.mcmoddownloader/transactions/<id>` e compare os SHA-512 com os registros do Modrinth.
2. Copie o Jade 26.1.12 validado para `mods` em `server`, `ui-pt_br`, `ui-en_us` e na instância do launcher. Prepare o servidor com a EULA previamente aceita pelo operador, `server-ip=127.0.0.1`, `server-port=25587`, `online-mode=false`, `enable-rcon=false`, `enable-query=false`, `pause-when-empty-seconds=-1` e `max-players=1`. Em `server/config/mcmoddownloader.properties`, registre `jade=required_both@26.1.12+neoforge` para exigir o Jade neste ensaio. Em outro terminal, execute o cenário servidor e aguarde a inicialização.
3. Rode cada idioma em sequência. Exija a mensagem final de 34 etapas e as 34 imagens por idioma. O cenário de erro exercita deliberadamente uma seleção vazia.

```powershell
./mod/gradlew.bat -p mod -Pacceptance=install :neoforge-26.1.2:runClient
./mod/gradlew.bat -p mod -Pacceptance=upgrade :neoforge-26.1.2:runClient
# Em outro terminal, após preparar o servidor
./mod/gradlew.bat -p mod -Pacceptance=server :neoforge-26.1.2:runServer
# Com o servidor ativo
./mod/gradlew.bat -p mod -Pacceptance=ui-pt_br :neoforge-26.1.2:runClient
./mod/gradlew.bat -p mod -Pacceptance=ui-en_us :neoforge-26.1.2:runClient
```

Para o launcher, crie `build/f65accept/game` e `build/f65accept/portable`. Na pasta `game`, crie o marcador vazio `enable-probe` e configure o idioma. Em `game/mods`, junto ao Jade, coloque o JAR exato de `mod/platforms/neoforge-26.1.2/build/libs` e o observador de `build/acceptance/mcmoddownloader-lab-probe.jar` do mesmo módulo. Nunca distribua o observador. Com o executável do PortableMC na pasta de laboratório indicada, execute uma vez por idioma e depois encerre o servidor.

```powershell
$root = (Resolve-Path build/f65accept).Path
& "$root/launcher/portablemc.exe" --main-dir "$root/portable" start --mc-dir "$root/game" --jvm "$env:JAVA_HOME/bin/java.exe" -u F65Player neoforge::26.1.2.130
# Após a última execução
Set-Content build/neoforge-26.1.2/accept/server/stop-f65 stop
```

**Limites** — o login foi local em modo offline. Microsoft e Realms ficaram fora do ensaio. O aviso de metadados de imagem do Jade apareceu em desenvolvimento. A seleção manual usou dados simulados, sem chave CurseForge ou aceite de V14. A referência Create 6.0.10 cobre somente 1.21.1. A regressão dos dois patches anteriores cobre build, testes e smoke, sem repetir todo o fluxo de launcher nesses patches.

### F6.6 — Fabric em 1.21.1

O [quarto alvo](../mod/targets.json) combina Minecraft 1.21.1, [Fabric Loader 0.20.1](https://meta.fabricmc.net/v2/versions/loader/1.21.1/0.20.1) e Java 21. O [módulo](../mod/platforms/fabric-1.21.1/build.gradle) usa [Loom](https://docs.fabricmc.net/develop/loom/) 1.14.10 com mappings oficiais e distribui o resultado de `remapJar`. O [descritor](../mod/platforms/fabric-1.21.1/src/main/resources/fabric.mod.json) fixa jogo e loader e dispensa Fabric API. Para compilar, veja os [comandos do mod](../mod/README.md#build-e-testes). O primeiro build resolve as dependências do Loom e os recursos do jogo.

- O inventário usa `fabricloader` e preserva `java`. A identidade de plataforma e o Modrinth usam `fabric`. Os perfis são exclusivos da combinação exata. O servidor Fabric anuncia o manifesto de esquema 2 em `mcmoddownloader`. Não produz uma identidade legada NeoForge. Os três alvos NeoForge conservam a publicação dupla.
- As telas de 1.21.1 e a interceptação da conexão são compartilhadas. As entradas cliente e servidor, a associação de JARs aos mods e os mixins de menu, tick, inicialização e status são específicos do Fabric. Só o JAR remapeado em `build/libs` é distribuível. Os testes leem as classes do próprio artefato.
- O [leitor](../mod/common/src/main/java/dev/mcmoddownloader/install/FabricMetadata.java) aceita `fabric.mod.json` de esquema 1, valida o ambiente e usa os predicados de versão do Loader. `depends` e `breaks` bloqueiam lotes incompatíveis. `recommends`, `suggests` e `conflicts` são informativos. Um alias de `provides` pode satisfazer uma dependência, sem substituir a identidade física exigida. JARs embutidos idênticos são deduplicados. IDs concorrentes com conteúdo diferente exigem intervenção manual. Limites de leitura, profundidade e quantidade protegem o processamento. Documentos malformados, caminhos inseguros e arquivos sem metadados Fabric são recusados.
- Os [testes de metadados](../mod/platforms/fabric-1.21.1/src/test/java/dev/mcmoddownloader/install/FabricMetadataTest.java) e [testes de plataforma](../mod/platforms/fabric-1.21.1/src/test/java/dev/mcmoddownloader/install/FabricPlatformTest.java) complementam os casos compartilhados de fila, troca de arquivos, inventário, extensão e consulta de status. A matriz CI usa `fml` exclusivamente para NeoForge.

#### Laboratório Fabric

1. Use o JDK 21 para o jogo e diretórios novos em `build/f66`. Execute `./mod/gradlew.bat -p mod :fabric-1.21.1:verifyPlatform :fabric-1.21.1:launcherProbe`. Copie o JAR de distribuição para `client/mods` e `server/mods`. Coloque `mod/platforms/fabric-1.21.1/build/acceptance/mcmoddownloader-fabric-probe.jar` apenas em `client/mods`. Esse observador é exclusivo do laboratório.
2. Prepare o [launcher de servidor Fabric](https://meta.fabricmc.net/v2/versions/loader/1.21.1/0.20.1/2.0.1/server/jar) em `server/launcher.jar`. Use a EULA previamente aceita pelo operador. Em `server.properties`, configure `server-ip=127.0.0.1`, `server-port=25588`, `online-mode=false`, `enable-rcon=false`, `enable-query=false` e `max-players=1`. Nunca exponha essa instância à rede externa.
3. Para reproduzir o cenário com requisito, gere um JAR de teste sem classes contendo apenas `fabric.mod.json` na raiz, com o conteúdo abaixo. Copie o mesmo arquivo para ambos os diretórios de mods. Em `server/config/mcmoddownloader.properties`, grave `lab-example=required_both@1.0.0`.

```json
{"schemaVersion":1,"id":"lab-example","version":"1.0.0","name":"Fabric laboratory fixture","provides":["example-alias"],"depends":{"minecraft":"=1.21.1","fabricloader":">=0.20.1","java":">=21"}}
```

4. Em `server`, execute `java -Xmx1200M -jar launcher.jar nogui`. Confira a publicação de um requisito. Em `client/options.txt`, grave `onboardAccessibility:false` e `lang:pt_br`, um por linha. Com PortableMC 5.0.6 e Java 21 no PATH, a partir da raiz do repositório, execute `portablemc --main-dir build/f66/portable start --mc-dir build/f66/client --jvm (Get-Command java).Source -u F66Player fabric:1.21.1:0.20.1`. Aguarde `F6.6 manager opened and closed`, diagnóstico sem diferenças, `F6.6 diagnostic and multiplayer login OK` e a saída do cliente. Use `stop` no servidor.

Em 31/12/2026, o ensaio local passou com zero requisitos e novamente com um requisito. O cliente e o servidor usaram cópias idênticas do JAR final na segunda rodada. Uma consulta TCP separada confirmou a plataforma, o requisito e o SHA-512 do arquivo de teste. O observador usa o botão real e exige a abertura da tela de diagnóstico antes de entrar no mundo. A primeira rodada usou dados sintéticos. A homologação seguinte ampliou a cobertura para o Modrinth e a interface bilíngue.

#### Homologação funcional do Fabric

Em 31/12/2026, o produto de Minecraft 1.21.1 com Fabric Loader 0.20.1 e Java 21 passou pela homologação local via PortableMC 5.0.6, sem Fabric API. O [verificador](../mod/Test-FabricAcceptance.ps1) compara o SHA-256 do produto nas seis instâncias, os recibos, os arquivos e os logs. Os componentes de automação ficam exclusivamente no JAR de laboratório.

| Cenário | Resultado observado |
| --- | --- |
| Buscar e instalar | O gerenciador encontrou Lithium no Modrinth, projeto `gvQqBUqZ`, e instalou 0.15.3+mc1.21.1, versão de catálogo `XQJtuOTA`. |
| Atualizar | Pela área Instalados, o cliente atualizou o Lithium para 0.15.4+mc1.21.1, versão `N08Z8wog`. O processo auxiliar preservou a versão anterior em backup. Os dois SHA-512 coincidiram com os arquivos de referência. |
| Revisar e cancelar | Nas duas operações, o primeiro cancelamento preservou o inventário e o diário. A confirmação preparou apenas um JAR. O estado passou de `WAITING` para `APPLIED` após o fechamento, sem transação pendente. |
| Entrar no mundo | Em pt-BR e en-US, o observador conferiu o requisito real do servidor e os hashes, abriu e fechou o gerenciador, verificou a interceptação do login, a conexão correta e 80 ticks com mundo e jogador. O servidor registrou as duas entradas e saídas e salvou o mundo. |
| Interface | 216 chaves por idioma, paridade de parâmetros, dez telas, 34 etapas por idioma, 68 capturas a 427 × 240 unidades de interface. Verificados limites, botões, navegação e cancelamentos. O diagnóstico exibiu um requisito atendido e zero diferenças. |

**Como reproduzir** — use pastas descartáveis novas e execute a partir da raiz. Compile com `./mod/gradlew.bat -p mod testMatrix build :fabric-1.21.1:launcherProbe --parallel --continue`. Crie `build/f66accept` para o laboratório e `build/f66/portable` para os recursos do launcher. Use o JDK 21 no jogo. Copie o JAR remapeado do mod e o observador de cliente para `mods` de cada cliente, conforme o [laboratório Fabric](#laboratório-fabric). No servidor use somente o produto e o Lithium.

1. Use `client` para os modos `install` e `upgrade`, nessa ordem. Comece sem Lithium. Grave o nome do modo em `acceptance-mode` na pasta da instância. Em `options.txt`, use `onboardAccessibility:false`, `pauseOnLostFocus:false` e `lang:pt_br`, um por linha. Após cada saída aguarde a conclusão do auxiliar antes de prosseguir.
2. Em `server`, prepare o launcher e a EULA previamente aceita pelo operador como no ensaio inicial. Use `server-ip=127.0.0.1`, `server-port=25589`, `enable-query=false`, `enable-rcon=false`, `online-mode=false`, `max-players=1`, `difficulty=peaceful` e `spawn-monsters=false`. Mantenha o servidor restrito ao loopback. Grave `lithium=required_both@0.15.4+mc1.21.1` em `config/mcmoddownloader.properties`. Copie o Lithium atualizado para o servidor e os demais clientes. Em `server` execute `java -Xmx1200M -jar launcher.jar nogui`.
3. Execute separadamente `ui-pt_br`, `ui-en_us`, `login-pt_br` e `login-en_us`. Use o nome do modo como pasta e conteúdo de `acceptance-mode`. Ajuste `lang` conforme o sufixo. Para repetir o caso adicional de pacote parcial no login em português, ative um pacote local com `pack_format` 34 contendo apenas a tradução `mcmoddownloader.lab.partial` com valor `Fabric lab` em `assets/mcmoddownloader/lang/pt_br.json`. Crie o marcador `expect-partial-pack` no diretório desse cliente.
4. Para cada execução, defina `$mode` com o cenário desejado e use o comando abaixo. O exemplo pressupõe Java 21 e portablemc no PATH. Após o último login digite `stop` no servidor e rode `./mod/Test-FabricAcceptance.ps1`. As capturas ficam em `build/f66accept/ui-<idioma>/screenshots`.

```powershell
$lab = (Resolve-Path build/f66accept).Path
$instance = if ($mode -in 'install','upgrade') { 'client' } else { $mode }
Set-Content -LiteralPath "$lab/$instance/acceptance-mode" -Value $mode
portablemc --main-dir (Resolve-Path build/f66/portable).Path start --mc-dir "$lab/$instance" --jvm (Get-Command java).Source -u F66Player fabric:1.21.1:0.20.1 > "$lab/$mode.log" 2>&1
if ($LASTEXITCODE) { throw "Falha no cenário $mode" }
```

**Alcance** — os downloads foram reais e o login ocorreu em servidor local offline. A fila, a paginação, a fonte manual, o requisito ausente e a falha de catálogo vazio usaram dados controlados. A validação automática dos 68 estados foi complementada por inspeção visual por amostragem. Autenticação Microsoft, Realms, CurseForge real e CI remota ficam fora deste aceite. V14 permanece separado.

## F6.7 — Avaliação inicial do Java 17

O [catálogo Forge](https://files.minecraftforge.net/net/minecraftforge/forge/index_1.20.1.html) lista 1.20.1-47.4.32. O [guia da versão](https://docs.minecraftforge.net/en/1.20.1/gettingstarted/) especifica JDK 17. A base avaliada foi f26fe42.

Para repetir a triagem, use javac do JDK 21 com `--release 17 -proc:none -encoding UTF-8 -cp <classpath> -d <saída>` sobre os fontes Java de mod/core/src e depois de mod/core/src com mod/common/src. Use saídas separadas e repita com `--release 21` como controle. O ensaio usou JARs locais do Gson 2.10.1, NightConfig core e toml 3.8.3, Fabric Loader 0.20.1 e maven-artifact 3.9.9. O Gradle declara maven-artifact 3.8.5, portanto o ensaio não reproduz o classpath final.

O core passou em 17. O conjunto passou em 21 e falhou em 17 em cinco pontos de common. Em cópias descartáveis, a troca de getFirst() por get(0) em Modrinth (duas vezes), LocalMods e Swap e uma ThreadFactory com new Thread, mesmo nome e setDaemon(true) em Updates permitiram compilar os 21 fontes em 17. Conferir listas vazias e ciclo de vida das threads antes de aplicar. O ensaio não executou bytecode em JVM 17.

A triagem indicou baixo custo de compilação compartilhada. A prova seguinte avaliou o build e o empacotamento. O porte ainda requer ModLoader, a lista permitida em settings.gradle, leitor próprio de metadados em Metadata, inventário, conexão, telas e automação. As telas do NeoForge 1.21.1 e ScreenAcceptance também usam APIs posteriores ao 17. Manter os quatro alvos atuais até validar o candidato pelos critérios [V18–V28](validacao.md).

### Prova de compatibilidade do MDK

O [procedimento isolado](harness/mc-mod-downloader.md#f67--prova-isolada-do-forge-1201) usa o MDK 1.20.1-47.4.32 conferido pelo SHA-1 publicado. O controle com o wrapper do projeto falhou antes da compilação. O ForgeGradle 7.0.42 exige Gradle 9.3.0 ou superior. A alternativa ensaiada usa o wrapper 9.8.2 do MDK. Não há evidência de que atualizar o wrapper de todos os alvos seja necessário ou seguro.

| Frente | Custo estimado e evidência | Condição para integrar |
| --- | --- | --- |
| Java compartilhado | Baixo para compilar. Cinco ajustes em common. A busca por getFirst, getLast e ofPlatform identificou outras 75 ocorrências em mod/src/test, nove na plataforma NeoForge 1.21.1 e três em mod/src/acceptance. | Compilar core e common para 17, verificar bytecode, preservar comportamento em listas vazias e threads daemon e testar nas três JVMs. Adaptar apenas as suítes e telas reutilizadas. |
| Build | Médio. O wrapper atual bloqueia a aplicação do plugin. platform.gradle pressupõe dois loaders e escolhe jar ou remapJar. | Isolar o build Forge inicialmente. Fixar plugins, verificar renameJar, refmaps e classes exclusivas do alvo antes de incluir a combinação em targets.json e na CI. |
| Metadados e instalação | Alto. Forge usa META-INF/mods.toml e mandatory. O leitor NeoForge usa neoforge.mods.toml e assume type=required por padrão. Reaproveitá-lo diretamente pode promover dependências opcionais. | Leitor Forge próprio com testes de lado, faixas, IDs protegidos, JARs internos, dependências e preservação de arquivos. Verificar inventário, filtros Modrinth, perfis e retorno após reinício. |
| Conexão e telas | Médio a alto. Os mapeamentos 1.20.1 mostram join(ServerData) e write(FriendlyByteBuf). O patch de status do Forge inclui cachedStatus. | Adaptar eventos, inventário físico e mixins. Testar preservação do status Forge, cancelamento e login, remapeamento e telas nos dois idiomas em cliente e servidor reais. |

A sonda em JVM Temurin 17.0.21.1+2 acrescentou FORGE apenas em cópias temporárias de ModLoader e protegeu o ID forge em PlatformInfo. Foram verificados o ciclo de codificação e leitura do manifesto v2 com um requisito, a recusa de emissão v1 para Forge e a rejeição do próprio loader como requisito. O leitor de metadados Forge fica explicitamente indisponível na sonda. Nenhum download de mod é autorizado por esse ensaio.

### Resultado e decisão da F6.7

**Avaliação concluída em 31/12/2026.** O porte é tecnicamente viável em build separado. O custo estimado é médio a alto, concentrado em metadados, instalação, integração com o jogo e homologação. Recomenda-se concluir a F6.8 com os quatro alvos existentes antes de introduzir um quinto. Se o porte for priorizado, começar pelo diagnóstico em loopback com JAR remapeado, validar inventário e perfis, depois liberar instalação e gerenciador mediante V18–V28.

O MDK original compilou e executou renameJar com Gradle 9.8.2. O exemplo não contém testes. Houve dois avisos sobre ResourceLocation. O Mavenizer sofreu dois timeouts no JAR universal. O artefato foi obtido no Maven do Forge e conferido contra o SHA-1 oficial 19c971d45be49af2e5613fc22333ca2ad18d486b antes de completar a entrada ausente no cache.

Na segunda compilação foram adicionados os 21 fontes adaptados de core e common e as cópias inalteradas de PlatformAdapter, PlatformScreen e ScreenGraphics do NeoForge 1.21.1. O Fabric Loader 0.20.1 entrou apenas no classpath de compilação. Os leitores Fabric e NeoForge foram excluídos do JAR. A tarefa lab17 executou a sonda diretamente do artefato remapeado e passou. O JAR contém 80 classes em versão 61, sem entradas duplicadas. Ele mantém o identificador examplemod e não é uma distribuição do MC Mod Downloader.

Evidências locais em `build/f67` (ignoradas pelo Git). O exemplo está em `stock.jar` e a sonda em `mdk-lab/build/libs/examplemod-1.0.jar`. Com o laboratório preservado, repetir da raiz com `./build/f67/mdk-lab/gradlew.bat -p build/f67/mdk-lab --no-configuration-cache --console=plain --max-workers=3 -I ../combine.gradle build lab17`. O script e os fontes experimentais não acompanham um checkout novo. Os comandos do MDK original estão no contexto técnico.

A matriz original passou em testMatrix e build. A repetição forçada das quatro tarefas test registrou 251 aprovações e duas omissões por NeoForge e 89 aprovações e uma omissão no Fabric. Não houve execução do cliente ou servidor Forge, validação visual, login, download de mods ou instalação em jogo.
