@echo off
setlocal
if not exist "%JAVA_HOME%\bin\java.exe" (
  if exist "C:\Program Files\Java\jdk-21\bin\java.exe" (
    set "JAVA_HOME=C:\Program Files\Java\jdk-21"
  )
)
mvn %*
