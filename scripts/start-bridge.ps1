[CmdletBinding()]
param(
    [ValidateSet('mock','ollama','llama','codex')][string]$Mode = 'mock',
    [ValidateSet('stdio','proxy')][string]$Transport = 'stdio',
    [int]$Port = 8765,
    [string]$Workspace = (Split-Path -Parent $PSScriptRoot),
    [string]$Artifacts,
    [string]$ScheduleFile,
    [string]$ThreadId
)
$ErrorActionPreference = 'Stop'
$entry = Join-Path (Split-Path -Parent $PSScriptRoot) 'bridge/server.mjs'
if (-not $env:ASTUE_TOKEN) {
    $secret = Read-Host 'Astue pairing token (32-128 random ASCII characters)' -AsSecureString
    $env:ASTUE_TOKEN = [System.Net.NetworkCredential]::new('', $secret).Password
}
$nodeArgs = @($entry, '--mode', $Mode, '--transport', $Transport, '--port', $Port, '--root', $Workspace)
if ($Artifacts) { $nodeArgs += @('--artifacts', $Artifacts) }
if ($ScheduleFile) { $nodeArgs += @('--schedule', $ScheduleFile) }
if ($ThreadId) { $nodeArgs += @('--thread', $ThreadId) }
& node @nodeArgs
exit $LASTEXITCODE
