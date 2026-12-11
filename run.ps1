# run.ps1 - build and launch the Swing app without an IDE (Windows PowerShell 5+)
#
# Usage:
#   .\run.ps1                  # clean build, then launch (default)
#   .\run.ps1 -NoBuild         # launch using existing target\classes
#   .\run.ps1 -Pause           # keep the console open after the app exits
#
# Why "clean" by default: incremental compiling leaves stale inner-class files
# (e.g. Foo$Result.class from an older JDK) while the outer class is rebuilt,
# which shows up at runtime as NoSuchMethodError ...access$xxx. A clean build
# in one javac run keeps every nested class in sync.

param(
    [switch]$NoBuild,
    [switch]$Pause
)

$ErrorActionPreference = 'Stop'

$root = Split-Path -Parent $MyInvocation.MyCommand.Path
Set-Location $root

# 控制台与管道统一为 UTF-8：logback 的 STDOUT/FILE encoder 已是 UTF-8，
# 而 Windows PowerShell 5 默认代码页为 GBK，不统一会把中文日志显示成乱码。
$utf8 = New-Object System.Text.UTF8Encoding($false)
[Console]::OutputEncoding = $utf8
[Console]::InputEncoding = $utf8
$OutputEncoding = $utf8

function Fail([string]$message) {
    Write-Host ""
    Write-Host "[ERROR] $message" -ForegroundColor Red
    if ($Pause) { Read-Host "Press Enter to close" }
    exit 1
}

# ---------- toolchain ----------
$mvnCmd = Get-Command mvn -ErrorAction SilentlyContinue
if (-not $mvnCmd) { Fail "maven (mvn) not found on PATH." }

$java = $null
if ($env:JAVA_HOME) {
    $candidate = Join-Path $env:JAVA_HOME 'bin\java.exe'
    if (Test-Path $candidate) { $java = $candidate }
}
if (-not $java) {
    $candidate = 'C:\Program Files\Java\jdk-12.0.1\bin\java.exe'
    if (Test-Path $candidate) { $java = $candidate }
}
if (-not $java) {
    $javaCmd = Get-Command java -ErrorAction SilentlyContinue
    if ($javaCmd) { $java = $javaCmd.Source }
}
if (-not $java) { Fail "java.exe not found. Set JAVA_HOME or put java on PATH." }

Write-Host "java: $java"
Write-Host "mvn : $($mvnCmd.Source)"

# ---------- 1. build ----------
if ($NoBuild) {
    Write-Host "[1/3] build skipped (-NoBuild)"
} else {
    Write-Host "[1/3] mvn -o clean compile ..."
    & $mvnCmd.Source -o -q clean compile
    if ($LASTEXITCODE -ne 0) { Fail "compile failed, see messages above." }
}

$classesDir = Join-Path $root 'target\classes'
if (-not (Test-Path $classesDir)) {
    Fail "target\classes not found. Run without -NoBuild first."
}

# ---------- 2. runtime classpath ----------
Write-Host "[2/3] resolving runtime classpath ..."
$cpFile = Join-Path $root 'target\cp.txt'
if (-not (Test-Path $cpFile)) {
    & $mvnCmd.Source -o -q dependency:build-classpath "-Dmdep.outputFile=$cpFile"
    if ($LASTEXITCODE -ne 0) { Fail "failed to resolve dependency classpath." }
}
$deps = (Get-Content $cpFile -Raw).Trim()
if (-not $deps) { Fail "classpath file is empty: $cpFile" }

# ---------- 3. launch ----------
Write-Host "[3/3] launching com.bankflow.ui.BankFlowUI"
Write-Host "      logs: $root\logs"
Write-Host ""

$watch = [System.Diagnostics.Stopwatch]::StartNew()
# 堆设置：实测 8GB 机器上 40 万行分析常驻堆约 0.5~0.7GB，6g 会让 JVM 申请超过
# 可用物理内存/页面文件的提交量，直接以 native OOM（Failed to commit area）崩溃。
# 这里固定 2g，留够分析余量又不会超出机器可提交内存。
& $java '-Dfile.encoding=UTF-8' '-Dsun.jnu.encoding=UTF-8' '-Xmx2g' '-cp' "$classesDir;$deps" 'com.bankflow.ui.BankFlowUI'
$exitCode = $LASTEXITCODE
$watch.Stop()

Write-Host ""
Write-Host ("app exited: code={0}, elapsed={1:0.0}s" -f $exitCode, $watch.Elapsed.TotalSeconds)

if ($exitCode -ne 0) {
    $errorLog = Get-ChildItem (Join-Path $root 'logs') -Filter 'bankflow-error*.log' -ErrorAction SilentlyContinue |
        Sort-Object LastWriteTime -Descending | Select-Object -First 1
    if ($errorLog) {
        Write-Host ""
        Write-Host "--- tail of $($errorLog.Name) ---" -ForegroundColor Yellow
        Get-Content $errorLog.FullName -Tail 30 -Encoding UTF8
    }
}

if ($Pause) { Read-Host "Press Enter to close" }
exit $exitCode
