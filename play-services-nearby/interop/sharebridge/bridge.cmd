@echo off
setlocal
cd /d "%~dp0"
set "PY=%~dp0.venv\Scripts\python.exe"
if not exist "%PY%" (
  python -c "import sys,struct; assert sys.version_info[:2]==(3,14) and struct.calcsize('P')==8" || (
    echo Install 64-bit Python 3.14 for Windows and reopen this terminal.
    exit /b 1
  )
  python -m venv .venv || exit /b 1
)
if not exist ".venv\installed.txt" (
  "%PY%" -m pip install --only-binary=:all: -r requirements.txt || exit /b 1
  "%PY%" build_bindings.py || exit /b 1
  echo ready > ".venv\installed.txt"
)
if /i "%~1"=="test" (
  "%PY%" verify.py
) else (
  "%PY%" share.py %*
)
