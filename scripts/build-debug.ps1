#Requires -Version 5.1
<#
.SYNOPSIS
    Build the debug APK in a restricted environment: no Android Studio, no full
    SDK, no writable %USERPROFILE%\.android, and TLS broken for PowerShell/curl.

.DESCRIPTION
    Reproduces the exact toolchain setup that made `assembleDebug` succeed here:

      1. Locate a JDK 17 (needs javac; the java.exe on PATH is a JRE 8 shim).
      2. Locate the pre-downloaded Gradle 8.14.5 distribution.
      3. Download platform-36 + build-tools-36 with a tiny Java HTTPS client,
         because PowerShell and curl both fail TLS (schannel SEC_E_NO_CREDENTIALS)
         while the JDK's own TLS stack works fine.
      4. Assemble ./.sdk in standard layout, generate ./.keystore/debug.keystore,
         point GRADLE_USER_HOME inside the workspace, then run assembleDebug.

    Everything lands inside the project so nothing outside the workspace is
    written. Re-running is cheap: downloads and the keystore are reused.

.EXAMPLE
    powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\build-debug.ps1
#>
[CmdletBinding()]
param(
    [string]$Jdk,
    [string]$GradleHome,
    [switch]$Clean,
    [switch]$DownloadOnly
)

$ErrorActionPreference = 'Stop'

function Fail([string]$m) { Write-Host "FAIL: $m" -ForegroundColor Red; exit 1 }
function Ok([string]$m) { Write-Host "  OK  $m" -ForegroundColor Green }
function Step([string]$m) { Write-Host "`n== $m ==" -ForegroundColor Cyan }

$scriptDir = if ($PSScriptRoot) { $PSScriptRoot } else { Split-Path -Parent $MyInvocation.MyCommand.Definition }
$project = Split-Path -Parent $scriptDir
if (-not $project) { Fail 'Cannot resolve project root.' }

$sdk = Join-Path $project '.sdk'
$tools = Join-Path $project '.tools'
$ksDir = Join-Path $project '.keystore'
$gradleUserHome = Join-Path $project '.gradle-home'
$repoBase = 'https://dl.google.com/android/repository/'

# ---------- 1. JDK ----------

Step 'Locating JDK 17 (needs javac)'
function Resolve-Jdk([string]$Requested) {
    $candidates = @()
    if ($Requested) { $candidates += $Requested }
    if ($env:JAVA_HOME) { $candidates += $env:JAVA_HOME }
    $userHome = $env:USERPROFILE
    if ($userHome) {
        $candidates += (Join-Path $userHome '.cache\android_toolchain\jdk-17.0.2')
    }
    $candidates += @(
        'C:\Program Files\Android\Android Studio\jbr',
        'C:\Program Files\Eclipse Adoptium\jdk-17',
        'C:\Program Files\Java\jdk-17'
    )
    foreach ($c in $candidates) {
        if (-not $c) { continue }
        if (-not (Test-Path -LiteralPath $c)) { continue }
        if (Test-Path -LiteralPath (Join-Path $c 'bin\javac.exe')) { return $c }
    }
    Fail 'No JDK with javac found. Pass -Jdk <path>.'
}

$jdkPath = Resolve-Jdk $Jdk
Ok "JDK: $jdkPath"
$env:JAVA_HOME = $jdkPath
$env:PATH = "$jdkPath\bin;$env:PATH"

# ---------- 2. Gradle ----------

Step 'Locating Gradle 8.14.5 distribution'
function Resolve-Gradle([string]$Requested) {
    if ($Requested -and (Test-Path -LiteralPath (Join-Path $Requested 'bin\gradle.bat'))) {
        return $Requested
    }
    $userHome = $env:USERPROFILE
    if ($userHome) {
        $dists = Join-Path $userHome '.gradle\wrapper\dists'
        if (Test-Path -LiteralPath $dists) {
            $found = Get-ChildItem -LiteralPath $dists -Recurse -Directory -Filter 'gradle-8.14.5' -ErrorAction SilentlyContinue |
                Where-Object { Test-Path -LiteralPath (Join-Path $_.FullName 'bin\gradle.bat') } |
                Select-Object -First 1
            if ($found) { return $found.FullName }
        }
    }
    Fail 'Gradle 8.14.5 distribution not found. Run .\gradlew once (it downloads it), or pass -GradleHome.'
}

$gradlePath = Resolve-Gradle $GradleHome
Ok "Gradle: $gradlePath"

# ---------- 3. Java HTTPS downloader ----------

New-Item -ItemType Directory -Path $tools -Force | Out-Null

function Ensure-Downloader {
    $src = Join-Path $tools 'Dl.java'
    $cls = Join-Path $tools 'Dl.class'
    if (Test-Path -LiteralPath $cls) { return }

    # Written without a BOM: javac rejects a leading U+FEFF.
    $code = @'
import java.io.*;
import java.net.*;
import java.nio.file.*;

public class Dl {
    public static void main(String[] a) throws Exception {
        String url = a[0];
        Path out = Paths.get(a[1]);
        URLConnection c = new URL(url).openConnection();
        c.setConnectTimeout(30000);
        c.setReadTimeout(180000);
        c.setRequestProperty("User-Agent", "Mozilla/5.0");
        long total = c.getContentLengthLong();
        try (InputStream in = c.getInputStream();
             OutputStream os = Files.newOutputStream(out)) {
            byte[] buf = new byte[1 << 16];
            long done = 0; int n;
            while ((n = in.read(buf)) > 0) { os.write(buf, 0, n); done += n; }
            System.out.println("downloaded " + done + " bytes");
        }
    }
}
'@
    [System.IO.File]::WriteAllText($src, $code, (New-Object System.Text.UTF8Encoding $false))
    & "$jdkPath\bin\javac.exe" -d $tools $src
    if ($LASTEXITCODE -ne 0) { Fail 'Failed to compile the downloader.' }
}

function Get-Remote([string]$url, [string]$dest) {
    if (Test-Path -LiteralPath $dest) {
        Ok "cached $(Split-Path -Leaf $dest)"
        return
    }
    Write-Host "  fetching $(Split-Path -Leaf $dest) ..."
    & "$jdkPath\bin\java.exe" -cp $tools Dl $url $dest
    if ($LASTEXITCODE -ne 0) { Fail "Download failed: $url" }
    Ok "got $(Split-Path -Leaf $dest)"
}

# ---------- 4. SDK ----------

Step 'Assembling ./.sdk'
New-Item -ItemType Directory -Path $tools -Force | Out-Null
Ensure-Downloader

$platformZip = Join-Path $tools 'platform-36.zip'
$buildToolsZip = Join-Path $tools 'build-tools-36.zip'
Get-Remote "${repoBase}platform-36_r02.zip" $platformZip
Get-Remote "${repoBase}build-tools_r36_windows.zip" $buildToolsZip

if ($DownloadOnly) {
    Ok 'Downloads complete (-DownloadOnly).'
    exit 0
}

Add-Type -AssemblyName System.IO.Compression.FileSystem

function Expand-Package([string]$zip, [string]$destDir) {
    $tmp = Join-Path $tools ('x_' + [System.IO.Path]::GetFileNameWithoutExtension($zip))
    if (Test-Path -LiteralPath $tmp) { Remove-Item -LiteralPath $tmp -Recurse -Force }
    [System.IO.Compression.ZipFile]::ExtractToDirectory($zip, $tmp)
    $inner = Get-ChildItem -LiteralPath $tmp -Directory | Select-Object -First 1
    if (-not $inner) { Fail "Unexpected archive layout: $zip" }
    if (Test-Path -LiteralPath $destDir) { Remove-Item -LiteralPath $destDir -Recurse -Force }
    New-Item -ItemType Directory -Path (Split-Path $destDir) -Force | Out-Null
    Move-Item -LiteralPath $inner.FullName -Destination $destDir
    Remove-Item -LiteralPath $tmp -Recurse -Force -ErrorAction SilentlyContinue
}

$platformDir = Join-Path $sdk 'platforms\android-36'
$buildToolsDir = Join-Path $sdk 'build-tools\36.0.0'

if (-not (Test-Path -LiteralPath (Join-Path $platformDir 'android.jar'))) {
    Expand-Package $platformZip $platformDir
    Ok 'platform-36 installed'
} else {
    Ok 'platform-36 present'
}

if (-not (Test-Path -LiteralPath (Join-Path $buildToolsDir 'aapt2.exe'))) {
    Expand-Package $buildToolsZip $buildToolsDir
    Ok 'build-tools 36.0.0 installed'
} else {
    Ok 'build-tools 36.0.0 present'
}

# AGP reads Pkg.Revision to validate the directory name.
$revFile = Join-Path $buildToolsDir 'source.properties'
if (Test-Path -LiteralPath $revFile) {
    $rev = Get-Content -LiteralPath $revFile | Select-String '^Pkg\.Revision='
    if ($rev -and $rev.Line -ne 'Pkg.Revision=36.0.0') {
        Fail "build-tools revision mismatch: $($rev.Line)"
    }
}

$licenses = Join-Path $sdk 'licenses'
New-Item -ItemType Directory -Path $licenses -Force | Out-Null
@(
    '8933bad161af4178b1185d1a37fbf41ea5269c55',
    'd56f5187479451eabf01fb78af6dfcb131a6481e',
    '24333f8a63b6825ea9c5514f83c2829b004d1fee'
) | Set-Content -LiteralPath (Join-Path $licenses 'android-sdk-license') -Encoding ASCII

# local.properties drives sdk.dir
$localProps = Join-Path $project 'local.properties'
$sdkDirLine = 'sdk.dir=' + ($sdk -replace '\\', '/')
$existing = if (Test-Path -LiteralPath $localProps) { Get-Content -LiteralPath $localProps } else { @() }
$kept = $existing | Where-Object { $_ -notmatch '^\s*sdk\.dir\s*=' }
$kept + $sdkDirLine | Set-Content -LiteralPath $localProps -Encoding UTF8
Ok 'local.properties updated'

# ---------- 5. Debug keystore ----------

Step 'Debug keystore'
$ks = Join-Path $ksDir 'debug.keystore'
if (-not (Test-Path -LiteralPath $ks)) {
    New-Item -ItemType Directory -Path $ksDir -Force | Out-Null
    & "$jdkPath\bin\keytool.exe" -genkeypair -v `
        -keystore $ks -storepass android -keypass android `
        -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 `
        -dname 'CN=Android Debug,O=Android,C=US' | Out-Null
    if ($LASTEXITCODE -ne 0) { Fail 'keytool failed.' }
    Ok 'debug.keystore generated'
} else {
    Ok 'debug.keystore present'
}

# ---------- 6. Build ----------

Step 'Running assembleDebug'
New-Item -ItemType Directory -Path $gradleUserHome -Force | Out-Null
$env:GRADLE_USER_HOME = $gradleUserHome

$gradleArgs = @(':app:assembleDebug', '--no-daemon', '--console=plain')
if ($Clean) { $gradleArgs += '--rerun-tasks' }

Push-Location $project
try {
    & (Join-Path $gradlePath 'bin\gradle.bat') @gradleArgs
    $code = $LASTEXITCODE
} finally {
    Pop-Location
}

if ($code -ne 0) { Fail "Gradle exited with $code." }

$apkDir = Join-Path $project 'app\build\outputs\apk\debug'
$apk = Get-ChildItem -LiteralPath $apkDir -Filter '*.apk' -ErrorAction SilentlyContinue | Select-Object -First 1
if (-not $apk) { Fail 'No APK produced.' }

Step 'Result'
Ok ('APK: {0} ({1:N2} MB)' -f $apk.FullName, ($apk.Length / 1MB))
