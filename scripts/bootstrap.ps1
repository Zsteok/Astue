param([string]$PythonExecutable)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$venv = Join-Path $env:LOCALAPPDATA 'AgentFoundry\venv312'
$python = Join-Path $venv 'Scripts\python.exe'

function Find-Python312 {
    $PSNativeCommandUseErrorActionPreference = $false
    if (Get-Command py.exe -CommandType Application -ErrorAction SilentlyContinue) {
        $candidate = & py.exe -3.12 -c 'import sys; print(sys.executable)' 2>$null
        if ($LASTEXITCODE -eq 0 -and $candidate) { return $candidate }
    }
    if (Get-Command uv.exe -CommandType Application -ErrorAction SilentlyContinue) {
        $candidate = & uv.exe python find --no-python-downloads 3.12 2>$null
        if ($LASTEXITCODE -eq 0 -and $candidate) { return $candidate }
    }
    throw 'Python 3.12 was not found. Install it or pass -PythonExecutable with its full path.'
}

if (-not (Test-Path -LiteralPath $python)) {
    if (-not $PythonExecutable) { $PythonExecutable = Find-Python312 }
    & $PythonExecutable -c 'import sys; sys.exit(sys.version_info[:2] != (3, 12))'
    if ($LASTEXITCODE -ne 0) { throw 'The selected interpreter must be Python 3.12.' }
    & $PythonExecutable -m venv $venv
    if ($LASTEXITCODE -ne 0) { throw 'Creating the virtual environment failed.' }
}
& $python -m pip install -r (Join-Path $root 'requirements-dev.txt')
if ($LASTEXITCODE -ne 0) { throw 'Installing dependencies failed.' }
Push-Location $root
try {
    & $python -m pytest -q
    if ($LASTEXITCODE -ne 0) { throw 'Tests failed.' }
} finally { Pop-Location }
Write-Host "Python: $python"

