@echo off
setlocal

echo.
echo === MeetingCopilot Installer Builder ===
echo.

REM Check Java
java --version >nul 2>nul
if not %ERRORLEVEL%==0 (
    echo ERROR: Java 17+ not found!
    echo Install Amazon Corretto 17 from:
    echo https://docs.aws.amazon.com/corretto/latest/corretto-17-ug/downloads-list.html
    pause
    exit /b 1
)

REM Check jpackage
jpackage --version >nul 2>nul
if not %ERRORLEVEL%==0 (
    echo ERROR: jpackage not found! Make sure you have JDK 17+ installed, not just JRE.
    pause
    exit /b 1
)

echo [1/3] Building fat JAR...
call gradlew.bat fatJar
if not %ERRORLEVEL%==0 (
    echo ERROR: Build failed!
    pause
    exit /b 1
)

echo.
echo [2/3] Creating Windows installer...
if not exist "build\installer" mkdir build\installer

jpackage --input build\libs --main-jar meeting-copilot-pro-3.0.0-all.jar --main-class copilot.MeetingCopilotApp --name MeetingCopilot --app-version 3.0.0 --vendor "MeetingCopilot" --description "AI-Powered Meeting Assistant" --type exe --dest build\installer --java-options "--enable-native-access=ALL-UNNAMED" --win-menu --win-shortcut --win-dir-chooser

if not %ERRORLEVEL%==0 (
    echo.
    echo WARNING: .exe failed. Trying .msi instead...
    jpackage --input build\libs --main-jar meeting-copilot-pro-3.0.0-all.jar --main-class copilot.MeetingCopilotApp --name MeetingCopilot --app-version 3.0.0 --vendor "MeetingCopilot" --description "AI-Powered Meeting Assistant" --type msi --dest build\installer --java-options "--enable-native-access=ALL-UNNAMED" --win-menu --win-shortcut --win-dir-chooser
)

echo.
echo [3/3] Creating portable app...
if not exist "build\portable" mkdir build\portable

jpackage --input build\libs --main-jar meeting-copilot-pro-3.0.0-all.jar --main-class copilot.MeetingCopilotApp --name MeetingCopilot --app-version 3.0.0 --type app-image --dest build\portable --java-options "--enable-native-access=ALL-UNNAMED"

echo.
echo ============================================================
echo   BUILD COMPLETE!
echo.
echo   Installer: build\installer\MeetingCopilot-3.0.0.exe
echo   Portable:  build\portable\MeetingCopilot\MeetingCopilot.exe
echo ============================================================
echo.
pause
