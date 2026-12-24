# Makes the Couchside bridge start by itself when you sign in to Windows, and starts it now.
#
#   npm run autostart               turn it on (safe to run again)
#   npm run autostart -- -Restart   stop and start it, after `git pull` or a change to .env
#   npm run autostart -- -Status    say whether it's on and running
#   npm run autostart -- -Remove    turn it off and stop it
#
# It puts one shortcut in your own Startup folder; nothing needs administrator rights. The bridge
# then runs hidden while you're signed in (scripts\run-bridge.ps1), and what it prints goes to
# data\autostart.log. A PC that's asleep or signed out runs no bridge.
param(
    [switch]$Remove,
    [switch]$Restart,
    [switch]$Status
)

$ErrorActionPreference = 'Stop'
$bridge = Split-Path -Parent $PSScriptRoot
$runner = Join-Path $PSScriptRoot 'run-bridge.ps1'
$link = Join-Path ([Environment]::GetFolderPath('Startup')) 'Couchside bridge.lnk'
$pidFile = Join-Path $bridge 'data\autostart.pid'
$log = Join-Path $bridge 'data\autostart.log'

# The runner this script started, if it's still going: only ever a PowerShell running run-bridge.ps1.
function Get-Runner {
    if (-not (Test-Path $pidFile)) { return $null }
    $id = (Get-Content $pidFile -ErrorAction SilentlyContinue | Select-Object -First 1) -as [int]
    if (-not $id) { return $null }
    $process = Get-CimInstance Win32_Process -Filter "ProcessId=$id" -ErrorAction SilentlyContinue
    if ($process -and $process.CommandLine -like '*run-bridge.ps1*') { return $process }
    return $null
}

function Stop-Runner {
    $runnerProcess = Get-Runner
    if ($runnerProcess) {
        # With /T the bridge it started stops with it.
        & taskkill.exe /PID $runnerProcess.ProcessId /T /F | Out-Null
    }
    if (Test-Path $pidFile) { Remove-Item $pidFile -Force }
    return [bool]$runnerProcess
}

function Start-Runner {
    Start-Process -FilePath 'powershell.exe' -WindowStyle Hidden -WorkingDirectory $bridge -ArgumentList @(
        '-NoProfile', '-ExecutionPolicy', 'Bypass', '-WindowStyle', 'Hidden', '-File', "`"$runner`""
    )
}

if ($Status) {
    if (Test-Path $link) { Write-Host 'On: the bridge starts when you sign in to Windows.' } else { Write-Host 'Off: the bridge does not start by itself.' }
    if (Get-Runner) { Write-Host "Running now. Its log: $log" } else { Write-Host 'Not running now (an npm run dev window is not counted).' }
    exit 0
}

if ($Remove) {
    if (Test-Path $link) { Remove-Item $link -Force }
    if (Stop-Runner) { Write-Host 'Stopped the bridge.' }
    Write-Host 'Off: the bridge no longer starts by itself.'
    exit 0
}

if (-not (Test-Path (Join-Path $bridge 'node_modules'))) {
    Write-Host 'Run "npm ci --ignore-scripts" in this folder first, then run this again.'
    exit 1
}
if (-not (Test-Path (Join-Path $bridge '.env'))) {
    Write-Host 'Note: there is no .env file here yet, so the bridge will start with its defaults (bridge\README.md).'
}

$shell = New-Object -ComObject WScript.Shell
$shortcut = $shell.CreateShortcut($link)
$shortcut.TargetPath = (Get-Command powershell.exe).Source
$shortcut.Arguments = "-NoProfile -ExecutionPolicy Bypass -WindowStyle Hidden -File `"$runner`""
$shortcut.WorkingDirectory = $bridge
$shortcut.WindowStyle = 7
$shortcut.Description = 'Starts the Couchside bridge when you sign in'
$shortcut.Save()

if ($Restart) { Stop-Runner | Out-Null }
if (Get-Runner) {
    Write-Host 'On, and the bridge is already running. Use "npm run autostart -- -Restart" to start it again after an update.'
} else {
    Start-Runner
    Write-Host 'On: the bridge is starting now, and will start whenever you sign in to Windows.'
    Write-Host 'If an "npm run dev" window is open, close it: this one takes over within a minute.'
}
Write-Host "Its log: $log"
