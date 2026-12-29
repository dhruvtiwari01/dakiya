@echo off
setlocal
set MAVEN_VERSION=3.9.9
if "%MAVEN_USER_HOME%"=="" set MAVEN_USER_HOME=%USERPROFILE%\.m2
set MAVEN_HOME_DIR=%MAVEN_USER_HOME%\wrapper\dists\apache-maven-%MAVEN_VERSION%
set MAVEN_BIN=%MAVEN_HOME_DIR%\apache-maven-%MAVEN_VERSION%\bin\mvn.cmd
if not exist "%MAVEN_BIN%" (
  if not exist "%MAVEN_HOME_DIR%" mkdir "%MAVEN_HOME_DIR%"
  set ARCHIVE=%MAVEN_HOME_DIR%\apache-maven-%MAVEN_VERSION%-bin.zip
  if not exist "%ARCHIVE%" powershell -NoProfile -ExecutionPolicy Bypass -Command "Invoke-WebRequest -Uri 'https://repo.maven.apache.org/maven2/org/apache/maven/apache-maven/%MAVEN_VERSION%/apache-maven-%MAVEN_VERSION%-bin.zip' -OutFile '%MAVEN_HOME_DIR%\apache-maven-%MAVEN_VERSION%-bin.zip'"
  powershell -NoProfile -ExecutionPolicy Bypass -Command "Expand-Archive -Force '%MAVEN_HOME_DIR%\apache-maven-%MAVEN_VERSION%-bin.zip' '%MAVEN_HOME_DIR%'"
)
call "%MAVEN_BIN%" %*
exit /b %ERRORLEVEL%
