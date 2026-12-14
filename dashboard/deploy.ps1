# Builds the Nocturne dashboard and the database rules from firebase.properties, then deploys
# both to Firebase (Hosting + Realtime Database rules).
#
#   powershell -ExecutionPolicy Bypass -File dashboard\deploy.ps1            # build and deploy
#   powershell -ExecutionPolicy Bypass -File dashboard\deploy.ps1 -BuildOnly # only build/dashboard
#
# Needs the Firebase CLI signed in once ("firebase login"). The admin account (adminEmail) is the
# only one that can read every account's data; everyone else still only reads their own.
param([switch]$BuildOnly)
$ErrorActionPreference = 'Stop'

$root = Split-Path -Parent $PSScriptRoot
$utf8 = New-Object System.Text.UTF8Encoding $false

# ---- Settings ----------------------------------------------------------------------------------
$props = @{}
$propsFile = Join-Path $root 'firebase.properties'
if (-not (Test-Path $propsFile)) { throw "firebase.properties is missing (see docs/firebase-setup.md)" }
foreach ($line in [IO.File]::ReadAllLines($propsFile)) {
    $t = $line.Trim()
    if ($t -eq '' -or $t.StartsWith('#') -or -not $t.Contains('=')) { continue }
    $i = $t.IndexOf('=')
    $props[$t.Substring(0, $i).Trim()] = $t.Substring($i + 1).Trim()
}
foreach ($k in 'apiKey', 'databaseUrl', 'adminEmail') {
    if (-not $props[$k]) { throw "firebase.properties: $k is empty" }
}
$dbUrl = $props['databaseUrl'].TrimEnd('/')
$projectId = ([Uri]$dbUrl).Host.Split('.')[0] -replace '-default-rtdb$', ''
$admin = $props['adminEmail'].ToLowerInvariant()
if ($admin -notmatch '^[^@''\s]+@[^@''\s]+$') { throw "firebase.properties: adminEmail doesn't look like an email address" }

# ---- Dashboard files ----------------------------------------------------------------------------
$out = Join-Path $root 'build\dashboard'
if (Test-Path $out) { Remove-Item $out -Recurse -Force }
New-Item -ItemType Directory -Force $out | Out-Null
foreach ($f in 'index.html', 'style.css', 'app.js', 'pwa.js', 'sw.js', 'manifest.webmanifest') { Copy-Item (Join-Path $PSScriptRoot $f) $out }
# Icons for installing the dashboard as an app.
Copy-Item (Join-Path $PSScriptRoot 'icons') (Join-Path $out 'icons') -Recurse
Copy-Item (Join-Path $root 'docs\logo.png') (Join-Path $out 'logo.png')
$config = [ordered]@{
    apiKey      = $props['apiKey']
    authDomain  = "$projectId.firebaseapp.com"
    databaseURL = $dbUrl
    projectId   = $projectId
}
$configJs = "window.NOCTURNE_FIREBASE = " + ($config | ConvertTo-Json -Compress) + ";`n"
[IO.File]::WriteAllText((Join-Path $out 'config.js'), $configJs, $utf8)

# ---- Database rules: the app's rules + read access for the admin --------------------------------
$rulesOut = Join-Path $root 'build\firebase'
New-Item -ItemType Directory -Force $rulesOut | Out-Null
$rules = [IO.File]::ReadAllText((Join-Path $root 'firebase\database.rules.json')) | ConvertFrom-Json
$adminRead = "auth != null && auth.token.email_verified === true && auth.token.email.toLowerCase() === '$admin'"
$rules.rules.users | Add-Member -NotePropertyName '.read' -NotePropertyValue $adminRead -Force
[IO.File]::WriteAllText((Join-Path $rulesOut 'database.rules.json'), ($rules | ConvertTo-Json -Depth 20), $utf8)

Write-Host "Built $out (project $projectId)"
if ($BuildOnly) { return }

# ---- Deploy ------------------------------------------------------------------------------------
$cli = Join-Path (Split-Path -Parent $root) '.firebase-tools\node_modules\.bin\firebase.cmd'
Push-Location $root
try {
    if (Test-Path $cli) { & $cli deploy --only 'hosting,database' --project $projectId --non-interactive }
    else { & npx --yes firebase-tools@15.39.0 deploy --only 'hosting,database' --project $projectId --non-interactive }
    if ($LASTEXITCODE -ne 0) { throw "firebase deploy failed ($LASTEXITCODE)" }
} finally { Pop-Location }
Write-Host "Dashboard: https://$projectId.web.app"
