@echo off
setlocal
pushd "%~dp0" || exit /b 1
title Couchside Labs - Shield USB
if not exist "runtime\python.exe" (
    echo Choose Extract All on the ZIP, then run Restore Test E from the extracted folder.
    pause
    popd
    exit /b 1
)
"runtime\python.exe" -B "labs.py" --restore-e
set "result=%errorlevel%"
echo.
pause
popd
exit /b %result%
