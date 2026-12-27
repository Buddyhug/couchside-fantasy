@echo off
setlocal
pushd "%~dp0" || exit /b 1
title Couchside Labs - Shield USB
if not exist "runtime\python.exe" (
    echo Choose Extract All on the ZIP, then run Install Couchside Labs from the extracted folder.
    pause
    popd
    exit /b 1
)
"runtime\python.exe" -B "labs.py"
set "result=%errorlevel%"
echo.
pause
popd
exit /b %result%
