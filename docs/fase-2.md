# F2 — Diagnóstico antes do login

Em 29/12/2026, o cliente sem Create identificou **Create 6.0.10** no servidor dedicado real, abriu as instruções manuais e voltou à lista sem iniciar o login. A instalação automática pertence à F3. A [configuração do servidor](../mod/README.md) e o [contexto técnico](harness/mc-mod-downloader.md) descrevem o suporte da F2.

A [F6.2](fase-6.md#matriz-de-compatibilidade) preserva o anúncio da F2 e acrescenta um segundo manifesto com loader explícito quando há espaço. As evidências abaixo registram o protocolo original.

Em 02/01/2027, o status ganhou um [inventário de referência](harness/mc-mod-downloader.md#inventário-de-referência-em-02012027) independente das exigências. Ele informa a versão e a identidade do arquivo para a recuperação após rejeição. A comparação automática antes do login continua restrita às declarações administrativas.

## Evidência por cenário

| Cenário do [plano](validacao.md) | Evidência e limite |
| --- | --- |
| V01 · Ausência | Duas execuções reais do cliente pela Conexão direta. A tela mostrou Create, ausência local, 6.0.10 no servidor e instalação manual. A segunda rodada incluiu a correção de layout. Capturas locais em `build/f2/client/review.png` e `manual.png`. |
| V02 · Versão diferente | JUnit comparou 6.0.9, 6.0.11 e versões de ordenação incerta contra 6.0.10. As trocas não foram realizadas no jogo. |
| V03 · Correspondência | JUnit preservou o mod visual extra com Create 6.0.10. O controle MATCH do cliente real recebeu manifesto vazio e enviou a intenção de login ao simulador. |
| V04 · Exclusões | JUnit cobriu opcionais, lados exclusivos, desconhecidos, exceções e versões divergentes da regra. O servidor real carregou Create, Flywheel e Ponder e publicou só Create. |
| V05 · Sem extensão ou falha | Servidores simulados em loopback. UNSUPPORTED recebeu intenção de login convencional. INTERRUPTED mostrou que a verificação falhou e permitiu cancelar. JUnit também cobriu timeout, cancelamento e pacotes inválidos. |
| V06 · Cancelamento | O cliente real retornou à lista de servidores sem registro de login. A pasta de mods do cliente permaneceu vazia e o SHA-512 de Create no servidor permaneceu igual. Não há fila de downloads na F2. |

O controle LONG_NAMES verificou a rolagem e a segunda página com área de 320 × 240. A revisão independente apontou o risco de sobreposição e confirmou a correção. Nenhuma rodada efetuou autenticação ou entrada no mundo. Os testes usam as classes de desenvolvimento. Quick Play, proxies reais, servidores de outras versões e instalação externa do JAR não foram testados.

## Como reproduzir

Use a raiz do repositório, PowerShell 7, JDK 21 e uma sessão gráfica. Prepare as instâncias descartáveis descritas no [README do mod](../mod/README.md), inclusive o aceite da EULA pelo operador. O servidor usa a instância local da F1 na porta 25586, com mundo separado `f2-world`. As opções abaixo são exclusivas do cliente de laboratório da F2. Não use diretórios de jogadores. Os primeiros downloads de recursos podem exigir rede.

```powershell
./mod/gradlew.bat -p mod --console=plain test build
if ($LASTEXITCODE -ne 0) { throw 'Build falhou' }
if (!(Test-Path build/f2/client)) {
    New-Item -ItemType Directory -Path build/f2/client | Out-Null
    @('version:3955','onboardAccessibility:false','lang:pt_br') |
        Set-Content -Encoding utf8 build/f2/client/options.txt
}
./mod/gradlew.bat -p mod --console=plain -PdiagnosticSmoke=controls runClient > build/f2/controls.log 2>&1
if ($LASTEXITCODE -ne 0) { throw 'Consulte build/f2/controls.log' }
Select-String build/f2/controls.log -Pattern 'F2 control passed'
```

Exija os quatro controles acima. Eles dispensam o servidor dedicado. O aviso de pacote truncado é intencional no controle INTERRUPTED. O simulador só aceita conexões em loopback e fecha os testes de login após observar a intenção de conectar.

### Rodada com Create

Disponha do arquivo oficial validado na [F0](fase-0.md) em `build/f0/create-1.21.1-6.0.10.jar`. Esse arquivo é uma fixture opcional, sem dependência no build do produto. Use um servidor de laboratório sem outros mods, sem configuração prévia do diagnóstico e sem sinal de parada. No primeiro terminal:

```powershell
$ErrorActionPreference = 'Stop'
$jar = 'build/f0/create-1.21.1-6.0.10.jar'
$sha = '11cc8fc049d2f67f6548c7abfada6b82a3adb5c7ca410a742de04bbca76e03862c518721b88d806f6e6d768a4d68531fdb903a85859b25d1484d550cc7bafd4b'
if ((Get-FileHash $jar -Algorithm SHA512).Hash -ne $sha) { throw 'Create divergente' }
$server = 'build/f1/server'
if ((Test-Path "$server/config/mcmoddownloader.properties") -or (Test-Path "$server/stop-f2") -or
    (Get-ChildItem "$server/mods" -File) -or (Get-ChildItem build/f2/client/mods -File)) {
    throw 'Use a área descartável sem outros mods ou configuração'
}
'create=required_both@6.0.10' | Set-Content -Encoding utf8 "$server/config/mcmoddownloader.properties"
Copy-Item -LiteralPath $jar -Destination "$server/mods"
./mod/gradlew.bat -p mod --console=plain -PdiagnosticSmoke runServer > build/f2/Server.log 2>&1
```

No segundo terminal, aguarde `Publishing 1 confirmed multiplayer requirements` no log do servidor. Execute a rodada antes da parada de segurança em 3600 ticks.

```powershell
./mod/gradlew.bat -p mod --console=plain -PdiagnosticSmoke runClient > build/f2/Client.log 2>&1
New-Item -ItemType File build/f1/server/stop-f2
Select-String build/f2/Client.log -Pattern 'F2 smoke:|Connecting to|BUILD SUCCESSFUL'
```

Espere `F2 smoke: Create 6.0.10 missing, manual instructions, cancelled before login`, nenhuma linha de login e sucesso nos dois terminais. O teste aciona os botões do Minecraft por código. Confira as duas capturas, a ausência de JARs no cliente e a integridade do arquivo do servidor. Após o encerramento, guarde em outra pasta de teste a cópia de Create, a regra e o sinal `stop-f2` criados na rodada antes de repetir a F1. Não mova arquivos preexistentes.
