#requires -Version 7.0
[CmdletBinding()]
param()

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

if (-not $IsWindows) {
    throw 'Esta prova deve ser executada no Windows para validar o bloqueio de arquivos.'
}

$repositoryRoot = Split-Path -Parent $PSScriptRoot
$buildRoot = Join-Path $repositoryRoot 'build'
if (Test-Path -LiteralPath $buildRoot) {
    $buildItem = Get-Item -LiteralPath $buildRoot
    if (-not $buildItem.PSIsContainer -or ($buildItem.Attributes -band [IO.FileAttributes]::ReparsePoint)) {
        throw 'build deve ser um diretório local comum.'
    }
}
[IO.Directory]::CreateDirectory($buildRoot) | Out-Null
$runRoot = Join-Path $buildRoot ('file-swap-' + [guid]::NewGuid().ToString('N'))
[IO.Directory]::CreateDirectory($runRoot) | Out-Null

function Assert-FileContent {
    param([string] $Path, [string] $Expected)

    if (-not (Test-Path -LiteralPath $Path -PathType Leaf) -or [IO.File]::ReadAllText($Path) -cne $Expected) {
        throw "Conteúdo inesperado em $Path"
    }
}

function Assert-Condition {
    param([bool] $Condition, [string] $Message)

    if (-not $Condition) {
        throw $Message
    }
}

function New-TestInstance {
    param([string] $Name)

    $root = Join-Path $runRoot $Name
    foreach ($directory in @('mods', 'staging', 'backup')) {
        [IO.Directory]::CreateDirectory((Join-Path $root $directory)) | Out-Null
    }
    $instance = [pscustomobject]@{
        Root = $root
        Old = Join-Path $root 'mods/create-6.0.9.jar'
        New = Join-Path $root 'mods/create-6.0.10.jar'
        Staged = Join-Path $root 'staging/create-6.0.10.jar'
        Backup = Join-Path $root 'backup/create-6.0.9.jar'
        Personal = Join-Path $root 'mods/personal-visual.jar'
    }
    [IO.File]::WriteAllText($instance.Old, 'FAKE Create 6.0.9')
    [IO.File]::WriteAllText($instance.Staged, 'FAKE Create 6.0.10')
    [IO.File]::WriteAllText($instance.Personal, 'FAKE personal client mod')
    return $instance
}

function Invoke-TestSwap {
    param([pscustomobject] $Instance, [switch] $InjectFailure)

    if ((Test-Path -LiteralPath $Instance.New) -or (Test-Path -LiteralPath $Instance.Backup)) {
        return 'Conflict'
    }

    # A tentativa exclusiva não altera o arquivo e mantém a troca pendente se ele estiver em uso.
    try {
        $probe = [IO.File]::Open($Instance.Old, [IO.FileMode]::Open, [IO.FileAccess]::ReadWrite, [IO.FileShare]::None)
        $probe.Dispose()
    }
    catch [IO.IOException] {
        return 'PendingLocked'
    }

    $expectedHash = (Get-FileHash -LiteralPath $Instance.Staged -Algorithm SHA256).Hash
    $installed = $false
    [IO.File]::Move($Instance.Old, $Instance.Backup)
    try {
        if ($InjectFailure) {
            throw [IO.IOException]::new('Falha simulada após mover a versão antiga para backup.')
        }
        [IO.File]::Move($Instance.Staged, $Instance.New)
        $installed = $true
        if ((Get-FileHash -LiteralPath $Instance.New -Algorithm SHA256).Hash -cne $expectedHash) {
            throw [IO.IOException]::new('O conteúdo instalado diverge do staging.')
        }
    }
    catch {
        if ($installed) {
            [IO.File]::Move($Instance.New, $Instance.Staged)
        }
        [IO.File]::Move($Instance.Backup, $Instance.Old)
        return 'RolledBack'
    }
    return 'Applied'
}

$results = [Collections.Generic.List[object]]::new()

$collision = New-TestInstance -Name 'existing-destination'
[IO.File]::WriteAllText($collision.New, 'unrelated existing file')
$state = Invoke-TestSwap -Instance $collision
Assert-Condition ($state -eq 'Conflict') 'O destino já existente deveria impedir a troca.'
Assert-Condition (-not [IO.File]::Exists($collision.Backup)) 'A versão antiga foi movida antes da validação.'
Assert-FileContent $collision.Old 'FAKE Create 6.0.9'
Assert-FileContent $collision.New 'unrelated existing file'
Assert-FileContent $collision.Staged 'FAKE Create 6.0.10'
Assert-FileContent $collision.Personal 'FAKE personal client mod'
$results.Add([pscustomobject]@{ Scenario = 'ExistingDestination'; Result = 'PASS'; State = $state })

$locked = New-TestInstance -Name 'locked-then-released'
$heldFile = [IO.File]::Open($locked.Old, [IO.FileMode]::Open, [IO.FileAccess]::Read, [IO.FileShare]::None)
try {
    $state = Invoke-TestSwap -Instance $locked
    Assert-Condition ($state -eq 'PendingLocked') 'O bloqueio exclusivo não foi respeitado.'
    Assert-Condition (-not [IO.File]::Exists($locked.New)) 'A nova versão foi ativada durante o bloqueio.'
    Assert-Condition (-not [IO.File]::Exists($locked.Backup)) 'A versão bloqueada foi movida.'
}
finally {
    $heldFile.Dispose()
}
Assert-FileContent $locked.Old 'FAKE Create 6.0.9'
Assert-FileContent $locked.Staged 'FAKE Create 6.0.10'
Assert-FileContent $locked.Personal 'FAKE personal client mod'
$results.Add([pscustomobject]@{ Scenario = 'ExclusiveLock'; Result = 'PASS'; State = $state })

$state = Invoke-TestSwap -Instance $locked
Assert-Condition ($state -eq 'Applied') 'A troca após desbloqueio falhou.'
Assert-Condition (-not [IO.File]::Exists($locked.Old)) 'Duas versões de Create ficaram ativas.'
Assert-Condition (-not [IO.File]::Exists($locked.Staged)) 'O arquivo de staging deveria ter sido movido.'
Assert-Condition (@(Get-ChildItem -LiteralPath (Join-Path $locked.Root 'mods') -Filter 'create-*.jar').Count -eq 1) 'Esperado apenas um Create ativo.'
Assert-FileContent $locked.New 'FAKE Create 6.0.10'
Assert-FileContent $locked.Backup 'FAKE Create 6.0.9'
Assert-FileContent $locked.Personal 'FAKE personal client mod'
$results.Add([pscustomobject]@{ Scenario = 'ApplyAfterRelease'; Result = 'PASS'; State = $state })

$rollback = New-TestInstance -Name 'rollback'
$state = Invoke-TestSwap -Instance $rollback -InjectFailure
Assert-Condition ($state -eq 'RolledBack') 'A falha simulada não causou restauração.'
Assert-Condition (-not [IO.File]::Exists($rollback.New)) 'A versão nova foi ativada na falha.'
Assert-Condition (-not [IO.File]::Exists($rollback.Backup)) 'O backup deveria ter sido restaurado.'
Assert-FileContent $rollback.Old 'FAKE Create 6.0.9'
Assert-FileContent $rollback.Staged 'FAKE Create 6.0.10'
Assert-FileContent $rollback.Personal 'FAKE personal client mod'
$results.Add([pscustomobject]@{ Scenario = 'InjectedFailureRollback'; Result = 'PASS'; State = $state })

$state = Invoke-TestSwap -Instance $rollback
Assert-Condition ($state -eq 'Applied') 'A nova tentativa após restauração falhou.'
Assert-Condition (-not [IO.File]::Exists($rollback.Old)) 'Duas versões ficaram ativas após nova tentativa.'
Assert-FileContent $rollback.New 'FAKE Create 6.0.10'
Assert-FileContent $rollback.Backup 'FAKE Create 6.0.9'
Assert-FileContent $rollback.Personal 'FAKE personal client mod'
$results.Add([pscustomobject]@{ Scenario = 'RetryAfterRollback'; Result = 'PASS'; State = $state })

$report = [pscustomobject]@{
    PowerShell = $PSVersionTable.PSVersion.ToString()
    OperatingSystem = [Environment]::OSVersion.VersionString
    Directory = $runRoot
    UsesRealJars = $false
    Cases = $results.ToArray()
    Limitations = @(
        'Arquivos de texto fictícios. Não valida carregamento de mods ou reinício do Minecraft.',
        'Simula um arquivo aberto no mesmo processo. Não implementa espera pelo processo do jogo.',
        'Não testa queda de energia, encerramento abrupto ou transação de múltiplos mods.'
    )
}
$report | ConvertTo-Json -Depth 5 | Set-Content -LiteralPath (Join-Path $runRoot 'result.json') -Encoding utf8
$results | Format-Table -AutoSize
Write-Output "Evidência preservada em $runRoot"
