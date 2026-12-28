@echo off
setlocal
pushd "%~dp0" || exit /b 1
title Couchside Labs IPTV - Perfetto R2 for Suite 2.1.1
if not exist "runtime\python.exe" (
  echo Use Extract All in a new folder before starting.
  pause
  popd
  exit /b 1
)
"runtime\python.exe" -B -m bench2.tracing
set "result=%errorlevel%"
echo.
pause
popd
exit /b %result%
