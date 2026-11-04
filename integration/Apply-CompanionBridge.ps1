param([string]$CompanionRoot = (Join-Path (Split-Path -Parent (Split-Path -Parent $PSScriptRoot)) 'Unity_Android'), [switch]$Check)
$ErrorActionPreference='Stop'
$python=Get-Command python -ErrorAction SilentlyContinue
if (-not $python) { $python=Get-Command python3 -ErrorAction SilentlyContinue }
if (-not $python) { throw 'Install Python 3 to apply the portable companion adapter.' }
$arguments=@((Join-Path $PSScriptRoot 'apply-companion.py'),'--companion-root',$CompanionRoot)
if ($Check) { $arguments+='--check' }
& $python.Source @arguments
if ($LASTEXITCODE -ne 0) { throw 'Companion adapter check/application failed; see the output above.' }
