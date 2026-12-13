@echo off
cd /d "%~dp0"
set BIND=0.0.0.0
ipconfig | findstr IPv4
echo Server URL = http://IPv4:8787
where py >nul 2>nul && (py -3 server.py) || python server.py
pause
