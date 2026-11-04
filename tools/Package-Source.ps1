$ErrorActionPreference='Stop'
$python=Get-Command python -ErrorAction SilentlyContinue
if (-not $python) { $python=Get-Command python3 -ErrorAction SilentlyContinue }
if (-not $python) { throw 'Install Python 3 to package the allowlisted project source.' }
& $python.Source (Join-Path $PSScriptRoot 'package.py') --source-only
if ($LASTEXITCODE -ne 0) { throw 'Source packaging failed.' }
