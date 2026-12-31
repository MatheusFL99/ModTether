# Reprodução da prova F0

Use PowerShell 7 no Windows, Gradle 9.2.1 e JDK 21 com `JAVA_HOME` configurado. Execute na raiz. O [relatório](../docs/fase-0.md) registra os resultados, fontes e limitações. O mod só ativa a instrumentação nas execuções Gradle configuradas. Não distribua o JAR de teste como gerenciador.

## Build e testes sem servidor

```powershell
gradle -p poc --console=plain build
./poc/Test-FileSwap.ps1
```

O build inclui `probeTest`, uma tarefa Java com 15 verificações, independente de JUnit. A primeira preparação de cliente e servidor baixa os artefatos Mojang e NeoForge. Após preencher o cache, pode-se acrescentar `--offline` ao Gradle. O script de troca usa uma pasta nova em `build/` por execução.

## Instâncias descartáveis

Para reproduzir do zero, use uma raiz de teste sem diretórios de servidor ou cliente anteriores. Não copie perfis pessoais. A execução de servidor dedicado requer aceite da [EULA do Minecraft](https://www.minecraft.net/eula) pelo operador. Só após aceitar, registre `eula=true` em `build/f0/server/eula.txt` para essa instância.

```powershell
$ErrorActionPreference = 'Stop'
if ((Test-Path build/f0/server) -or (Test-Path build/f0/client)) { throw 'Use instâncias novas.' }
New-Item -ItemType Directory -Path build/f0/server/mods,build/f0/client/mods | Out-Null
@('server-ip=127.0.0.1','server-port=25585','online-mode=false','enforce-secure-profile=false',
  'motd=F0 control','enable-rcon=false','enable-query=false','view-distance=2',
  'simulation-distance=3','generate-structures=false','spawn-protection=0','max-players=1') |
    Set-Content build/f0/server/server.properties
$ua = 'MC-Mod-Downloader/0.1-F0 (local research)'
$url = 'https://cdn.modrinth.com/data/LNytGWDc/versions/UjX6dr61/create-1.21.1-6.0.10.jar'
$expected = '11cc8fc049d2f67f6548c7abfada6b82a3adb5c7ca410a742de04bbca76e03862c518721b88d806f6e6d768a4d68531fdb903a85859b25d1484d550cc7bafd4b'
$version = Invoke-RestMethod https://api.modrinth.com/v2/version/UjX6dr61 -UserAgent $ua
if ($version.project_id -ne 'LNytGWDc' -or $version.files[0].url -cne $url -or
    $version.files[0].hashes.sha512 -ne $expected) { throw 'Artefato divergente' }
$jar = 'build/f0/create-1.21.1-6.0.10.jar'
if (!(Test-Path $jar)) { Invoke-WebRequest $url -UserAgent $ua -OutFile $jar -MaximumRedirection 0 }
$hash = (Get-FileHash $jar -Algorithm SHA512).Hash.ToLowerInvariant()
if ($hash -cne $expected) { throw 'Falha de integridade' }
$match = Invoke-RestMethod "https://api.modrinth.com/v2/version_file/${hash}?algorithm=sha512" -UserAgent $ua
if ($match.id -ne 'UjX6dr61') { throw 'Versão divergente' }
Copy-Item -LiteralPath $jar -Destination build/f0/server/mods
```

O roteiro usa o gerador padrão para evitar o aviso de camadas do mundo plano da primeira execução. O servidor de desenvolvimento usa modo offline **apenas em loopback**. Não exponha a porta nem encaminhe o tráfego. Confira a ausência de Create em `build/f0/client/mods`.

## Comparação de conexão

Em dois terminais na raiz, use o mesmo sufixo para servidor e cliente. No primeiro terminal, inicie o servidor. A primeira execução pode demorar.

```powershell
gradle -p poc --console=plain runServer > build/f0/server-run.log 2>&1
```

No segundo, aguarde `F0 server=publish` no log e mais cinco segundos para o cache de status. Inicie o cliente. Na primeira tela de acessibilidade, clique em **Continuar**. O cliente tenta entrar por Quick Play e encerra ao detectar a tela de desconexão.

```powershell
gradle -p poc --console=plain runClient > build/f0/client-run.log 2>&1
New-Item -ItemType File build/f0/server/stop-f0
```

Espere o primeiro terminal terminar. Renomeie o sinal com `Rename-Item build/f0/server/stop-f0 stopped-run`. Repita o procedimento com as combinações abaixo, inclusive a parada e a renomeação do sinal com um nome novo em cada rodada.

| Rodada | Argumentos do servidor | Log do servidor | Log do cliente |
| --- | --- | --- | --- |
| Inicial | `runServer` | `server-run.log` | `client-run.log` |
| Controle | `runServer -Pcontrol` | `server-control.log` | `client-control.log` |
| Repetição | `runServer` | `server-repeat.log` | `client-repeat.log` |

No controle, aguarde `F0 server=control`. Ao fim, execute `./poc/Test-ConnectionLogs.ps1 -Repeat`. O script verifica os logs em inglês, a ordem dos eventos e a rejeição esperada. Sem `-Repeat`, verifica só as duas primeiras rodadas. O resultado esperado é MISSING, UNSUPPORTED e MISSING, sempre antes do login.
