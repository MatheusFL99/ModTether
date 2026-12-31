param(
    [string]$Log = "$PSScriptRoot/../build/f1/smoke.log",
    [ValidatePattern('^[0-9]+\.[0-9]+\.[0-9]+(?:\.[0-9]+)?$')][string]$NeoForge
)

$ErrorActionPreference = 'Stop'
$version = ((Get-Content -LiteralPath "$PSScriptRoot/gradle.properties" | Where-Object { $_ -match '^modVersion=' }) -replace '^modVersion=','').Trim()
$lines = Get-Content -LiteralPath $Log -Encoding utf8
$steps = @(
    'Starting Minecraft server on 127.0.0.1:25586'
    "ModTether $version dedicated server started, 3 loaded mods"
    'F1 smoke: dedicated server ticking'
    if ($NeoForge) { "F6 platform smoke: dual publication and loopback query OK, NeoForge $NeoForge" }
    'Stopping server'
    'All dimensions are saved'
    "ModTether $version client setup, 3 loaded mods"
    if ($NeoForge) { "F6 client smoke: NeoForge $NeoForge" }
    'F1 smoke: title screen ready'
    if ($NeoForge -eq '26.1.2.130') { 'F6.5 manager smoke: opened and closed' }
    'Stopping!'
    'BUILD SUCCESSFUL'
)

if ($lines -cmatch '/(ERROR|FATAL)\]|BUILD FAILED') {
    throw 'Minecraft or Gradle reported an error. Inspect the smoke log.'
}

$previous = -1
foreach ($step in $steps) {
    $pattern = [regex]::Escape($step)
    if ($step.StartsWith('F6 ')) { $pattern += '$' }
    $matchesForStep = @($lines | Select-String -CaseSensitive -Pattern $pattern)
    # Minecraft 26 also saves dimensions before the first tick.
    if ($step -eq 'All dimensions are saved') {
        $matchesForStep = @($matchesForStep | Where-Object { $_.LineNumber -gt $previous })
    }
    if ($matchesForStep.Count -ne 1 -or $matchesForStep[0].LineNumber -le $previous) {
        throw "Missing, repeated or out-of-order marker: $step"
    }
    $previous = $matchesForStep[0].LineNumber
}
Write-Output 'F1 smoke passed: dedicated server and client started and stopped in order.'
