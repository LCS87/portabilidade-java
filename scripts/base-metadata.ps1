<#
.SYNOPSIS
    Gera o sidecar de metadados da base DuckDB (versão, data ANS, checksum).

.EXAMPLE
    .\scripts\base-metadata.ps1 `
      -DuckDbPath .\base_portabilidade\portabilidade.duckdb `
      -Version 2026-11-01 `
      -DataAns 2026-11-01 `
      -Source ans
#>
param(
    [Parameter(Mandatory = $true)][string]$DuckDbPath,
    [Parameter(Mandatory = $true)][string]$Version,
    [string]$DataAns = "",
    [string]$Source = "manual",
    [long]$RecordCount = 0
)

$ErrorActionPreference = "Stop"

if (-not (Test-Path -LiteralPath $DuckDbPath -PathType Leaf)) {
    throw "Base DuckDB não encontrada: $DuckDbPath"
}

$hash = (Get-FileHash -LiteralPath $DuckDbPath -Algorithm SHA256).Hash.ToLowerInvariant()
$metadata = [ordered]@{
    version        = $Version
    dataAns        = $DataAns
    checksumSha256 = $hash
    updatedAt      = (Get-Date).ToUniversalTime().ToString("o")
    source         = $Source
    recordCount    = $RecordCount
}

$outPath = "$DuckDbPath.metadata.json"
$json = $metadata | ConvertTo-Json -Depth 3
[System.IO.File]::WriteAllText($outPath, $json, [System.Text.UTF8Encoding]::new($false))
Write-Host "Metadados gerados: $outPath"
Write-Host "SHA256: $hash"
