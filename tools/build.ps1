param([switch]$Offline)
$ErrorActionPreference='Stop'
$projectRoot=Split-Path -Parent $PSScriptRoot
$python=Get-Command python -ErrorAction SilentlyContinue
if (-not $python) { $python=Get-Command python3 -ErrorAction SilentlyContinue }
if (-not $python) { throw 'Install Python 3 for dependency inventory and artifact packaging.' }
if (-not $env:JAVA_HOME) {
    $candidates=@((Join-Path $env:USERPROFILE '.jdks/jbr-21.0.11'),(Join-Path $env:ProgramFiles 'Android/Android Studio/jbr'))
    $env:JAVA_HOME=$candidates | Where-Object { Test-Path -LiteralPath (Join-Path $_ 'bin/java.exe') } | Select-Object -First 1
}
if (-not $env:JAVA_HOME) { throw 'Install JDK 21+ and set JAVA_HOME.' }
Push-Location $projectRoot
try {
    $inventory=@(':app:dependencyInventory','--console=plain')
    if ($Offline) { $inventory+='--offline' }
    & .\gradlew.bat @inventory
    if ($LASTEXITCODE -ne 0) { throw 'Dependency graph resolution failed.' }
    & $python.Source (Join-Path $PSScriptRoot 'inventory.py')
    if ($LASTEXITCODE -ne 0) { throw 'Dependency inventory failed.' }
    $arguments=@(':app:assembleDebug',':app:testDebugUnitTest',':app:lintDebug',':ipc:lintDebug','--console=plain')
    if ($Offline) { $arguments+='--offline' }
    & .\gradlew.bat @arguments
    if ($LASTEXITCODE -ne 0) { throw 'Build, tests or lint failed.' }
    & $python.Source (Join-Path $PSScriptRoot 'package.py')
    if ($LASTEXITCODE -ne 0) { throw 'Artifact verification or packaging failed.' }
} finally { Pop-Location }
