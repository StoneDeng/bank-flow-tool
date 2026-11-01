@echo off
chcp 936 >nul 2>&1
echo ============================================
echo   银行流水分析工具 - 一键发布脚本
echo ============================================
echo.

cd /d "%~dp0"

:: 1. Maven 构建
echo [1/4] Maven 构建中...
call mvn clean package -DskipTests -q
if %errorlevel% neq 0 (
    echo.
    echo *** Maven 构建失败，请检查错误信息 ***
    pause
    exit /b 1
)
echo    OK

:: 2. 创建发布目录
echo [2/4] 创建发布目录...
if not exist "release\jre" mkdir "release\jre"
echo    OK

:: 3. 复制 JAR 和配置文件
echo [3/4] 复制发布文件...
copy /y "target\bank-flow-tool-1.0-SNAPSHOT.jar" "release\bank-flow-tool.jar" >nul
:: 配置文件通常在 target\classes 下，如果用户修改过 application.properties 需要一并复制
if exist "target\classes\application.properties" (
    copy /y "target\classes\application.properties" "release\application.properties" >nul
) else (
    echo    未找到 target\classes\application.properties，若 Jar 内部已打包则可忽略
    if exist "release\application.properties" del /f "release\application.properties"
)
echo    OK

:: 4. 检查 JRE
echo [4/4] 检查 JRE...
if exist "release\jre\bin\javaw.exe" (
    echo    JRE 已存在，跳过
) else (
    echo.
    echo    *** 未检测到内置 JRE ***
    echo.
    echo    请前往以下地址下载：
    echo    https://adoptium.net/temurin/releases/
    echo    选择 Windows x64 JRE 的 .zip 版本
    echo.
    echo    解压后将内容放入 release\jre\ 目录
    echo    确保 release\jre\bin\javaw.exe 存在即可
    echo.
)

echo.
echo ============================================
echo   发布完成
echo ============================================
echo.
echo   发布目录：release\
echo   运行方式：双击 release\启动.bat
echo.
echo   首次使用须知：
echo   1. 将 JRE 放入 release\jre\
echo   2. 双击运行 release\启动.bat
echo   3. 选择案件目录进行分析
echo.
pause
