param([string]$Lab = "$PSScriptRoot/../build/f66accept")

$ErrorActionPreference = 'Stop'
$Lab = (Resolve-Path -LiteralPath $Lab).Path
$version = ((Get-Content -LiteralPath "$PSScriptRoot/gradle.properties" | Where-Object { $_ -match '^modVersion=' }) -replace '^modVersion=','').Trim()
$jar = "modtether-$version-mc1.21.1-fabric-0.20.1.jar"
$product = (Get-FileHash -LiteralPath "$PSScriptRoot/platforms/fabric-1.21.1/build/libs/$jar").Hash
$old = 'lithium-fabric-0.15.3+mc1.21.1.jar'
$new = 'lithium-fabric-0.15.4+mc1.21.1.jar'
$oldHash = '8c576d519121b0c2521101d2209eccd85d560b097fcb847aa54c51cd0d3f3947676f01c8d99913f514487c8e0972a1cf5f3da0c9ef0ec9bacdf2baeb4eb7d1a7'
$newHash = '182064b00e6315e2255b857eaab8eb759e6b042ebd4cc8b855ff0d93f875a5a7188fac49f878d7b29d4ef7e6b6341190ad7f6f6f39f4a6d2c62003468b08e4c6'

function Assert-LabHash([string]$Path, [string]$Expected, [string]$Algorithm = 'SHA512') {
    if ((Get-FileHash -LiteralPath $Path -Algorithm $Algorithm).Hash -ne $Expected) {
        throw "Unexpected $Algorithm in $Path"
    }
}

function Assert-LabLog([string]$Name, [string[]]$Steps) {
    $log = Get-Content -LiteralPath "$Lab/$Name.log" -Raw -Encoding utf8
    $index = 0
    foreach ($step in $Steps) {
        $index = $log.IndexOf($step, $index, [StringComparison]::Ordinal)
        if ($index -lt 0) { throw "Missing or out-of-order step in $Name.log — $step" }
        $index += $step.Length
    }
    if ($log -match 'AssertionError|\[FATAL\]|no status extension') { throw "Failed acceptance in $Name.log" }
}

$journal = "$Lab/client/.mcmoddownloader"
if ((Test-Path -LiteralPath "$journal/pending") -or (Test-Path -LiteralPath "$Lab/client/mods/$old")) {
    throw 'Unexpected pending transaction or old active mod'
}
$latest = (Get-Content -LiteralPath "$journal/latest" -Raw).Trim()
$transactions = @(Get-ChildItem -LiteralPath "$journal/transactions" -Directory)
if ($transactions.Count -ne 2) { throw 'Expected installation and upgrade in a new lab' }
foreach ($tx in $transactions) {
    $path = $tx.FullName
    $receipt = Get-Content -LiteralPath "$path/catalog.json" -Raw | ConvertFrom-Json
    $upgrade = $tx.Name -eq $latest
    $id = if ($upgrade) { 'N08Z8wog' } else { 'XQJtuOTA' }
    $filename = if ($upgrade) { $new } else { $old }
    $hash = if ($upgrade) { $newHash } else { $oldHash }
    $scenario = if ($upgrade) { 'upgrade' } else { 'install' }
    if ((Get-Content -LiteralPath "$path/state" -Raw).Trim() -ne 'APPLIED' -or
        $receipt.minecraft -ne '1.21.1' -or $receipt.loader -ne 'fabric' -or $receipt.loaderVersion -ne '0.20.1' -or
        $receipt.files.Count -ne 1 -or $receipt.files[0].provider -ne 'modrinth' -or
        $receipt.files[0].project -cne 'gvQqBUqZ' -or $receipt.files[0].version -cne $id -or
        $receipt.files[0].file -cne $filename -or $receipt.files[0].sha512 -ne $hash) {
        throw "Failed transaction validation in $path"
    }
    Assert-LabLog $scenario @("cancelled review $id, files and journal unchanged",
        "staged $filename from cdn.modrinth.com, SHA-512 $hash, waiting for exit", 'Stopping!')
}
if ($latest -notin $transactions.Name) { throw 'Missing latest transaction' }
Assert-LabHash "$journal/transactions/$latest/backup/$old" $oldHash

foreach ($instance in 'client', 'server', 'ui-pt_br', 'ui-en_us', 'login-pt_br', 'login-en_us') {
    Assert-LabHash "$Lab/$instance/mods/$jar" $product 'SHA256'
    Assert-LabHash "$Lab/$instance/mods/$new" $newHash
}

foreach ($language in 'pt_br', 'en_us') {
    Assert-LabLog "login-$language" @('F6.6 login requirement and SHA-512 OK', 'F6.6 manager opened and closed',
        'no differences in declared requirements', "80 playable ticks, login-$language 127.0.0.1:25589", 'Stopping!')
    Assert-LabLog "ui-$language" @("language acceptance: $language 216 keys loaded",
        "screen acceptance: $language diagnostic-inspect ServerRequirementsScreen",
        "screens acceptance: $language OK, 34 phases, 10 screen types, 34 screenshots", 'Stopping!')
    $screens = @(Get-ChildItem -LiteralPath "$Lab/ui-$language/screenshots" -File -Filter "accept-$language-*.png")
    if ($screens.Count -ne 34) { throw "Missing or duplicate screenshots in $language" }
    foreach ($i in 0..33) {
        $phase = '{0:D2}' -f $i
        $frame = @($screens | Where-Object Name -like "accept-$language-$phase-*.png")
        if ($frame.Count -ne 1 -or $frame[0].Length -lt 1000) { throw "Invalid screenshot $language $phase" }
    }
}
Assert-LabLog 'server/logs/latest' @('Starting Minecraft server on 127.0.0.1:25589',
    'lithium required: administrator confirmed exact loaded version', 'Publishing 1 confirmed multiplayer requirements',
    'F66Player joined the game', 'F66Player left the game', 'F66Player joined the game', 'F66Player left the game',
    'All dimensions are saved')
"Fabric 0.20.1 acceptance passed. Product SHA-256 $product"
