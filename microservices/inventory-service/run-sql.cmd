@echo off
rem Runs schema-update.sql against the local inventory database.
rem The password is never stored in this file. Set PGPASSWORD first, or you will be prompted.
if "%PGPASSWORD%"=="" set /p PGPASSWORD=Postgres password for user postgres: 
"C:\Program Files\PostgreSQL\18\bin\psql.exe" -h localhost -p 2001 -U postgres -d craftora_inventory -f "%~dp0src\main\resources\schema-update.sql"
