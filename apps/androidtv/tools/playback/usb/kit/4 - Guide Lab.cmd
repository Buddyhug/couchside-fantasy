@echo off
setlocal
pushd "%~dp0"
title Couchside 2.0 Test - Shield
if not exist "runtime\python.exe" (
    echo Please use Extract All on the zip and open 4 - Guide Lab from the extracted folder.
    pause
    exit /b 1
)
"runtime\python.exe" -B "guide.py" --catalog
echo.
pause
popd
endlocal
