# F3 — Instalação pelo Modrinth

Em 29/12/2026, no Windows 11, o cliente de laboratório instalou Create 6.0.10 ausente e também atualizou uma instalação de 6.0.9. Nos dois cenários houve retorno ao servidor dedicado e entrada no mundo após reiniciar. Na atualização, o rollback restaurou o SHA-512 original do 6.0.9. O [guia do mod](../mod/README.md) descreve a operação e o [contexto técnico](harness/mc-mod-downloader.md) registra protocolos, limites e decisões.

## Evidências por cenário

| Cenário do [plano](validacao.md) | Resultado e alcance |
| --- | --- |
| V01 | Cliente real sem Create identificou 6.0.10. Revisão do projeto `LNytGWDc`, versão `UjX6dr61`, transferência do CDN e instalação após encerramento. Logs locais `build/f3/client.log`, `restart2.log` e `server.log`. |
| V02 | Cliente real com 6.0.9 revisou a atualização e o backup antes de instalar. JUnit simulou 6.0.11 → 6.0.10 com JARs de teste, incluindo preparação e recusa de alterações após a revisão. A reversão por requisito de servidor não foi testada em jogo. |
| V03 | No retorno, as versões coincidiram e o login prosseguiu. O mod visual adicional foi exercitado com inventário e JAR de teste. |
| V04 | O servidor carregou Create, Flywheel e Ponder, publicou só Create e registrou exclusões. JUnit cobriu regras, exceções e lados. |
| V05 | Os controles INTERRUPTED, LONG_NAMES, UNSUPPORTED e MATCH passaram em `build/f3/controls.log`. Os dois últimos observaram intenção de login em loopback. |
| V06 | Cancelamento antes de baixar nas duas rodadas. Na atualização, o teste conferiu os arquivos ativos e a ausência de agendamento. JUnit contou zero transferências antes da aprovação. |
| V07 | Grafo transitivo, ciclos, conflitos, lados, dependências obrigatórias, opcionais, embutidas e regressão JEI em JUnit. O arquivo real trouxe Ponder e Flywheel em um único download. Dependências externas transitivas usaram respostas simuladas. |
| V08–V10 | JUnit rejeitou identidade, versão interna, loader, seleção ambígua, arquivos externos, caminhos, redirecionamentos e hashes divergentes. Cobriu HTTP 429, interrupção e transferência truncada. |
| V11 | JUnit com subprocessos, JAR bloqueado, duas JVMs, colisão, alteração do inventário, junction e interrupções simuladas no diário. No laboratório, recuperação de um lote real pendente, nova atualização automática e restauração pelo JAR empacotado. |
| V12 | Na rodada final, o servidor publicou uma exigência às 21h43min33s. O cliente encerrou às 21h43min59s. Após a troca e o reinício, confirmou a versão carregada e consultou novamente às 21h44min40s. O servidor registrou a entrada às 21h44min43s e o cliente passou de 20 ticks no mundo às 21h44min45s. |

O build final executou 92 casos de teste, com 91 aprovados e um omitido por falta de privilégio para criar link simbólico nativo. A verificação de junction do Windows passou. O JAR inclui cliente, servidor, instalador e traduções, sem classes de teste. Logs da rodada final em `build/f3/final-build.log`, `final-server.log`, `final-upgrade.log`, `final-restart.log` e `final-restore.log`.

## Reprodução em laboratório

Use PowerShell 7, JDK 21, sessão gráfica e a raiz do projeto. Requer acesso à API e ao CDN do Modrinth mesmo com Gradle offline. Use somente o servidor descartável [preparado para F0](../poc/README.md) com EULA aceita pelo operador, em `127.0.0.1:25585`, sem autenticação externa, RCON ou query. O mundo usado é `f3-world`. Não exponha esse servidor à rede. A automação [InstallSmoke](../mod/src/smoke/java/dev/mcmoddownloader/smoke/InstallSmoke.java) pertence apenas ao ambiente de desenvolvimento e confirma o arquivo de referência pelo projeto, versão e SHA-512.

Primeiro execute os testes. Os controles reutilizam o [cliente de teste F2](fase-2.md).

```powershell
./mod/gradlew.bat -p mod --offline --console=plain test build
./mod/gradlew.bat -p mod --offline --console=plain -PdiagnosticSmoke=controls runClient
```

Para o ensaio com ausência, prepare uma pasta de cliente nova. Para atualização, coloque nela somente o [Create 6.0.9](https://modrinth.com/mod/create/version/n7NADxiG) em `mods/create-1.21.1-6.0.9.jar` antes de iniciar o cliente. O hash aceito está fixado no teste. No primeiro terminal, prepare a regra e inicie o servidor.

```powershell
$ErrorActionPreference = 'Stop'
$s = 'build/f0/server'
$c = 'build/f3/client'
$rule = "$s/config/mcmoddownloader.properties"
if ((Test-Path $c) -or (Test-Path $rule) -or (Test-Path "$s/stop-f3")) { throw 'Reserve uma área de teste sem colisões' }
$sha = '11cc8fc049d2f67f6548c7abfada6b82a3adb5c7ca410a742de04bbca76e03862c518721b88d806f6e6d768a4d68531fdb903a85859b25d1484d550cc7bafd4b'
if ((Get-FileHash "$s/mods/create-1.21.1-6.0.10.jar" -Algorithm SHA512).Hash -ne $sha -or
    @(Get-ChildItem "$s/mods" -File).Count -ne 1) { throw 'Confira a fixture de F0' }
New-Item -ItemType Directory "$c/mods" | Out-Null
@('version:3955','onboardAccessibility:false','lang:pt_br') | Set-Content -Encoding utf8 "$c/options.txt"
'create=required_both@6.0.10' | Set-Content -Encoding utf8 $rule
./mod/gradlew.bat -p mod --offline --console=plain -PinstallSmoke runServer
```

No segundo terminal, após `Publishing 1 confirmed multiplayer requirements`, execute o cliente. O teste cancela a primeira revisão, repete a consulta, confirma o lote e encerra. Aguarde `APPLIED` antes da segunda execução. O servidor encerra após 5.000 ticks ou ao receber o sinal local.

```powershell
$c = 'build/f3/client'
$jar = 'mod/platforms/neoforge-1.21.1/build/libs/mc-mod-downloader-0.1.0-dev-mc1.21.1-neoforge-21.1.269.jar'
./mod/gradlew.bat -p mod --offline --console=plain -PinstallSmoke runClient
if ($LASTEXITCODE) { throw 'Falha no cliente' }
java -cp $jar dev.mcmoddownloader.install.Swap status $c
# Após APPLIED, confira o hash do único arquivo ativo e o backup, se houver.
Get-ChildItem "$c/mods" -File | Get-FileHash -Algorithm SHA512
./mod/gradlew.bat -p mod --offline --console=plain -PinstallSmoke runClient
New-Item -ItemType File build/f0/server/stop-f3
# Após fechar o cliente, teste a restauração.
java -cp $jar dev.mcmoddownloader.install.Swap rollback $c
java -cp $jar dev.mcmoddownloader.install.Swap status $c
Get-ChildItem "$c/mods" -File | Get-FileHash -Algorithm SHA512
```

Confira `joined the game` no servidor, `entered world` no cliente e `ROLLED_BACK` após desfazer. Compare o conjunto restaurado com o inicial. Guarde em outra pasta de laboratório apenas a regra e o sinal criados para o teste antes de reutilizar F0.

## Limites

O ensaio usou classes de desenvolvimento do mod, JARs reais de Create e um servidor dedicado local. Não testou autenticação online, proxies, launcher externo, instalação do mod empacotado em outro perfil, outros sistemas operacionais ou queda de energia. O bloqueio do cliente começa no construtor do mod, depois da descoberta inicial do NeoForge. O auxiliar aguarda a liberação e o cliente recusa estados intermediários ou trocas detectadas durante a partida. Processos externos que ignoram o bloqueio ainda podem interferir. O jogador deve aguardar a conclusão antes de reabrir a instância.

A verificação estática não atesta a segurança de código de terceiros. O servidor escolhe os requisitos e a revisão mostra os IDs do catálogo para conferir a origem. O instalador nunca inicia os JARs baixados. Eles serão carregados pelo NeoForge no próximo início. Os dados da operação, incluindo o endereço de retorno, backups e arquivos preparados, permanecem na instância. Ainda não há limpeza automática nem interface gráfica para desfazer uma instalação.


## Compatibilidade com modpacks NeoForge 1.21.1 (FML 4)

Em modpacks grandes, o inventário físico pode conter JARs de bibliotecas, provedores de linguagem, wrappers Jar-in-Jar e originais transformados por Connector/Roxy. Os IDs ativos e as versões resolvidas pelo carregador não são necessariamente iguais aos declarados nos JARs originais. A validação estática continua sendo a regra; os alvos NeoForge mais recentes e Fabric mantêm seus leitores próprios.

- Para FML 4, tratar intervalos Maven como o carregador, incluindo wildcard, tipos de dependência em maiúsculas, caminhos Jar-in-Jar válidos, bibliotecas sem IDs e seleção de um candidato embutido que satisfaça todos os intervalos. Não adivinhar entre candidatos distintos, nem permitir sobreposição parcial, troca implícita de mod preservado ou atribuir um ID ao arquivo errado.
- Em sincronização de servidor **somente aditiva**, capturar no início bem-sucedido do cliente o inventário e dependências reais do carregador e os SHA-512 de todos os arquivos locais. O caminho alternativo é permitido apenas com o mesmo inventário e todos os arquivos originais intactos, para novos mods NeoForge diretos sem transformadores, provedores, Fabric ou JARs embutidos. Verificar as dependências dos novos mods e as restrições dos mods já carregados relacionadas a novos IDs; recusar reordenação de mods existentes. Trocas, remoções e alterações de descoberta continuam exigindo a validação completa.
- Consultar a identidade dos arquivos preservados no endpoint oficial POST /v2/version_files em lotes de até 32 hashes; conferir cada chave e a identidade SHA-512, sem autorizar os arquivos preservados como downloads. Nomes de arquivos já existentes com espaços não precisam obedecer à regra mais estrita de destino de novos downloads; as regras do download, SHA-512, preparação, journal, trava, backup e troca após encerramento permanecem.
- A validação de metadados não garante compatibilidade funcional de qualquer código em tempo de execução. Homologar com uma instância real, comparar os hashes e confirmar a carga após a troca antes da implantação.
