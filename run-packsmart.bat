@echo off
setlocal
cd /d "%~dp0"

if not defined JAVA_HOME (
  if exist "%USERPROFILE%\.jdks\temurin-21.0.13\bin\java.exe" (
    set "JAVA_HOME=%USERPROFILE%\.jdks\temurin-21.0.13"
  ) else if exist "%USERPROFILE%\.jdks\openjdk-26.0.1\bin\java.exe" (
    set "JAVA_HOME=%USERPROFILE%\.jdks\openjdk-26.0.1"
  )
)
if defined JAVA_HOME set "PATH=%JAVA_HOME%\bin;%PATH%"

set "MVN_CMD="
where mvn >nul 2>nul && set "MVN_CMD=mvn"
if not defined MVN_CMD (
  for /f "delims=" %%F in ('dir /b /s "%USERPROFILE%\.m2\wrapper\dists\*mvn.cmd" 2^>nul') do (
    set "MVN_CMD=%%F"
  )
)

if not defined MVN_CMD (
  echo Maven was not found on PATH or in %USERPROFILE%\.m2\wrapper.
  echo Please run PackSmartApplication from IntelliJ IDEA instead.
  pause
  exit /b 1
)

echo Starting PackSmart v4...
echo Once ready, your browser will open http://localhost:8080
echo Press Ctrl+C in this window to stop the server.
echo.

start "" /b powershell -NoProfile -Command "for ($i=0; $i -lt 40; $i++) { Start-Sleep -Milliseconds 500; try { $r = Invoke-WebRequest -Uri 'http://localhost:8080/api/status' -UseBasicParsing -TimeoutSec 1; if ($r.StatusCode -eq 200) { Start-Process 'http://localhost:8080'; break } } catch {} }"

call "%MVN_CMD%" spring-boot:run
if errorlevel 1 pause
