@echo off
rem 编译示例插件（Windows）。产出 build\hello-zenith.jar
rem 需要 JDK 21+ 和 app\src\main\assets\ZenithProxy.jar

setlocal
set ROOT=%~dp0
set PROXY_JAR=%ROOT%..\..\..\app\src\main\assets\ZenithProxy.jar
if not "%~1"=="" set PROXY_JAR=%~1
set WORK=%ROOT%build
set OUT=%WORK%\hello-zenith.jar

if not exist "%PROXY_JAR%" (
  echo 找不到 %PROXY_JAR%
  echo 把 ZenithProxy.jar 放到 app\src\main\assets\ 下，或用第一个参数指定路径
  exit /b 1
)

if exist "%WORK%" rmdir /s /q "%WORK%"
mkdir "%WORK%\classes" || exit /b 1

echo 编译 ...
dir /s /b "%ROOT%src\*.java" > "%WORK%\sources.txt"
javac --release 21 -proc:none -encoding UTF-8 -cp "%PROXY_JAR%" -d "%WORK%\classes" @"%WORK%\sources.txt" || exit /b 1

xcopy /e /i /y "%WORK%\classes\*" "%WORK%\" >nul
xcopy /e /i /y "%ROOT%res\*" "%WORK%\" >nul
rmdir /s /q "%WORK%\classes"

pushd "%WORK%"
jar --create --file "%OUT%" . || (popd & exit /b 1)
popd

echo 完成：%OUT%
endlocal
