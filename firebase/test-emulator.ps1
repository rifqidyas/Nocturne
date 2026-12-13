# Runs EmulatorSyncTest against Google's Firebase emulators (Authentication + Realtime Database)
# with Nocturne's real database rules, all on this computer: nothing touches the Firebase project.
#
#   powershell -ExecutionPolicy Bypass -File firebase\test-emulator.ps1
#
# Needs the Firebase CLI (see docs/firebase-setup.md) and Java 21 (JAVA_HOME or the JBR below).
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$out = Join-Path $root 'build\firebase'
New-Item -ItemType Directory -Force $out | Out-Null
$utf8 = New-Object System.Text.UTF8Encoding $false

# The app's rules plus read access for a test admin (EmulatorSyncTest.ADMIN).
$rules = [IO.File]::ReadAllText((Join-Path $root 'firebase\database.rules.json')) | ConvertFrom-Json
$adminRead = "auth != null && auth.token.email_verified === true && auth.token.email.toLowerCase() === 'admin@nocturne.test'"
$rules.rules.users | Add-Member -NotePropertyName '.read' -NotePropertyValue $adminRead -Force
[IO.File]::WriteAllText((Join-Path $out 'emulator.rules.json'), ($rules | ConvertTo-Json -Depth 20), $utf8)
$config = @'
{
  "database": { "rules": "emulator.rules.json" },
  "emulators": {
    "auth": { "port": 9099 },
    "database": { "port": 9000 },
    "ui": { "enabled": false },
    "singleProjectMode": true
  }
}
'@
[IO.File]::WriteAllText((Join-Path $out 'emulator.firebase.json'), $config, $utf8)

if (-not $env:JAVA_HOME) { $env:JAVA_HOME = Join-Path $env:USERPROFILE '.jdks\jbr-21.0.11' }
$env:PATH = (Join-Path $env:JAVA_HOME 'bin') + ';' + $env:PATH

$cli = Join-Path (Split-Path -Parent $root) '.firebase-tools\node_modules\.bin\firebase.cmd'
if (-not (Test-Path $cli)) { $cli = 'firebase' }
$gradle = Join-Path $root 'gradlew.bat'
& $cli emulators:exec --config (Join-Path $out 'emulator.firebase.json') --project demo-nocturne --only 'auth,database' `
    "`"$gradle`" -p `"$root`" :desktop:test --tests dev.spooteer.EmulatorSyncTest --rerun -q"
if ($LASTEXITCODE -ne 0) { throw "Emulator tests failed ($LASTEXITCODE)" }
Write-Host 'Emulator tests passed.'
