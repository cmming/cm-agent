[CmdletBinding()]
param(
    [Parameter(Mandatory)] [string] $JavaHome,
    [Parameter(Mandatory)] [string] $ServerJar,
    [Parameter(Mandatory)] [string] $OutputDirectory,
    [string] $PostgresDirectory,
    [string] $PostgresZip,
    [string] $DesktopSourceDirectory = (Join-Path (Split-Path -Parent $PSScriptRoot) 'cm-agent-desktop'),
    [string] $AppName = 'CM Agent'
)

$ErrorActionPreference = 'Stop'
if ([System.Runtime.InteropServices.RuntimeInformation]::OSArchitecture -ne 'X64' -or
        [System.Environment]::OSVersion.Platform -ne [System.PlatformID]::Win32NT) {
    throw '桌面应用包需要在 Windows x64 上构建。'
}

if ($PostgresDirectory -and $PostgresZip) {
    throw '请只指定 -PostgresDirectory 或 -PostgresZip 之一，不能同时提供。'
}

$javaDirectory = (Resolve-Path -LiteralPath $JavaHome).Path
$release = Get-Content -Raw -LiteralPath (Join-Path $javaDirectory 'release')
if ($release -notmatch '(?m)^JAVA_VERSION="21(?:\.|")' -or $release -notmatch '(?m)^OS_ARCH="(?:amd64|x86_64)"') {
    throw '请选择 Windows x64 的 JDK 21。'
}
$jlink = Join-Path $javaDirectory 'bin/jlink.exe'
$jmods = Join-Path $javaDirectory 'jmods'
if (!(Test-Path -LiteralPath $jlink -PathType Leaf) -or !(Test-Path -LiteralPath $jmods -PathType Container)) {
    throw '指定的 JDK 缺少 jlink.exe 或 jmods 目录。'
}

$desktopSource = (Resolve-Path -LiteralPath $DesktopSourceDirectory).Path
$electronDist = Join-Path $desktopSource 'node_modules/electron/dist'
if (!(Test-Path -LiteralPath (Join-Path $electronDist 'electron.exe') -PathType Leaf)) {
    throw '未找到 Electron 运行时，请先在 cm-agent-desktop 目录执行 npm install。'
}

$output = [IO.Directory]::CreateDirectory([IO.Path]::GetFullPath($OutputDirectory)).FullName
$appOutput = Join-Path $output $AppName
if (Test-Path -LiteralPath $appOutput) {
    throw "输出目录中已存在同名桌面产物：$appOutput，请选择新的输出目录或先清理旧目录。"
}
$sourceJar = (Resolve-Path -LiteralPath $ServerJar).Path

Add-Type -AssemblyName System.IO.Compression
Add-Type -AssemblyName System.IO.Compression.FileSystem

function Set-DesktopServerJar([string] $Path) {
    $zip = [IO.Compression.ZipFile]::Open($Path, [IO.Compression.ZipArchiveMode]::Update)
    try {
        $manifestEntry = $zip.GetEntry('META-INF/MANIFEST.MF')
        $launcher = $zip.GetEntry('BOOT-INF/classes/com/cmagent/server/WindowsPilotLauncher.class')
        if (!$manifestEntry -or !$launcher -or !$zip.GetEntry('org/springframework/boot/loader/launch/JarLauncher.class')) {
            throw '输入必须是包含 WindowsPilotLauncher 的 Spring Boot 可执行 JAR，请先执行 package spring-boot:repackage。'
        }
        $manifestReader = [IO.StreamReader]::new($manifestEntry.Open())
        try {
            $manifest = $manifestReader.ReadToEnd()
        } finally {
            $manifestReader.Dispose()
        }
        if ($manifest -notmatch '(?m)^Start-Class: com\.cmagent\.server\.CmAgentServerApplication\r?$') {
            throw '输入 JAR 的服务入口与仓库的服务端应用不一致。'
        }
        $manifest = $manifest -replace '(?m)^Start-Class: com\.cmagent\.server\.CmAgentServerApplication(?=\r?$)',
                'Start-Class: com.cmagent.server.WindowsPilotLauncher'
        $manifestEntry.Delete()
        $updatedManifest = $zip.CreateEntry('META-INF/MANIFEST.MF')
        $manifestWriter = [IO.StreamWriter]::new($updatedManifest.Open(), [Text.UTF8Encoding]::new($false))
        try {
            $manifestWriter.Write($manifest)
        } finally {
            $manifestWriter.Dispose()
        }

        # 移除构建机本地配置，避免开发期数据库地址、密钥或内网资料进入桌面安装包。
        $localConfigurations = @($zip.Entries | Where-Object {
            $_.FullName -match '^BOOT-INF/classes/(?:config/)?(?:application[^/]*\.(?:properties|yaml|yml)|\.env[^/]*)$'
        })
        foreach ($entry in $localConfigurations) {
            $entry.Delete()
        }
    } finally {
        $zip.Dispose()
    }
}

function Resolve-PostgresRoot([string] $CandidateDirectory) {
    $resolved = (Resolve-Path -LiteralPath $CandidateDirectory).Path
    $roots = @($resolved, (Join-Path $resolved 'pgsql'))
    foreach ($root in $roots) {
        if ((Test-Path -LiteralPath (Join-Path $root 'bin/initdb.exe') -PathType Leaf) -and
                (Test-Path -LiteralPath (Join-Path $root 'bin/pg_ctl.exe') -PathType Leaf) -and
                (Test-Path -LiteralPath (Join-Path $root 'bin/postgres.exe') -PathType Leaf)) {
            return $root
        }
    }
    throw '指定的 PostgreSQL 目录缺少 bin/initdb.exe、bin/pg_ctl.exe 或 bin/postgres.exe。'
}

function Expand-PostgresZipSafely([string] $ZipPath, [string] $DestinationRoot) {
    $resolvedZip = (Resolve-Path -LiteralPath $ZipPath).Path
    $destFull = [IO.Path]::GetFullPath($DestinationRoot)
    if (!$destFull.EndsWith([IO.Path]::DirectorySeparatorChar)) {
        $destFull += [IO.Path]::DirectorySeparatorChar
    }
    $archive = [IO.Compression.ZipFile]::OpenRead($resolvedZip)
    try {
        foreach ($entry in $archive.Entries) {
            $normalizedRelative = $entry.FullName -replace '/', '\'
            $targetPath = [IO.Path]::GetFullPath((Join-Path $DestinationRoot $normalizedRelative))
            if (!$targetPath.StartsWith($destFull, [StringComparison]::OrdinalIgnoreCase)) {
                throw "PostgreSQL 压缩包包含非法路径：$($entry.FullName)"
            }
            if ($entry.FullName.EndsWith('/')) {
                [IO.Directory]::CreateDirectory($targetPath) | Out-Null
            } else {
                $parent = Split-Path -Parent $targetPath
                if ($parent) {
                    [IO.Directory]::CreateDirectory($parent) | Out-Null
                }
                [IO.Compression.ZipFileExtensions]::ExtractToFile($entry, $targetPath, $true)
            }
        }
    } finally {
        $archive.Dispose()
    }
}

function Copy-EmbeddedPostgresRuntime([string] $SourceRoot, [string] $TargetDirectory) {
    $postgresExe = Join-Path $SourceRoot 'bin/postgres.exe'
    $versionOutput = (& $postgresExe --version 2>&1 | Out-String).Trim()
    if ($LASTEXITCODE -ne 0 -or $versionOutput -notmatch '(?i)PostgreSQL\)\s+16(?:\.\d+|\b)') {
        throw "内嵌数据库必须为 PostgreSQL 16，当前检测到：$versionOutput"
    }
    [IO.Directory]::CreateDirectory($TargetDirectory) | Out-Null
    foreach ($subdir in @('bin', 'lib', 'share')) {
        $src = Join-Path $SourceRoot $subdir
        if (!(Test-Path -LiteralPath $src -PathType Container)) {
            throw "PostgreSQL 16 运行时缺少必需目录：$subdir"
        }
        Copy-Item -LiteralPath $src -Destination (Join-Path $TargetDirectory $subdir) -Recurse -Force
    }
}

$buildName = 'cm-agent-desktop-' + [Guid]::NewGuid().ToString('N')
$tempRoot = (Resolve-Path -LiteralPath ([IO.Path]::GetTempPath())).Path
$build = New-Item -ItemType Directory -Path (Join-Path $tempRoot $buildName)
try {
    $stageApp = Join-Path $build.FullName $AppName
    Copy-Item -LiteralPath $electronDist -Destination $stageApp -Recurse -Force
    Rename-Item -LiteralPath (Join-Path $stageApp 'electron.exe') -NewName "$AppName.exe"
    $defaultAsar = Join-Path $stageApp 'resources/default_app.asar'
    if (Test-Path -LiteralPath $defaultAsar) {
        Remove-Item -LiteralPath $defaultAsar -Force
    }

    # 放入 Electron 主进程、preload、启动加载页与图标（不含 node_modules）。
    $appCodeDir = New-Item -ItemType Directory -Path (Join-Path $stageApp 'resources/app')
    foreach ($item in @('package.json', 'main.js', 'preload.js', 'splash.html', 'assets')) {
        $srcItem = Join-Path $desktopSource $item
        if (Test-Path -LiteralPath $srcItem) {
            Copy-Item -LiteralPath $srcItem -Destination (Join-Path $appCodeDir.FullName $item) -Recurse -Force
        }
    }

    $backendDir = New-Item -ItemType Directory -Path (Join-Path $stageApp 'resources/backend')
    $runtimeDir = Join-Path $backendDir.FullName 'runtime'
    # 使用 jlink 构建裁剪后的 Java 21 运行时（含桌面 AWT 原生目录选择器与全部标准模块）。
    & $jlink --module-path $jmods --add-modules ALL-MODULE-PATH `
        --strip-debug --no-man-pages --no-header-files --compress=zip-6 `
        --output $runtimeDir
    if ($LASTEXITCODE -ne 0) {
        throw "jlink 构建精简 JRE 21 失败，退出码 $LASTEXITCODE。"
    }

    $stagedJar = Join-Path $backendDir.FullName 'cm-agent-server.jar'
    Copy-Item -LiteralPath $sourceJar -Destination $stagedJar
    Set-DesktopServerJar -Path $stagedJar

    if ($PostgresZip -or $PostgresDirectory) {
        $postgresSource = $PostgresDirectory
        if ($PostgresZip) {
            $extractDir = New-Item -ItemType Directory -Path (Join-Path $build.FullName 'postgres-extract')
            Expand-PostgresZipSafely -ZipPath $PostgresZip -DestinationRoot $extractDir.FullName
            $postgresSource = $extractDir.FullName
        }
        $postgresRoot = Resolve-PostgresRoot -CandidateDirectory $postgresSource
        Copy-EmbeddedPostgresRuntime -SourceRoot $postgresRoot -TargetDirectory (Join-Path $backendDir.FullName 'postgres')
    }

    Move-Item -LiteralPath $stageApp -Destination $appOutput
    Write-Output $appOutput
} finally {
    $resolvedBuild = (Resolve-Path -LiteralPath $build.FullName).Path
    $intendedBuild = Join-Path $tempRoot $buildName
    if ($resolvedBuild -eq $intendedBuild -and (Split-Path -Parent $resolvedBuild) -eq $tempRoot) {
        Remove-Item -LiteralPath $resolvedBuild -Recurse -Force
    }
}
