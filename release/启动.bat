@echo off
chcp 65001 >nul 2>&1
title 银行流水智能分析工具
cd /d "%~dp0"
rem 堆设置：40 万行分析常驻堆约 0.5~0.7GB；8GB 机器上 6g 会因提交内存不足直接崩溃，固定 2g

if exist "jre\bin\java.exe" (
    jre\bin\java.exe -Dfile.encoding=UTF-8 -Xmx2g -XX:+HeapDumpOnOutOfMemoryError -XX:HeapDumpPath=heapdump.hprof -XX:+ExitOnOutOfMemoryError -jar bank-flow-tool.jar 2>error.log
    if %errorlevel% neq 0 (
        echo.
        echo 程序启动失败，错误信息已保存到 error.log
        echo 请查看 error.log 文件了解详细错误
        echo.
        if exist heapdump.hprof (
            echo 已生成 heapdump.hprof，可用于定位内存溢出原因
            echo.
        )
        type error.log
        echo.
        pause
    )
    exit /b
)

:: 尝试系统Java
where java >nul 2>&1
if %errorlevel%==0 (
    java -Dfile.encoding=UTF-8 -Xmx2g -XX:+HeapDumpOnOutOfMemoryError -XX:HeapDumpPath=heapdump.hprof -XX:+ExitOnOutOfMemoryError -jar bank-flow-tool.jar 2>error.log
    if %errorlevel% neq 0 (
        echo.
        echo 程序启动失败，错误信息已保存到 error.log
        echo.
        type error.log
        echo.
        pause
    )
    exit /b
)

:: 都没找到，提示用户
echo.
echo ============================================
echo   未检测到Java运行环境！
echo ============================================
echo.
echo   请确认以下任一条件：
echo   1. 发布包中包含 jre 文件夹
echo   2. 电脑已安装Java 8或以上版本
echo.
echo   如未安装Java，请访问：
echo   https://adoptium.net/
echo.
pause
