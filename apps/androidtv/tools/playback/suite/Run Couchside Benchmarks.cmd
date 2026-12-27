@echo off
setlocal
pushd "%~dp0" || exit /b 1
title Couchside Benchmark Suite - Build H
if not exist "runtime\python.exe" (
  echo Use Extract All on the full suite ZIP first.
  pause
  popd
  exit /b 1
)
"runtime\python.exe" -B -m suite.runner
set "result=%errorlevel%"
echo.
pause
popd
exit /b %result%
