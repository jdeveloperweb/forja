@echo off
rem Forja no Windows: forja up | status | logs | pull <modelo> | password | update | down
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0forja.ps1" %*
