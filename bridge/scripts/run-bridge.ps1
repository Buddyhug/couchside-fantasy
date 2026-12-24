# Keeps the Couchside bridge running on this PC. scripts/autostart.ps1 starts it, hidden, when
# you sign in to Windows; you don't run this file yourself.
#
# It starts the bridge from the code in this folder (the same as `npm run dev`, without the
# restart on every saved file), and starts it again if it stops. While something else holds the
# bridge's port, such as an `npm run dev` window you opened, it keeps trying quietly and takes
# over when that one closes. What the bridge prints goes to data\autostart.log.

$bridge = Split-Path -Parent $PSScriptRoot
Set-Location $bridge
$data = Join-Path $bridge 'data'
New-Item -ItemType Directory -Force -Path $data | Out-Null
$pidFile = Join-Path $data 'autostart.pid'
$log = Join-Path $data 'autostart.log'

# One at a time: leave if the one that wrote the pid file is still going.
if (Test-Path $pidFile) {
    $other = (Get-Content $pidFile -ErrorAction SilentlyContinue | Select-Object -First 1) -as [int]
    if ($other -and $other -ne $PID) {
        $process = Get-CimInstance Win32_Process -Filter "ProcessId=$other" -ErrorAction SilentlyContinue
        if ($process -and $process.CommandLine -like '*run-bridge.ps1*') { exit 0 }
    }
}
Set-Content -Path $pidFile -Value $PID

$wait = 5
while ($true) {
    if ((Test-Path $log) -and (Get-Item $log).Length -gt 5MB) { Move-Item -Force $log "$log.old" }
    $started = Get-Date
    Add-Content -Path $log -Value "[$(Get-Date -Format s)] autostart: starting the bridge"
    & cmd.exe /c "npx --no-install tsx src/index.ts >> `"$log`" 2>&1"
    Add-Content -Path $log -Value "[$(Get-Date -Format s)] autostart: the bridge stopped (exit code $LASTEXITCODE)"
    # A bridge that ran for a while starts again soon; one that stops at once (port in use, a bad .env) is tried less often.
    if (((Get-Date) - $started).TotalSeconds -gt 60) { $wait = 5 } else { $wait = [Math]::Min($wait * 2, 60) }
    Start-Sleep -Seconds $wait
}
