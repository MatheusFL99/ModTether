# F4 — Gerenciador dentro do Minecraft

O gerenciador de [R05](requisitos.md) permite instalar e trocar versões sem entrar em servidor e sincronizar requisitos pela lista salva. O [guia do jogador](../mod/README.md) apresenta as telas. As evidências desta página sustentam a conclusão da F4 no [roteiro](roteiro.md).

## Regressão do menu no NeoForge

O ModTether divide a linha visível de **Mods** do NeoForge ou do Better ModList. Identifica o botão pela chave de tradução principal, mesmo com uma contagem anexada ao texto. Quando a linha já está dividida, usa a de **Realms** se estiver visível e livre. Antes de desenhar o menu, acompanha a posição do botão escolhido e reaplica a divisão se a largura voltar a 200. Cada botão ocupa 98 unidades, com quatro de intervalo.

Para reproduzir o caso da captura do Create+, prepare o [cliente isolado](../mod/README.md) e execute `./mod/gradlew.bat -p mod --offline --console=plain -Psmoke :neoforge-1.21.1-268:runClient`. O [ensaio](../mod/src/smoke/java/dev/mcmoddownloader/smoke/ClientSmoke.java) oculta o botão original dez unidades acima do substituto visível, restaura a largura de 200 do substituto e desloca a linha duas unidades para cima. No quadro seguinte, verifica larguras, alinhamento, intervalo e interseções com outros controles visíveis. Abre o gerenciador por coordenadas e volta ao título. Repita com `:neoforge-1.21.1:runClient` para o patch 21.1.269.

### Verificação no Create+ em 01/01/2027

No cliente do [servidor dedicado local](fase-3.md#create-em-servidor-dedicado-local), a captura `build/world-lab/return.png` mostrou **Mod manager** sobre **Realms** e **Mods**. A medição em 854 × 480 confirmou que o Better ModList 21.1.5 mantinha o botão original oculto em Y=158 e criava o visível em Y=168. O ensaio anterior aceitava o par com o botão oculto. Com a correção, **Mods** e **Mod manager** ficaram em Y=168, com **Realms** em Y=144.

No Prism, com Create+ e NeoForge 21.1.268, redimensionamos a mesma janela em sequência para 854 × 480, 640 × 480, 1024 × 576, 1280 × 720, 1600 × 900 e novamente 854 × 480. As escalas automáticas foram 2 e 3. Em cada etapa, a sonda verificou os retângulos dos controles visíveis e o destino de cada coordenada de interface em **Realms**, **Mods** e **Mod manager** antes de abrir as telas e após cada retorno. Os cliques centrais abriram **Mods** e o gerenciador. O teste interceptou a abertura de Realms antes de entrar no serviço. O aviso do Quark continua visível sobre parte da borda dos botões, sem capturar cliques.

Evidências locais em `build/menu-lab/`: `baseline.png`, `layout.log`, `checks.txt`, `check-*.png`, `MenuProbe.java`, `smoke.log` e `regression.log`. A sonda é exclusiva da cópia descartável e fica fora do JAR distribuído.

## Ensaio de V13 em 29/12/2026

Windows 11, Minecraft 1.21.1, NeoForge 21.1.269, Java 21 e classes de desenvolvimento. O [teste gráfico](../mod/src/smoke/java/dev/mcmoddownloader/smoke/ManagerSmoke.java) usou os botões reais do cliente e o serviço do Modrinth. O teste só confirma um lote de um arquivo se a revisão mostrar o projeto `LNytGWDc`, a versão esperada e o SHA-512 fixado.

| Etapa | Resultado observado |
| --- | --- |
| Explorar em pt-BR | Busca por Create, seleção da versão `n7NADxiG` (6.0.9), cancelamento da primeira revisão e nova confirmação. Pasta ativa inalterada até sair. Estado `APPLIED` e hash do JAR conferido. Log local `build/f4/install.log`. |
| Instalados em en-US | 6.0.9 carregada e exibida. Consulta por hash e seleção de `UjX6dr61` (6.0.10). Cancelamento, repetição e confirmação com backup. Após a saída, `APPLIED`, um único JAR ativo com o hash de 6.0.10 e backup com o hash de 6.0.9. Log `build/f4/upgrade.log`. |
| Reinício em en-US | 6.0.10 carregada e exibida. Nova busca da mesma versão recusada na revisão sem alteração do estado ou dos arquivos. Log `build/f4/client.log`. As duas transações do catálogo geraram recibos sem endereço de servidor. |
| Consulta manual | [Controles em loopback](../mod/src/smoke/java/dev/mcmoddownloader/smoke/DiagnosticControls.java) com manifesto vazio e sem extensão mantiveram o diagnóstico aberto sem login. Os quatro controles convencionais de F2 também passaram. Log `build/f4/controls.log`. |

Os testes JUnit com respostas simuladas cobrem filtros de busca, paginação após descarte de sugestões, origem, compatibilidade, integridade, projeto divergente, duplicatas, IDs diretos, dependências, progresso por arquivo e interrupção antes da transferência. O [histórico](historico.md) registra o resultado final. O ensaio gráfico foi incremental. A busca e a instalação inicial ocorreram antes dos ajustes finais de paginação e validação de IDs. A última separação de versões exclusivas de jogo individual foi verificada em JUnit.

## Reprodução

Use PowerShell 7 na raiz com JDK 21, sessão gráfica e dependências em cache. A busca e a transferência precisam de acesso à API e ao CDN do Modrinth. Reserve uma instância descartável vazia. Nenhum servidor dedicado precisa ser iniciado.

```powershell
$ErrorActionPreference = 'Stop'
$c = 'build/f4/client'
$jar = 'mod/platforms/neoforge-1.21.1/build/libs/mc-mod-downloader-0.1.0-dev-mc1.21.1-neoforge-21.1.269.jar'
if (Test-Path $c) { throw 'Reserve uma área F4 nova' }
New-Item -ItemType Directory "$c/mods" | Out-Null
@('version:3955','onboardAccessibility:false','lang:pt_br') | Set-Content -Encoding utf8 "$c/options.txt"
./mod/gradlew.bat -p mod --offline --console=plain test build
if ($LASTEXITCODE) { throw 'Falha no build' }
./mod/gradlew.bat -p mod --offline --console=plain -PmanagerSmoke runClient
if ($LASTEXITCODE) { throw 'Falha no cliente' }
java -cp $jar dev.mcmoddownloader.install.Swap status $c
Get-ChildItem "$c/mods" -File | Get-FileHash -Algorithm SHA512
```

Aguarde `APPLIED` antes de reabrir. Compare o hash ativo com a constante `OLD` do teste. Troque apenas a linha de idioma de `options.txt` do laboratório para `lang:en_us`. Repita o comando do cliente e as verificações de estado e hash. Confirme `NEW` no arquivo ativo e `OLD` em `.mcmoddownloader/transactions/<id>/backup/`. Na terceira execução do cliente, confira os marcadores `loaded and listed Create 6.0.10` e `duplicate rejected`. Se o catálogo ou a ordem dos resultados mudar, revise as fixtures antes de repetir. Não amplie a autorização automática para outros arquivos.

Para os seis controles, prepare o [cliente de F2](fase-2.md) e execute `./mod/gradlew.bat -p mod --offline --console=plain -PdiagnosticSmoke=controls runClient`. Confira os quatro marcadores da F2 e os dois novos, `INSPECT_MATCH` e `INSPECT_UNSUPPORTED`.

## V13 — Ações locais em 29/12/2026

O [ensaio de gestão local](../mod/src/smoke/java/dev/mcmoddownloader/smoke/LocalModsSmoke.java) foi executado com uma cópia conferida do Create 6.0.10 em `build/f4-local/client`. As telas de desenvolvimento foram abertas pelo menu principal. As ações locais não consultam o Modrinth. O jogo e outros mods ainda podem realizar suas próprias consultas de rede.

| Rodada | Resultado observado |
| --- | --- |
| `disable` em pt-BR | Fixação bloqueou a troca de versão e a remoção. O primeiro cancelamento preservou arquivos e diário. Nova confirmação deixou o lote em `WAITING` com o JAR ativo até a saída. |
| `enable` em en-US | Create ausente no loader e presente em Instalados, desativado e fixado. A ativação reutilizou o arquivo local. |
| `remove` em en-US | Create 6.0.10 carregado e ainda fixado. Desafixar liberou troca e remoção. Cancelamento preservou os inventários e o diário. A segunda revisão foi confirmada. |
| `verify` em en-US | Create ausente no loader e na lista, sem JAR ativo ou desativado. As três transações chegaram a `APPLIED` e os três backups conferiram com o hash original. |
| Restauração | Com o cliente encerrado, a CLI do JAR empacotado desfez a remoção. Estado `ROLLED_BACK` e SHA-512 original conferidos. |

Logs locais em `build/f4-local/{disable,enable,remove,verify}.log`. Os testes de [inventário](../mod/src/test/java/dev/mcmoddownloader/install/LocalModsTest.java), [transação](../mod/src/test/java/dev/mcmoddownloader/install/SwapLocalTest.java) e [instalação](../mod/src/test/java/dev/mcmoddownloader/install/InstallationTest.java) complementam o ensaio com dependências, remoção de arquivo desativado, versões fixadas nos dois fluxos, arquivos pessoais, conflitos e recuperação. A gravação da fixação por arquivo temporário e o ajuste do tamanho máximo do diário foram validados na suíte final após o ensaio gráfico.

### Reproduzir as quatro rodadas

Na raiz, com PowerShell 7, JDK 21 e a área de teste nova, use o arquivo obtido no primeiro ensaio desta página. Não copie uma instalação pessoal. A automação confere nome, hash, estado e inventário antes de confirmar qualquer alteração.

```powershell
$ErrorActionPreference = 'Stop'
$c = 'build/f4-local/client'
$jar = 'mod/platforms/neoforge-1.21.1/build/libs/mc-mod-downloader-0.1.0-dev-mc1.21.1-neoforge-21.1.269.jar'
$source = 'build/f4/client/mods/create-1.21.1-6.0.10.jar'
$hash = '11cc8fc049d2f67f6548c7abfada6b82a3adb5c7ca410a742de04bbca76e03862c518721b88d806f6e6d768a4d68531fdb903a85859b25d1484d550cc7bafd4b'
if ((Test-Path $c) -or (Get-FileHash $source -Algorithm SHA512).Hash -ne $hash) { throw 'Confira a área e a fixture' }
New-Item -ItemType Directory "$c/mods" | Out-Null
Copy-Item -LiteralPath $source -Destination "$c/mods"
@('version:3955','onboardAccessibility:false','lang:pt_br') | Set-Content -Encoding utf8 "$c/options.txt"
./mod/gradlew.bat -p mod --offline --console=plain test build
if ($LASTEXITCODE) { throw 'Falha no build' }
./mod/gradlew.bat -p mod --offline --console=plain -PlocalModsSmoke=disable runClient
java -cp $jar dev.mcmoddownloader.install.Swap status $c
```

Exija `BUILD SUCCESSFUL` e o marcador `F4 local smoke` da rodada. Aguarde `APPLIED` antes de cada nova execução. Mude a linha de idioma do cliente de laboratório para `lang:en_us` e repita os dois últimos comandos com `enable`, depois `remove` e por último `verify` no lugar de `disable`. Com o cliente fechado, confira os backups e restaure o último lote.

```powershell
Get-ChildItem "$c/.mcmoddownloader/transactions/*/backup/*.jar" | Get-FileHash -Algorithm SHA512
java -cp $jar dev.mcmoddownloader.install.Swap rollback $c
java -cp $jar dev.mcmoddownloader.install.Swap status $c
Get-ChildItem "$c/mods" -File | Get-FileHash -Algorithm SHA512
```

## V13 — Dependências, atualizações e fila em 30/12/2026

O [ensaio gráfico](../mod/src/smoke/java/dev/mcmoddownloader/smoke/BatchSmoke.java) usou o cliente de desenvolvimento com uma cópia do Create 6.0.9 e somente o plano e o estado da primeira instalação do catálogo. A consulta utilizou o Modrinth real. O teste não aciona **Baixar e instalar**.

| Caminho | Resultado observado em pt-BR e en-US |
| --- | --- |
| Instalados | A tela de dependências exibiu as declarações de Create. O teste cancelou a consulta de atualizações, repetiu com consentimento e encontrou uma publicação posterior do projeto `LNytGWDc`, Create 6.0.10. |
| Downloads | O teste reuniu a troca do Create e o projeto Jade `nvQzSEkH` em uma revisão de dois arquivos com indicação do original do Create para backup. Cancelou, abriu o histórico, repetiu a revisão e cancelou novamente. |
| Histórico | O teste abriu o registro aplicado importado do laboratório e conferiu o hash anterior. Retirou o Create da fila e confirmou que sobrou uma escolha. O inventário, os diários e o estado da instância permaneceram iguais. |

Os [testes de lote](../mod/src/test/java/dev/mcmoddownloader/install/InstallationBatchTest.java) usam respostas simuladas para transferências, substituição de vários JARs, dependências compartilhadas, interrupções, timeout, retomada do arquivo com falha e adulteração dos arquivos preparados. Os [testes de atualização](../mod/src/test/java/dev/mcmoddownloader/install/UpdatesTest.java) verificam seleção estável, falhas parciais, prazos, bloqueio após HTTP 429 e exclusão de arquivos fixados e desativados. A troca após a saída com múltiplos arquivos e a restauração são exercitadas com JVMs auxiliares em [SwapTest](../mod/src/test/java/dev/mcmoddownloader/install/SwapTest.java).

### Reproduzir a revisão de dois projetos

Prepare o laboratório de F3 com o JAR de Create 6.0.9 e complete a instalação inicial desta página para obter o diário. Em PowerShell 7, na raiz, use JDK 21 e um diretório novo. Se a busca ou o catálogo mudar, confira os IDs e as versões da fixture.

```powershell
$ErrorActionPreference = 'Stop'
$c = 'build/f4-batch/client'
$source = 'build/f3/create-1.21.1-6.0.9.jar'
$hash = '8b3b3d9b6874f31a538add81390dff26b5f9475da6349dc52fc20dbde802edfc32ead511e12291198591574d42605f916f1acbadc2437056eea615d8586bf7cf'
$receipt = @(Get-ChildItem build/f4/client/.mcmoddownloader/transactions/*/catalog.json | Where-Object { (Get-Content $_ -Raw | ConvertFrom-Json).files[0].sha512 -eq $hash })
if ((Test-Path $c) -or $receipt.Count -ne 1 -or (Get-FileHash $source -Algorithm SHA512).Hash -ne $hash) { throw 'Confira a área e as fixtures' }
$old = $receipt[0].Directory
$tx = "$c/.mcmoddownloader/transactions/$($old.Name)"
New-Item -ItemType Directory -Path "$c/mods",$tx | Out-Null
Copy-Item -LiteralPath $source -Destination "$c/mods"
Copy-Item -LiteralPath "$old/plan","$old/state" -Destination $tx
@('version:3955','onboardAccessibility:false','lang:pt_br') | Set-Content -Encoding utf8 "$c/options.txt"
./mod/gradlew.bat -p mod --offline --console=plain -PbatchSmoke runClient
```

Exija `BUILD SUCCESSFUL` e o marcador `F4 batch smoke`. Altere somente o idioma em `build/f4-batch/client/options.txt` para `lang:en_us` e repita o comando do cliente. As capturas em `build/f4-batch/client` são substituídas na próxima execução.

## Regressão do Create Tracks

No NeoForge 21.1.268, comparar a busca de `Create Tracks+` com os projetos `Create: Tracks` e `Create: Tracks+`. Apenas o segundo deve corresponder. Uma segunda correspondência equivalente deve bloquear a escolha automática. Em Servidores, comparar uma declaração atendida com uma rejeição por `tracks` no mesmo endereço e porta. Exibir a ausência observada separadamente e removê-la após login ou nova rejeição sem ausências.

O ensaio local usou a versão de exemplo `qUDRhHla` (1.0.6b7) do projeto `E8eHF2Yl`, respostas gravadas do Modrinth, inventário simulado e cópias de Create 6.0.10, Aeronautics 1.3.3, Sable 2.0.7 e Connector. A recuperação e a fila prepararam somente o JAR do Tracks+, com SHA-512 conferido e arquivos ativos intactos. A sonda local em `build/TracksProbe.java` não agenda a instalação. O ensaio não cobre login, reinício ou a interface gráfica. As regressões automatizadas estão em `ModrinthCatalogTest`, `InstallationTest` e `ConnectionFailuresTest`.

Em 21.1.269 o cliente gráfico em pt-BR recebeu uma rejeição sintética por `tracks:sync`, encontrou o projeto com `+` e um arquivo `tracks_plus-` no catálogo real e restaurou a tela original ao cancelar. Para reproduzir com Java 21 e o cache preparado, use uma pasta de laboratório nova. Confirme o marcador `Tracks smoke: found Create: Tracks+ and restored original without downloading`.

```powershell
New-Item -ItemType Directory build/tracks-recovery/client
@('version:3955','onboardAccessibility:false','lang:pt_br') | Set-Content -Encoding ascii build/tracks-recovery/client/options.txt
./mod/gradlew.bat -p mod --offline --console=plain -PmissingSmoke=tracks :neoforge-1.21.1:runClient
```

### Create+ completo em servidor local

O laboratório `build/tracks-full/` usa Minecraft 1.21.1, NeoForge 21.1.268 e Java 21. O servidor dedicado é uma cópia do [laboratório de F3](fase-3.md#create-em-servidor-dedicado-local) com mundo novo em `127.0.0.1:25594`, autenticação online desativada, sem RCON ou query. Os 125 JARs do pack de servidor receberam ModTether e `tracks_plus-1.0.6b7.jar`. Para reproduzir a divergência, a única declaração em `config/mcmoddownloader.properties` é `create_ultimate_factory=required_both@2.2.4`. O servidor registrou 221 mods carregados e um requisito publicado.

Cada cliente começa com os 175 JARs do Create+ Beta 2 conferidos por SHA-512 contra o inventário da F3, mais ModTether e uma sonda de interface separada. A sonda aciona controles em inglês e salva capturas. As instâncias usam perfil offline de teste, sem iniciar o Prism. A instalação só é confirmada para um único arquivo do projeto `E8eHF2Yl`, versão `qUDRhHla`, com o SHA-512 esperado. A consulta dos hashes do laboratório ao Modrinth teve autorização explícita para as duas rodadas.

1. **Servidores** — entrar sem Tracks+, abrir o erro original após a rejeição e consultar o servidor salvo na mesma sessão. A captura `queue/servers.png` mostra uma ausência por canais com versão desconhecida e, separadamente, Ultimate Factory 2.2.4 atendido.
2. **Fila** — em Explorar, buscar `Create Tracks+`, escolher `Create: Tracks+`, adicionar a versão 1.0.6b7 à fila e revisar por Downloads. As capturas `queue/search.png`, `queue/versions.png` e `queue/review.png` registram a seleção e o lote de um arquivo.
3. **Recuperação** — em outra cópia sem Tracks+, entrar no mesmo servidor e usar a busca da tela de ausência. Conferir o título, o arquivo e a revisão antes de instalar.

Os logs `c1.log` e `q1.log` registraram as rejeições reais dos canais `tracks:select_track_tuning_mode`, `tracks:open_tuning_screen` e `tracks:request_open_tuning`. A tela agrupou os três em um mod. Em `connection/found.png`, a busca identificou `Create: Tracks+` de ChiyahaRe. Cada revisão levou a uma transferência de 613.537 bytes. Em ambas as pastas, `waiting.txt` registra os 177 arquivos intactos antes de sair. Após `APPLIED`, a comparação de `before.csv` com `connection-check.csv` e `queue-check.csv` encontrou somente a adição de `tracks_plus-1.0.6b7.jar`, com SHA-512 igual ao do servidor.

Após o reinício em novas JVMs, os dois clientes passaram de 281 para 282 mods carregados. O log dedicado `server-4860.log` confirmou os logins às 22:13:12 pela recuperação e às 22:14:53 pela fila em 01/01/2027. Nas duas cópias, `applied.txt`, `passed.txt` e `world.png` registram a aplicação e a entrada no mundo com Tracks+ 1.0.6b7, conexão ativa e chunk carregado no tick 161 do jogador. A nova conferência dos 178 JARs após a saída preservou os 177 originais em cada cópia. O teste não determinou a versão usada pelo servidor externo nem a exceção que gerou a mensagem genérica original da fila.

### Identificação automática da versão em 02/01/2027

A branch `feat/automatic-server-versions` acrescenta o inventário de referência ao status, separado das exigências administrativas. O cliente cruza apenas os IDs apontados pelo NeoForge na rejeição da conexão. Sem dados exatos, mantém o caminho anterior de busca manual; nenhum mod desconhecido passa a ser obrigatório por estar no inventário.

Repetimos o ensaio em `build/tracks-auto/`, NeoForge 21.1.268, Java 21, servidor dedicado em loopback `127.0.0.1:25595`, mundo descartável, autenticação offline, sem RCON/query. A única regra administrativa permaneceu `create_ultimate_factory=required_both@2.2.4`. A consulta real pelo status (`Check.java`, `status.txt`) leu uma exigência e 196 referências, incluindo `tracks` 1.0.6b7 com o SHA-512 correspondente ao arquivo do servidor. O inventário não acrescentou nenhuma exigência automática.

| Cenário | Evidência observada |
| --- | --- |
| Rejeição e detecção exata | `connection/rejected.png`, `flow.log`: 1.0.6b7, hash e botão Review installation antes de consultar o catálogo. |
| Revisão e download real | `connection/review.txt`: projeto E8eHF2Yl, versão qUDRhHla, JAR de 613.537 bytes e SHA-512 idêntico. Diário APPLIED. |
| Servidores | `queue/servers.txt`: Tracks+ ausente, versão do servidor 1.0.6b7; Ultimate Factory 2.2.4 atendido, em seção separada. |
| Fila | `queue/review.txt`, `flow.log`: revisão e instalação de um arquivo; diário APPLIED. |
| Retorno após reiniciar | Ambos os `passed.txt` registram mundo minecraft:overworld, chunk carregado, conexão com Tracks+ 1.0.6b7 e 161 ticks. O log do servidor confirma os dois logins às 02:12:03 e 02:13:42. |

Cada cliente começou com 177 JARs. Recalculamos os SHA-512 após os logins: os 177 permanecem idênticos e apenas `tracks_plus-1.0.6b7.jar` foi adicionado (178 JARs). O SHA-256 do candidato NeoForge 21.1.268, idêntico nos três ambientes e no build, é `6e1af2f4b1090fc599b3c54d5f050d1246fa6c64452d3bf787403b510d49a37c`. Às 02:16:39, encerramos graciosamente o servidor do ensaio, com salvamento de todas as dimensões e liberação da porta.

A matriz local (`build/exact-matrix.log` e os XML JUnit dos quatro alvos) apresentou 992 aprovados, 27 ignorados, zero falhas e zero erros. Os testes gráficos de recuperação desta rodada são do NeoForge 21.1.268; não homologam o mesmo fluxo de tela nas demais plataformas. Revisão independente anterior à retomada sem achados acionáveis. O teste foi feito diretamente pelo Java, sem novo ensaio de reabertura pelo Prism ou login online. A versão local continua com o número da base beta.3, mas **não é o artefato beta.3 publicado**. Não houve commit, publicação nem alteração no servidor externo.

## V13 — Servidores salvos em 30/12/2026

A [automação do cliente](../mod/src/smoke/java/dev/mcmoddownloader/smoke/ServersSmoke.java) usa a lista salva de uma instância descartável, pelo caminho **Gerenciador → Servidores**. O servidor dedicado de F0 usa a porta `127.0.0.1:25585` e um mundo separado. O cliente e o servidor usam classes de desenvolvimento, Minecraft 1.21.1 e NeoForge 21.1.269. O consentimento do ensaio é restrito ao arquivo real do Create 6.0.10 com projeto `LNytGWDc`, versão `UjX6dr61` e SHA-512 fixo.

| Etapa | Evidência |
| --- | --- |
| Controles locais | Dez cenários passaram em `build/f4-servers/controls2.log`. Os quatro de conexão convencional permaneceram funcionais. Os seis manuais cobriram lista vazia, ausência de extensão, resposta interrompida, plataforma incompatível, hashes parciais e a alternância entre diferenças e todos os requisitos. |
| Comparação e revisão | O servidor publicou apenas Create. Em pt-BR a versão local era 6.0.9. Em en-US o mod estava ausente. Os dois clientes repetiram a consulta, cancelaram a primeira revisão e conferiram o diário e a pasta ativa sem alterações. A lista mostrou um requisito e uma diferença. |
| Sincronização | Uma nova seleção e confirmação levou a `WAITING` com arquivos ativos intactos até sair. Após a saída, ambos chegaram a `APPLIED` com um único JAR de 6.0.10. Conferidos hashes, recibo, endereço e backup de 6.0.9 na atualização. |
| Retorno | Após nova consulta confirmada, o servidor registrou entradas às 01h55min28s e 01h56min39s. Cada cliente permaneceu mais de 20 ticks no mundo com Create 6.0.10 carregado. |
| Nova comparação | Em outra abertura em cada idioma, a lista salva exibiu um requisito e zero diferenças. A tela mostrou a versão correspondente sem oferecer download, repetir o convite ou entrar no servidor. |

Logs em `build/f4-servers/server.log` e `build/f4-servers/{pt_br,en_us}-{install,return,check}.log`. Capturas nos diretórios de cada idioma. Na criação do mundo, o servidor de laboratório registrou `No key layers in MapLike[{}]` ao ler a configuração vazia do gerador plano. O servidor concluiu a inicialização e aceitou ambas as conexões.

### Reprodução da sincronização manual

Use PowerShell 7, JDK 21 e a raiz do projeto. Requer sessão gráfica, acesso à API e ao CDN do Modrinth e o [servidor de teste de F0](../poc/README.md) com EULA já aceita pelo operador. A porta deve estar disponível. Use o JAR de teste de 6.0.9 da [F3](fase-3.md) e reserve a área de teste e o mundo novos. Não use um perfil pessoal.

```powershell
$ErrorActionPreference = 'Stop'
$lab = 'build/f4-servers'
$s = 'build/f0/server'
$rule = "$s/config/mcmoddownloader.properties"
$old = 'build/f3/create-1.21.1-6.0.9.jar'
$shaOld = '8b3b3d9b6874f31a538add81390dff26b5f9475da6349dc52fc20dbde802edfc32ead511e12291198591574d42605f916f1acbadc2437056eea615d8586bf7cf'
$shaNew = '11cc8fc049d2f67f6548c7abfada6b82a3adb5c7ca410a742de04bbca76e03862c518721b88d806f6e6d768a4d68531fdb903a85859b25d1484d550cc7bafd4b'
if ((Test-Path $lab) -or (Test-Path $rule) -or (Test-Path "$s/stop-f4") -or (Test-Path "$s/f4-world")) { throw 'Reserve um laboratório novo' }
if ((Get-FileHash $old -Algorithm SHA512).Hash -ne $shaOld -or
    (Get-FileHash "$s/mods/create-1.21.1-6.0.10.jar" -Algorithm SHA512).Hash -ne $shaNew -or
    @(Get-ChildItem "$s/mods" -File).Count -ne 1) { throw 'Confira as fixtures' }
if ((Get-Content "$s/eula.txt") -notcontains 'eula=true') { throw 'O operador precisa ter aceitado a EULA de F0' }
$settings = Get-Content "$s/server.properties"
foreach ($line in 'server-ip=127.0.0.1','server-port=25585','online-mode=false','enable-query=false','enable-rcon=false') {
    if ($settings -notcontains $line) { throw 'Confira o isolamento de F0' }
}
foreach ($id in 'pt_br','en_us','controls') {
    New-Item -ItemType Directory "$lab/$id/mods" | Out-Null
    $lang = if ($id -eq 'controls') { 'pt_br' } else { $id }
    @('version:3955','onboardAccessibility:false',"lang:$lang") | Set-Content -Encoding utf8 "$lab/$id/options.txt"
    if ($id -ne 'en_us') { Copy-Item -LiteralPath $old -Destination "$lab/$id/mods" }
}
./mod/gradlew.bat -p mod --offline --console=plain test build
if ($LASTEXITCODE) { throw 'Falha no build' }
./mod/gradlew.bat -p mod --offline --console=plain -PdiagnosticSmoke=serverControls runClient
if ($LASTEXITCODE) { throw 'Falha nos controles' }
New-Item -ItemType File -Path $rule -Value 'create=required_both@6.0.10'
./mod/gradlew.bat -p mod --offline --console=plain -PserversSmoke=pt_br runServer
```

No segundo terminal, aguarde `Publishing 1 confirmed multiplayer requirements`. Execute as três rodadas por idioma enquanto o servidor estiver ativo. O teste recusa um inventário ou endereço inesperado.

```powershell
$lab = 'build/f4-servers'
$jar = 'mod/platforms/neoforge-1.21.1/build/libs/mc-mod-downloader-0.1.0-dev-mc1.21.1-neoforge-21.1.269.jar'
foreach ($lang in 'pt_br','en_us') {
    foreach ($step in 'install','return','check') {
        ./mod/gradlew.bat -p mod --offline --console=plain "-PserversSmoke=$lang" runClient
        if ($LASTEXITCODE) { throw "Falha em $lang / $step" }
        if ($step -eq 'install') {
            $deadline = (Get-Date).AddSeconds(30)
            do {
                Start-Sleep -Seconds 1
                $status = java -cp $jar dev.mcmoddownloader.install.Swap status "$lab/$lang"
            } while ($status -eq 'WAITING' -and (Get-Date) -lt $deadline)
            if ($status -ne 'APPLIED') { throw "Confira o diário de $lang" }
        }
    }
}
New-Item -ItemType File build/f0/server/stop-f4
```

Exija os marcadores `F4 servers smoke` de cancelamento, agendamento, entrada no mundo e comparação final em cada idioma, as duas entradas no log do servidor e o salvamento do mundo ao encerrar. Após a parada, guarde somente a regra e o sinal criados nesta rodada na área de evidências. O servidor também tem parada de segurança após 9.200 ticks.

## Limites

A fila sem confirmação e as tentativas canceladas ou com falha duram até fechar o cliente. Os registros de trocas persistem na instância. O progresso indica o arquivo atual. A retomada durante a transferência repete o arquivo com falha desde o início. Abrir uma tentativa pelo histórico exige nova revisão. Os downloads simultâneos de vários projetos não fazem parte do fluxo, que processa os arquivos em sequência. Cada ação local continua abrangendo um JAR por vez.

O ensaio gráfico do lote voluntário foi até a revisão e o cancelamento. A transferência conjunta e a retomada foram verificadas em JUnit. A sincronização pela lista salva utilizou um servidor local sem autenticação externa, uma exigência real e os clientes de laboratório. Não foram testados perfis pessoais, proxies, autenticação online, menus alterados por outros mods ou execução por launcher externo.
