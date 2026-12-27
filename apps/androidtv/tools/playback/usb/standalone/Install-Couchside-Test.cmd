@echo off
setlocal DisableDelayedExpansion
title Couchside 2.0 Test - USB Install
set "COUCHSIDE_INSTALL_DIR=%~dp0"
"%SystemRoot%\System32\WindowsPowerShell\v1.0\powershell.exe" -NoLogo -NoProfile -STA -Command ^
  "$ErrorActionPreference = 'Stop';" ^
  "try {" ^
  "    $pkg = 'com.buddyhug.couchside.benchmark';" ^
  "    $adb = Join-Path $env:LOCALAPPDATA 'Android/Sdk/platform-tools/adb.exe';" ^
  "    $folder = $env:COUCHSIDE_INSTALL_DIR;" ^
  "    $downloads = Join-Path $env:USERPROFILE 'Downloads';" ^
  "    $base = 'Couchside-2.0-Test';" ^
  "    $hashA = 'a54a16a8338b8e1ff81ca8a740e180c801566261fa538045a3e56bce8ea2797f';" ^
  "    $hashDM = 'a2eb9a2a3a0d71762f57d3656cf07b86e1453567c2bf6ad8dab1952fbcc5498f';" ^
  "    $hashBC = '5276f9bca3da335a6ae0ec08d745c2f703b00e2c9b1e18f357973e79948ff46b';" ^
  "    $known = @{'9d736a3f96231be702c29f60c0d3be73738495a8308650c035e405ff44223e6f'=$base; '4e1efcb8e02dc2f84a84ed52e3eabbf7e288372b4b6cbc0608496b4aa40a47c4'=$base};" ^
  "    function Get-FileDigest($item) {" ^
  "        return (Get-FileHash -LiteralPath $item -Algorithm SHA256).Hash;" ^
  "    }" ^
  "    function Invoke-ShieldAdb {" ^
  "        $lines = & $adb -s $serial @args;" ^
  "        if ($LASTEXITCODE -ne 0) { throw ('Android could not complete ' + $args[0] + '. Check the message above. Keep Couchside installed.') }" ^
  "        return ($lines -join [Environment]::NewLine).Trim();" ^
  "    }" ^
  "    function Get-TestDigest {" ^
  "        $path = Invoke-ShieldAdb shell pm path $pkg;" ^
  "        if ($path -notmatch '^package:(/data/app/[a-zA-Z0-9_./=+~-]+/base\.apk)$') { throw 'Could not identify the installed test APK. No further changes.' }" ^
  "        $apkPath = $Matches[1];" ^
  "        $digest = Invoke-ShieldAdb shell sha256sum $apkPath;" ^
  "        return ($digest -split '\s+')[0];" ^
  "    }" ^
  "    Write-Host 'Checking for one authorized NVIDIA Shield over USB...';" ^
  "    if (!(Test-Path -LiteralPath $adb -PathType Leaf)) { throw 'Android SDK platform-tools not found in the usual Android Studio folder.' }" ^
  "    $serial = & $adb -d get-serialno;" ^
  "    if ($LASTEXITCODE -ne 0 -or !$serial -or $serial -notmatch '^[a-zA-Z0-9._-]+$' -or $serial -eq 'unknown') { throw 'Connect one Shield by USB, enable USB debugging and approve this PC on the TV.' }" ^
  "    if ((Invoke-ShieldAdb get-state) -ne 'device') { throw 'Approve USB debugging on the Shield and run again.' }" ^
  "    $model = Invoke-ShieldAdb shell getprop ro.product.model;" ^
  "    $maker = Invoke-ShieldAdb shell getprop ro.product.manufacturer;" ^
  "    $product = Invoke-ShieldAdb shell getprop ro.product.device;" ^
  "    if ($maker -ne 'NVIDIA' -or $model -notmatch 'SHIELD' -or $product -ne 'mdarcy') { throw 'The attached device is not the expected NVIDIA Shield TV Pro. Stopping.' }" ^
  "    $api = Invoke-ShieldAdb shell getprop ro.build.version.sdk;" ^
  "    if ($api -notin '28','29','30') { throw 'These installation profiles require Android 9 through 11.' }" ^
  "    Write-Host 'Shield TV Pro detected. Checking the separate test app...';" ^
  "    $installed = Invoke-ShieldAdb shell pm list packages -u $pkg;" ^
  "    if (!$installed) {" ^
  "        $kit = $null;" ^
  "        $file = 'Couchside-Test-A.apk';" ^
  "        $dirs = @($folder, $downloads);" ^
  "        foreach ($rootDir in $dirs) {" ^
  "            foreach ($sub in @('.', 'A', ($base+'/A'), ('Couchside-USB-Kit/'+$base+'/A'), ('Couchside-Test-Install/'+$base+'/A'), ('Couchside-2.0-Test-Shield/'+$base+'/A'))) {" ^
  "                $dir = Join-Path $rootDir $sub;" ^
  "                if (Test-Path -LiteralPath (Join-Path $dir $file) -PathType Leaf) { $kit = $dir; break }" ^
  "            }" ^
  "            if ($kit) { break }" ^
  "        }" ^
  "        if (!$kit) {" ^
  "            $archive = $null;" ^
  "            foreach ($dir in $dirs) {" ^
  "                if (!(Test-Path -LiteralPath $dir -PathType Container)) { continue }" ^
  "                foreach ($zip in (Get-ChildItem -LiteralPath $dir -Filter '*.zip' -File)) {" ^
  "                    if ($zip.Length -in 51612193,52162693 -and $known.ContainsKey((Get-FileDigest $zip.FullName))) { $archive = $zip.FullName; break }" ^
  "                }" ^
  "                if ($archive) { break }" ^
  "            }" ^
  "            if (!$archive) {" ^
  "                Write-Host 'Choose the Couchside ZIP or the extracted Couchside-Test-A.apk in the file picker.';" ^
  "                Add-Type -AssemblyName System.Windows.Forms;" ^
  "                $dialog = New-Object System.Windows.Forms.OpenFileDialog;" ^
  "                $dialog.Title = 'Choose the Couchside kit ZIP or reference APK';" ^
  "                $dialog.Filter = 'Couchside kit or reference APK|*.zip;*.apk';" ^
  "                if ($dialog.ShowDialog() -ne 'OK') { throw 'No file selected. No install attempted.' }" ^
  "                $pick = $dialog.FileName;" ^
  "                $dialog.Dispose();" ^
  "                if ($pick -like '*.apk') { $kit = Split-Path -Parent $pick; $file = Split-Path -Leaf $pick }" ^
  "                elseif ($known.ContainsKey((Get-FileDigest $pick))) { $archive = $pick }" ^
  "                else { throw 'For Couchside-USB-Setup.zip use Extract All, then run the installer in the extracted folder.' }" ^
  "            }" ^
  "            if ($archive) {" ^
  "                Write-Host 'Verified your benchmark ZIP. Extracting...';" ^
  "                $outDir = Join-Path (Split-Path -Parent $archive) ('Shield-USB-' + [guid]::NewGuid().ToString('N').Substring(0,8));" ^
  "                Expand-Archive -LiteralPath $archive -DestinationPath $outDir;" ^
  "                $kit = Join-Path $outDir ($base + '/A');" ^
  "            }" ^
  "        }" ^
  "        $apk = Join-Path $kit $file;" ^
  "        $dm = Join-Path $kit 'Couchside-Test-A.dm';" ^
  "        if (!(Test-Path -LiteralPath $dm -PathType Leaf)) { throw 'The matching Couchside-Test-A.dm is missing. Use Extract All before launching.' }" ^
  "        if ((Get-FileDigest $apk) -ne $hashA -or (Get-FileDigest $dm) -ne $hashDM) { throw 'The APK or its matching profile failed verification. No installation attempted.' }" ^
  "        Write-Host 'Installing Couchside 2.0 Test A and its profile. This may take a few minutes...';" ^
  "        $result = Invoke-ShieldAdb install-multiple -R --pkg $pkg $apk $dm;" ^
  "        if ($result -notmatch 'Success' -or (Get-TestDigest) -ne $hashA) { throw ('Cannot confirm install. Android reported ' + $result) }" ^
  "        Write-Host 'Reference build A verified. Files:' $kit;" ^
  "    } elseif ($installed -eq ('package:' + $pkg)) {" ^
  "        $digest = Get-TestDigest;" ^
  "        if ($digest -eq $hashA) { Write-Host 'Reference A is already installed. Opening it.' }" ^
  "        elseif ($digest -eq $hashBC) { Write-Host 'Diagnostics B/C is already installed. Opening it without replacing it.' }" ^
  "        else { throw 'A different test build is installed. Nothing was replaced.' }" ^
  "    } else { throw 'Unexpected package information. Nothing was replaced.' }" ^
  "    $launch = Invoke-ShieldAdb shell am start -W -n ($pkg + '/com.buddyhug.couchside.MainActivity');" ^
  "    if ($launch -notmatch 'Status:\s+ok') { throw 'The test app is installed. Open the blue 2.0 TEST tile on your Shield.' }" ^
  "    Write-Host 'SUCCESS - Couchside 2.0 Test opened on your Shield.' -ForegroundColor Green;" ^
  "} catch {" ^
  "    Write-Host ('Stopped. ' + $_.Exception.Message) -ForegroundColor Yellow;" ^
  "    exit 1;" ^
  "}"
set "USB_RESULT=%ERRORLEVEL%"
echo.
pause
exit /b %USB_RESULT%
