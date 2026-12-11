@echo off
setlocal
rem Windows launcher for the Gradle wrapper checked into this repository.
set "APP_HOME=%~dp0"
set "JAVA_EXE=java.exe"
if defined JAVA_HOME set "JAVA_EXE=%JAVA_HOME:"=%\bin\java.exe"
if defined JAVA_HOME if not exist "%JAVA_EXE%" (
    echo ERROR: JAVA_HOME does not point to a JDK. 1>&2
    exit /b 1
)
if not exist "%APP_HOME%gradle\wrapper\gradle-wrapper.jar" (
    echo ERROR: gradle-wrapper.jar is missing. 1>&2
    exit /b 1
)
if not exist "%APP_HOME%gradle\wrapper\gradle-wrapper.properties" (
    echo ERROR: gradle-wrapper.properties is missing. 1>&2
    exit /b 1
)
"%JAVA_EXE%" %JAVA_OPTS% %GRADLE_OPTS% "-Dorg.gradle.appname=gradlew" -classpath "%APP_HOME%gradle\wrapper\gradle-wrapper.jar" org.gradle.wrapper.GradleWrapperMain %*
exit /b %ERRORLEVEL%
