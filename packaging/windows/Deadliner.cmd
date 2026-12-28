@echo off
setlocal DisableDelayedExpansion
start "" /D "%~dp0." "%~dp0runtime\bin\javaw.exe" @launch.args %*
