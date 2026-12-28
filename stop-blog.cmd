@echo off
setlocal
cd /d "%~dp0"
if not exist ".local" exit /b 0
type nul > ".local\stop.request"
echo Stop requested for this local blog.
