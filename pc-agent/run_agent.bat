@echo off
chcp 65001 >nul
title 부엉이 PC 에이전트
cd /d "%~dp0"

where python >nul 2>nul
if errorlevel 1 (
  echo.
  echo  Python 이 설치되어 있지 않습니다.
  echo  https://www.python.org/downloads/ 에서 설치할 때
  echo  "Add python.exe to PATH" 를 꼭 체크하세요.
  echo.
  pause
  exit /b 1
)

echo 패키지를 확인합니다...
python -m pip install --quiet --disable-pip-version-check -r requirements.txt

echo.
python agent.py
echo.
pause
