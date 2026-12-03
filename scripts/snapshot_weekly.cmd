@echo off
rem Runs snapshot.py once the weekly cohort closes on Monday. Logged by date.

setlocal
set REPO=%~dp0..
set LOGDIR=%REPO%\logs
if not exist "%LOGDIR%" mkdir "%LOGDIR%"

for /f %%d in ('powershell -NoProfile -Command "Get-Date -Format yyyy-MM-dd"') do set TODAY=%%d
set LOG=%LOGDIR%\snapshot-%TODAY%.log

echo ==== %DATE% %TIME% ==== >> "%LOG%"

cd /d "%REPO%"
python scripts\snapshot.py >> "%LOG%" 2>&1
echo [exit] %ERRORLEVEL% >> "%LOG%"
rem Publish new snapshot files (docs only, direct push allowed by WORKFLOW 7).
git add docs\metrics\*.md >> "%LOG%" 2>&1
git diff --cached --quiet -- docs\metrics || git commit -m "docs(metrics): weekly snapshot %TODAY%" -- docs\metrics >> "%LOG%" 2>&1
git push >> "%LOG%" 2>&1
echo [publish] %ERRORLEVEL% >> "%LOG%"
endlocal
