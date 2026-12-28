@echo off
setlocal
pushd "%~dp0" || exit /b 1
title Couchside Labs IPTV - Benchmark Suite 2.1.1
if not exist "runtime\python.exe" (
  echo Use Extract All on Couchside-Benchmark-Suite-2.1.1.zip before starting.
  pause
  popd
  exit /b 1
)
"runtime\python.exe" -B -m bench2.main --check-shield
set "result=%errorlevel%"
echo.
pause
popd
exit /b %result%
