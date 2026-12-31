#requires -Version 7.0
[CmdletBinding()]
param([switch] $Repeat)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
$root = Join-Path $PSScriptRoot '../build/f0'

function Test-ScenarioLog {
    param([string] $Suffix, [string] $Mode, [string] $Expected)

    $server = Get-Content -LiteralPath (Join-Path $root "server-$Suffix.log") -Raw
    $client = Get-Content -LiteralPath (Join-Path $root "client-$Suffix.log") -Raw
    foreach ($log in @($server, $client)) {
        foreach ($required in @('Minecraft 1.21.1 (minecraft)', 'NeoForge 21.1.269 (neoforge)', 'BUILD SUCCESSFUL')) {
            if (!$log.Contains($required)) { throw "$Suffix — ausente: $required" }
        }
    }
    if (!$server.Contains('Starting Minecraft server on 127.0.0.1:25585') -or
        !$server.Contains("F0 server=$Mode create=6.0.10 motd=") -or
        !$server.Contains('ServerConfigurationPacketListenerImpl') -or
        !$server.Contains('lost connection: Incompatible client!')) {
        throw "$Suffix — servidor ou rejeição inesperada."
    }
    $before = $client.IndexOf("F0 local=absent preflight=Result[$Expected]", [StringComparison]::Ordinal)
    $login = $client.IndexOf('Connecting to 127.0.0.1, 25585', [StringComparison]::Ordinal)
    $reject = $client.IndexOf('F0 end=ModMismatchDisconnectedScreen', [StringComparison]::Ordinal)
    if ($before -lt 0 -or $login -le $before -or $reject -le $login) {
        throw "$Suffix — diagnóstico ausente ou fora de ordem."
    }
    $channels = [regex]::Matches($client.Substring($login, $reject - $login), 'Channel \[(create|ponder):[^\]]+\] failed to connect')
    $create = @($channels | Where-Object { $_.Groups[1].Value -eq 'create' }).Count
    if ($create -eq 0) { throw "$Suffix — nenhum canal do Create rejeitado." }
    [pscustomobject]@{
        Mode = $Mode
        BeforeLogin = $Expected
        CreateChannels = $create
        PonderChannels = $channels.Count - $create
        Result = 'PASS'
    }
}

Test-ScenarioLog 'run' 'publish' 'state=MISSING, version=6.0.10'
Test-ScenarioLog 'control' 'control' 'state=UNSUPPORTED, version='
if ($Repeat) { Test-ScenarioLog 'repeat' 'publish' 'state=MISSING, version=6.0.10' }
