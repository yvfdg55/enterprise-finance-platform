@echo off
setlocal
set MAVEN_VERSION=3.9.11
set MAVEN_HOME=%USERPROFILE%\.m2\wrapper\dists\apache-maven-%MAVEN_VERSION%
set MAVEN_BIN=%MAVEN_HOME%\apache-maven-%MAVEN_VERSION%\bin\mvn.cmd
if not exist "%MAVEN_BIN%" (
  if not exist "%MAVEN_HOME%" mkdir "%MAVEN_HOME%"
  curl.exe --fail --location --silent --show-error "https://archive.apache.org/dist/maven/maven-3/%MAVEN_VERSION%/binaries/apache-maven-%MAVEN_VERSION%-bin.zip" --output "%MAVEN_HOME%\maven.zip"
  powershell -NoProfile -Command "Expand-Archive -Force '%MAVEN_HOME%\maven.zip' '%MAVEN_HOME%'"
  del "%MAVEN_HOME%\maven.zip"
)
call "%MAVEN_BIN%" %*
exit /b %ERRORLEVEL%
