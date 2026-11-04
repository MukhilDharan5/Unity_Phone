param([string]$GradleCache = (Join-Path $env:USERPROFILE '.gradle/caches/modules-2/files-2.1'))
$ErrorActionPreference='Stop'
$projectRoot=Split-Path -Parent $PSScriptRoot
function Read-PomLicense([string[]]$Coordinate,[int]$Depth=0) {
    if ($Depth -gt 6) { return $null }
    $pomRoot=Join-Path $GradleCache ($Coordinate -join '/')
    $pom=Get-ChildItem -LiteralPath $pomRoot -Recurse -Filter '*.pom' -ErrorAction SilentlyContinue | Select-Object -First 1
    if (-not $pom) { return $null }
    [xml]$xml=Get-Content -LiteralPath $pom.FullName
    $entries=@($xml.project.licenses.license | Where-Object { $_.name })
    if ($entries.Count -gt 0) { return [pscustomobject]@{names=@($entries | ForEach-Object { $_.name }); urls=@($entries | ForEach-Object { $_.url })} }
    if ($xml.project.parent.groupId -and $xml.project.parent.artifactId -and $xml.project.parent.version) {
        return Read-PomLicense @($xml.project.parent.groupId,$xml.project.parent.artifactId,$xml.project.parent.version) ($Depth+1)
    }
    return $null
}
$lines=Get-Content -LiteralPath (Join-Path $projectRoot 'docs/runtime-dependencies.txt')
$records=foreach ($line in $lines) {
    $parts=$line.Split(':')
    if ($parts.Count -ne 3) { continue }
    $licenses=@(); $urls=@()
    $metadata=Read-PomLicense $parts
    if ($metadata) { $licenses=@($metadata.names); $urls=@($metadata.urls) }
    if ($parts[0] -eq 'UnityPhone') { $licenses=@('Original project source; license not assigned') }
    if ($licenses.Count -eq 0 -and $parts[0].StartsWith('androidx.')) { $licenses=@('Apache License 2.0 (AndroidX project)'); $urls=@('https://source.android.com/docs/setup/about/licenses') }
    if ($licenses.Count -eq 0) { $licenses=@('REVIEW: POM license metadata unavailable') }
    [pscustomobject]@{dependency=$line; license=($licenses -join '; '); source=($urls -join '; ')}
}
$records | Export-Csv -LiteralPath (Join-Path $projectRoot 'docs/runtime-licenses.csv') -NoTypeInformation -Encoding utf8
$assets=Join-Path $projectRoot 'app/src/main/assets/licenses'
New-Item -ItemType Directory -Force -Path $assets | Out-Null
Copy-Item -LiteralPath (Join-Path $projectRoot 'docs/runtime-licenses.csv') -Destination (Join-Path $assets 'runtime-licenses.csv') -Force
Write-Output "Inventoried $($records.Count) runtime dependency entries."
