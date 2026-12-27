@echo off
setlocal
pushd "%~dp0"
title Couchside 2.0 Test - Shield
if not exist "runtime\python.exe" (
    echo Please use Extract All on the zip and open 1 - Benchmark from the extracted folder.
    pause
    exit /b 1
)
"runtime\python.exe" -B "guide.py"
echo.
pause
popd
endlocal
