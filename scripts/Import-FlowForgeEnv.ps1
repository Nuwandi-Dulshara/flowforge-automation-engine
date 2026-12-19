param([string]$Path = (Join-Path $PSScriptRoot '..\.env'))

$ErrorActionPreference = 'Stop'
foreach ($line in Get-Content -LiteralPath $Path -Encoding UTF8) {
    if ($line -match '^\s*(?:#.*)?$') { continue }
    if ($line -notmatch '^([A-Z][A-Z0-9_]*)=(.*)$') {
        throw "Invalid environment entry in $Path"
    }
    [Environment]::SetEnvironmentVariable($Matches[1], $Matches[2], 'Process')
}
