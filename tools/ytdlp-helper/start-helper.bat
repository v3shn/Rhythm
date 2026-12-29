@echo off
setlocal
cd /d "%~dp0"
if not exist ".venv\Scripts\python.exe" echo Setting up for the first time. This can take a minute.
if not exist ".venv\Scripts\python.exe" py -3 -m venv .venv
rem YouTube changes often, so update yt-dlp at every start.
".venv\Scripts\python.exe" -m pip install --quiet --disable-pip-version-check --upgrade yt-dlp yt-dlp-ejs
if errorlevel 1 echo Could not update yt-dlp. Trying the installed version.
".venv\Scripts\python.exe" rhythm_helper.py %*
pause
