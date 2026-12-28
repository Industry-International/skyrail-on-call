param(
    [Parameter(Mandatory = $true)]
    [string]$ProfileDir
)

$ErrorActionPreference = 'Stop'
$projectDir = Split-Path -Parent $PSScriptRoot
$runDir = Join-Path $projectDir 'run'
$sourceMods = Join-Path $ProfileDir 'mods'
$sourceData = Join-Path $ProfileDir 'kubejs/data/skyexplorer_clouds'
$dependencies = @(
    'sky-cloudgate-1.0.0.jar'
)

$modFiles = foreach ($dependency in $dependencies) {
    $matches = @(Get-ChildItem -LiteralPath $sourceMods -File -Filter $dependency)
    if ($matches.Count -ne 1) {
        throw "Expected one match in the profile mods directory for $dependency"
    }
    $matches[0]
}
if (!(Test-Path -LiteralPath (Join-Path $sourceData 'dimension/cloudreach.json') -PathType Leaf)) {
    throw 'Missing kubejs/data/skyexplorer_clouds/dimension/cloudreach.json'
}

$localLibraries = Join-Path $projectDir 'libs'
$legacyMods = Join-Path $runDir 'mods'
$legacyBackup = Join-Path $runDir 'cloudreach-mods-backup'
$packDir = Join-Path $runDir 'moonlight-global-datapacks/skyexplorer-cloudreach'
$dataDir = Join-Path $packDir 'data'
New-Item -ItemType Directory -Force -Path $localLibraries, $dataDir | Out-Null
foreach ($mod in $modFiles) {
    Copy-Item -LiteralPath $mod.FullName -Destination $localLibraries
}
if (Test-Path -LiteralPath $legacyMods -PathType Container) {
    $legacyNames = @(
        'integrated_api-neoforge-1.21.1-1.8.0.jar'
        'integrated_villages-1.3.3+1.21.1-neoforge.jar'
        'lithostitched-1.7.13-neoforge-21.1.jar'
        'moonlight-1.21.1-3.7.2-neoforge.jar'
        '*DungeonsArise-1.21.1-2.1.67-release.jar'
        '*supplementaries-1.21.1-4.0.1-neoforge.jar'
        'Terralith_1.21.x_v2.6.2.jar'
    ) + $dependencies
    $legacyFiles = foreach ($pattern in $legacyNames) {
        Get-ChildItem -LiteralPath $legacyMods -File -Filter $pattern
    }
    foreach ($legacyJar in $legacyFiles) {
        New-Item -ItemType Directory -Force -Path $legacyBackup | Out-Null
        Move-Item -LiteralPath $legacyJar.FullName -Destination $legacyBackup -Force
    }
}
Copy-Item -LiteralPath $sourceData -Destination $dataDir -Recurse -Force
Set-Content -LiteralPath (Join-Path $packDir 'pack.mcmeta') -Encoding Ascii -Value '{"pack":{"pack_format":48,"description":"SkyExplorer Cloudreach development data"}}'
