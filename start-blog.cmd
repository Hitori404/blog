@echo off
setlocal
cd /d "%~dp0"
if not exist "target\blog.jar" (
    call mvnw.cmd -ntp verify
    if errorlevel 1 goto failed
)
if not defined BLOG_PORT set "BLOG_PORT=8080"
if not exist ".local" mkdir ".local"
copy /Y "target\blog.jar" ".local\blog.jar" >nul
if errorlevel 1 goto failed
set "EXAMPLES=false"
if not exist "data\blog.mv.db" set "EXAMPLES=true"
echo Open http://127.0.0.1:%BLOG_PORT%/ after startup.
echo Press Ctrl+C or run stop-blog.cmd to stop.
java -jar ".local\blog.jar" --blog.desktop=true --blog.examples=%EXAMPLES%
if errorlevel 1 goto failed
exit /b 0
:failed
echo Check whether the blog is already running and review the errors above.
pause
exit /b 1
