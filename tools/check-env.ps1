# 万文 · 构建环境自检（Windows）
# 用法：powershell -NoProfile -ExecutionPolicy Bypass -File tools\check-env.ps1
# 目的：把「缺什么」一次说全，避免逐条撞墙（见 docs/坑与对策.md）

param(
    [string]$AndroidHome = $env:ANDROID_HOME,
    [string]$JavaHome    = $env:JAVA_HOME,
    [string]$PythonExe   = $env:PYTHON_EXECUTABLE
)

$script:fail = 0
$script:warn = 0

function Pass($m) { Write-Host ("  [OK]   " + $m) -ForegroundColor Green }
function Warn($m) { Write-Host ("  [WARN] " + $m) -ForegroundColor Yellow; $script:warn++ }
function Bad ($m) { Write-Host ("  [FAIL] " + $m) -ForegroundColor Red;    $script:fail++ }

Write-Host "`n== 1. JDK ==" -ForegroundColor Cyan
if (-not $JavaHome) {
    Bad "JAVA_HOME 未设置（需要 JDK 21；JDK 26 会导致 JVM target 冲突）"
} elseif (-not (Test-Path (Join-Path $JavaHome "bin\java.exe"))) {
    Bad "JAVA_HOME 指向的目录里没有 bin\java.exe：$JavaHome"
} else {
    $verLine = (& (Join-Path $JavaHome "bin\java.exe") -version 2>&1) -join " "
    if ($verLine -match '"(\d+)') {
        $major = [int]$Matches[1]
        if ($major -eq 21) { Pass "JDK $major（$JavaHome）" }
        else { Warn "JDK $major，建议 21（$JavaHome）" }
    } else { Warn "无法解析 java -version：$verLine" }
}

Write-Host "`n== 2. Android SDK ==" -ForegroundColor Cyan
if (-not $AndroidHome -or -not (Test-Path $AndroidHome)) {
    Bad "ANDROID_HOME 未设置或不存在：$AndroidHome"
} else {
    Pass "ANDROID_HOME = $AndroidHome"

    $platforms = Get-ChildItem (Join-Path $AndroidHome "platforms") -Directory -ErrorAction SilentlyContinue |
                 Where-Object { $_.Name -match 'android-3[7-9]' }
    if ($platforms) { Pass ("platform: " + (($platforms.Name) -join ', ')) }
    else { Bad "缺少 platforms;android-37.0" }

    $bt = Get-ChildItem (Join-Path $AndroidHome "build-tools") -Directory -ErrorAction SilentlyContinue |
          Where-Object { $_.Name -match '^3[7-9]' }
    if ($bt) { Pass ("build-tools: " + (($bt.Name) -join ', ')) }
    else { Bad "缺少 build-tools;37.0.0" }

    $cm = Join-Path $AndroidHome "cmake\3.31.6"
    if (Test-Path $cm) { Pass "cmake 3.31.6" } else { Bad "缺少 cmake;3.31.6" }

    $ndkRoot = Join-Path $AndroidHome "ndk"
    $ndkOk = $false
    if (Test-Path $ndkRoot) {
        foreach ($d in Get-ChildItem $ndkRoot -Directory) {
            # 坑：下载中断会留没有 source.properties 的残缺目录
            if (Test-Path (Join-Path $d.FullName "source.properties")) {
                Pass ("ndk " + $d.Name + "（source.properties 存在）")
                $ndkOk = $true
            } else {
                Bad ("ndk " + $d.Name + " 是残缺目录（缺 source.properties），删掉重装")
            }
        }
    }
    if (-not $ndkOk -and -not (Test-Path $ndkRoot)) { Bad "缺少 ndk;30.0.16248370" }
}

Write-Host "`n== 3. Python（生成 OpenCC 数据用）==" -ForegroundColor Cyan
if (-not $PythonExe) {
    $cand = @("python.exe", "C:\ProgramData\miniconda3\python.exe") |
            Where-Object { try { & $_ --version *> $null; $true } catch { $false } } |
            Select-Object -First 1
    if ($cand) { Warn "PYTHON_EXECUTABLE 未设置，但找到可用：$cand" }
    else { Bad "找不到 Python；设 PYTHON_EXECUTABLE 指向 python.exe（注意 Windows 上没有 python3）" }
} elseif (-not (Test-Path $PythonExe)) {
    Bad "PYTHON_EXECUTABLE 指向的文件不存在：$PythonExe"
} else {
    $pv = (& $PythonExe --version 2>&1) -join " "
    Pass "Python：$PythonExe（$pv）"
}

Write-Host "`n== 4. 仓库 git 配置（Windows 必查）==" -ForegroundColor Cyan
Push-Location (Split-Path $PSScriptRoot -Parent)
$symlinks = (& git config --get core.symlinks) 2>$null
$autocrlf = (& git config --get core.autocrlf) 2>$null
$eol      = (& git config --get core.eol) 2>$null
if ($symlinks -eq "true") { Pass "core.symlinks = true" }
else { Bad "core.symlinks 不是 true → assets 的符号链接会退化成文本文件" }
if ($autocrlf -eq "false") { Pass "core.autocrlf = false" }
else { Bad "core.autocrlf 不是 false → 资源会被写成 CRLF，键盘渲染空白" }
if ($eol -eq "lf") { Pass "core.eol = lf" } else { Warn "core.eol 建议设为 lf" }

# 抽查一个资源文件是否真的没被 CRLF 污染
$sample = "apps\android\app\src\main\assets\shared\default.yaml"
if (Test-Path $sample) {
    $bytes = [IO.File]::ReadAllBytes((Resolve-Path $sample))
    $cr = 0; foreach ($b in $bytes) { if ($b -eq 13) { $cr++ } }
    if ($cr -eq 0) { Pass "default.yaml 无 CR（$($bytes.Length) 字节，期望 1365）" }
    else { Bad "default.yaml 含 $cr 个 CR → 资源被 CRLF 污染，按 docs/坑与对策.md 第 4 条修" }
} else {
    Warn "找不到抽样文件 $sample（submodule 可能未初始化）"
}
Pop-Location

Write-Host "`n== 汇总 ==" -ForegroundColor Cyan
if ($script:fail -eq 0) {
    Write-Host "  全部通过（警告 $script:warn 项）。可以构建。" -ForegroundColor Green
    exit 0
} else {
    Write-Host "  $script:fail 项失败、$script:warn 项警告。按上面 [FAIL] 修完再构建。" -ForegroundColor Red
    exit 1
}
