[CmdletBinding()]
param(
    [Parameter(Mandatory)] [string] $JavaHome,
    [Parameter(Mandatory)] [string] $ServerJar,
    [Parameter(Mandatory)] [string] $OutputDirectory,
    [ValidateSet('AppImage', 'Msi')] [string] $Type = 'Msi',
    [ValidatePattern('^\d+\.\d+\.\d+$')] [string] $Version = '0.1.0',
    [string] $WixDirectory,
    [string] $PostgresDirectory,
    [string] $PostgresZip
)

$ErrorActionPreference = 'Stop'
if ([System.Runtime.InteropServices.RuntimeInformation]::OSArchitecture -ne 'X64' -or
        [System.Environment]::OSVersion.Platform -ne [System.PlatformID]::Win32NT) {
    throw '试装包需要在 Windows x64 上构建。'
}

$javaDirectory = (Resolve-Path -LiteralPath $JavaHome).Path
$release = Get-Content -Raw -LiteralPath (Join-Path $javaDirectory 'release')
if ($release -notmatch '(?m)^JAVA_VERSION="21(?:\.|")' -or $release -notmatch '(?m)^OS_ARCH="(?:amd64|x86_64)"') {
    throw '请选择 Windows x64 的 JDK 21。'
}
$jpackage = Join-Path $javaDirectory 'bin/jpackage.exe'
if (!(Test-Path -LiteralPath $jpackage -PathType Leaf)) {
    throw '指定的 JDK 缺少 jpackage.exe。'
}

if ($PostgresDirectory -and $PostgresZip) {
    throw '请只指定 -PostgresDirectory 或 -PostgresZip 之一，不能同时提供。'
}

$output = [IO.Directory]::CreateDirectory([IO.Path]::GetFullPath($OutputDirectory)).FullName
$sourceJar = (Resolve-Path -LiteralPath $ServerJar).Path
$appName = 'CM Agent Pilot'
$imageOutput = Join-Path $output $appName
if ((Test-Path -LiteralPath $imageOutput) -or
        (Get-ChildItem -LiteralPath $output -Filter "$appName-$Version.msi*")) {
    throw '输出目录中已有同名试装产物，请选择新的输出目录。'
}

Add-Type -AssemblyName System.IO.Compression
Add-Type -AssemblyName System.IO.Compression.FileSystem

function Set-PilotServerJar([string] $Path) {
    $zip = [IO.Compression.ZipFile]::Open($Path, [IO.Compression.ZipArchiveMode]::Update)
    try {
        $manifestEntry = $zip.GetEntry('META-INF/MANIFEST.MF')
        $launcher = $zip.GetEntry('BOOT-INF/classes/com/cmagent/server/WindowsPilotLauncher.class')
        if (!$manifestEntry -or !$launcher -or !$zip.GetEntry('org/springframework/boot/loader/launch/JarLauncher.class')) {
            throw '输入必须是包含 WindowsPilotLauncher 的 Spring Boot 可执行 JAR，请先重新构建并执行 repackage。'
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

        # 构建者本机的应用配置可能包含数据库、密钥和内网资料。试装版仅加载安装后的外部配置。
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
    # 仅保留运行和迁移必需的 bin/lib/share，剔除 pgAdmin、StackBuilder、doc、include 与调试符号以减小安装包体积。
    foreach ($subdir in @('bin', 'lib', 'share')) {
        $src = Join-Path $SourceRoot $subdir
        if (!(Test-Path -LiteralPath $src -PathType Container)) {
            throw "PostgreSQL 16 运行时缺少必需目录：$subdir"
        }
        Copy-Item -LiteralPath $src -Destination (Join-Path $TargetDirectory $subdir) -Recurse -Force
    }
    foreach ($required in @('bin/initdb.exe', 'bin/pg_ctl.exe', 'bin/postgres.exe')) {
        if (!(Test-Path -LiteralPath (Join-Path $TargetDirectory $required) -PathType Leaf)) {
            throw "精简后的 PostgreSQL 运行时缺少必需文件：$required"
        }
    }
}

function Invoke-Jpackage([string[]] $Arguments) {
    & $jpackage @Arguments
    if ($LASTEXITCODE -ne 0) {
        throw "jpackage 打包失败，退出码 $LASTEXITCODE。"
    }
}

$originalPath = $env:Path
$buildName = 'cm-agent-pilot-' + [Guid]::NewGuid().ToString('N')
$tempRoot = (Resolve-Path -LiteralPath ([IO.Path]::GetTempPath())).Path
$build = New-Item -ItemType Directory -Path (Join-Path $tempRoot $buildName)
try {
    if ($Type -eq 'Msi') {
        if ($WixDirectory) {
            $env:Path = (Resolve-Path -LiteralPath $WixDirectory).Path + ';' + $originalPath
        }
        if (!(Get-Command candle.exe -CommandType Application -ErrorAction SilentlyContinue) -or
                !(Get-Command light.exe -CommandType Application -ErrorAction SilentlyContinue)) {
            throw '构建 MSI 需要 WiX v3，应用镜像可使用 -Type AppImage 构建。'
        }
    }

    $payloadStage = New-Item -ItemType Directory -Path (Join-Path $build.FullName 'input')
    $image = New-Item -ItemType Directory -Path (Join-Path $build.FullName 'image')
    $stagedJar = Join-Path $payloadStage.FullName 'cm-agent-server.jar'
    Copy-Item -LiteralPath $sourceJar -Destination $stagedJar
    Set-PilotServerJar -Path $stagedJar
    if ($PostgresZip -or $PostgresDirectory) {
        $postgresSource = $PostgresDirectory
        if ($PostgresZip) {
            $extractDir = New-Item -ItemType Directory -Path (Join-Path $build.FullName 'postgres-extract')
            Expand-PostgresZipSafely -ZipPath $PostgresZip -DestinationRoot $extractDir.FullName
            $postgresSource = $extractDir.FullName
        }
        $postgresRoot = Resolve-PostgresRoot -CandidateDirectory $postgresSource
        Copy-EmbeddedPostgresRuntime -SourceRoot $postgresRoot -TargetDirectory (Join-Path $payloadStage.FullName 'postgres')
    }
    Invoke-Jpackage -Arguments @('--type', 'app-image', '--name', $appName, '--app-version', $Version,
        '--input', $payloadStage.FullName, '--dest', $image.FullName, '--main-jar', 'cm-agent-server.jar',
        '--main-class', 'org.springframework.boot.loader.launch.JarLauncher',
        '--jlink-options', '--strip-debug --no-man-pages --no-header-files')

    $appImage = Join-Path $image.FullName $appName
    if ($Type -eq 'Msi') {
        $installer = New-Item -ItemType Directory -Path (Join-Path $build.FullName 'installer')
        Invoke-Jpackage -Arguments @('--type', 'msi', '--name', $appName, '--app-version', $Version,
            '--app-image', $appImage, '--dest', $installer.FullName, '--win-per-user-install',
            '--win-menu', '--win-menu-group', 'CM Agent', '--win-upgrade-uuid', '85742dce-50df-4505-ae4a-19402c4cf478')
        $msi = Get-ChildItem -LiteralPath $installer.FullName -Filter '*.msi' -File
        if (@($msi).Count -ne 1) {
            throw 'jpackage 未生成唯一的 MSI 文件。'
        }
        $msiOutput = Join-Path $output $msi.Name
        Move-Item -LiteralPath $msi.FullName -Destination $msiOutput
        $sha256 = (Get-FileHash -LiteralPath $msiOutput -Algorithm SHA256).Hash.ToLowerInvariant()
        Set-Content -LiteralPath "$msiOutput.sha256" -Encoding ascii -Value "$sha256  $($msi.Name)"
        Write-Output $msiOutput
    }
    Move-Item -LiteralPath $appImage -Destination $imageOutput
    Write-Output $imageOutput
} finally {
    $env:Path = $originalPath
    $resolvedBuild = (Resolve-Path -LiteralPath $build.FullName).Path
    $intendedBuild = Join-Path $tempRoot $buildName
    if ($resolvedBuild -eq $intendedBuild -and (Split-Path -Parent $resolvedBuild) -eq $tempRoot) {
        Remove-Item -LiteralPath $resolvedBuild -Recurse -Force
    }
}
