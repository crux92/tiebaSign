#Requires -Version 5.1
<#
.SYNOPSIS
    Verify the parts of this project that can be checked without Gradle or network.

.DESCRIPTION
    Covers what is verifiable offline:
      1. aapt2 compile  - every file under res/ is syntactically valid and closed
      2. aapt2 link     - AndroidManifest + resources link, R.java is produced

    NOT covered (needs Gradle + network to fetch dependencies):
      - Kotlin compilation
      - KSP code generation (Hilt / Room)
      - DEX generation and signing

    Caveats: standalone aapt2 requires a `package` attribute on <manifest>
    (Gradle injects it) and does not know attrs contributed by third-party AARs
    such as core-splashscreen's windowSplashScreen*. The script works on a
    temporary copy to sidestep both, leaving source files untouched.

.EXAMPLE
    powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\verify-offline.ps1
#>
[CmdletBinding()]
param(
    [string]$Sdk,
    [string]$Jdk
)

$ErrorActionPreference = 'Stop'

function Fail([string]$Message) {
    Write-Host "FAIL: $Message" -ForegroundColor Red
    exit 1
}

function Ok([string]$Message) { Write-Host "  OK  $Message" -ForegroundColor Green }
function Step([string]$Message) { Write-Host "`n== $Message ==" -ForegroundColor Cyan }

$scriptDir = if ($PSScriptRoot) { $PSScriptRoot } else { Split-Path -Parent $MyInvocation.MyCommand.Definition }
$project = Split-Path -Parent $scriptDir
if (-not $project) { Fail 'Unable to resolve project root from script location.' }

$mainDir = Join-Path $project 'app\src\main'
$work = Join-Path $project 'buildtest'

function Resolve-Toolchain {
    param([string]$Requested)

    $candidates = @()
    if ($Requested) { $candidates += $Requested }
    if ($env:ANDROID_SDK_ROOT) { $candidates += $env:ANDROID_SDK_ROOT }
    if ($env:ANDROID_HOME) { $candidates += $env:ANDROID_HOME }

    $userHome = $env:USERPROFILE
    if (-not $userHome) { $userHome = $HOME }

    if ($env:LOCALAPPDATA) { $candidates += (Join-Path $env:LOCALAPPDATA 'Android\Sdk') }
    if ($userHome) {
        $candidates += (Join-Path $userHome 'Android\Sdk')
        $candidates += (Join-Path $userHome '.cache\android_toolchain\android-13')
    }
    $candidates += 'C:\Android\Sdk'

    foreach ($c in $candidates) {
        if (-not $c) { continue }
        if (-not (Test-Path -LiteralPath $c)) { continue }

        # Flat layout: aapt2.exe and android.jar side by side.
        $flatAapt2 = Join-Path $c 'aapt2.exe'
        $flatJar = Join-Path $c 'android.jar'
        $hasAapt2 = Test-Path -LiteralPath $flatAapt2
        $hasJar = Test-Path -LiteralPath $flatJar
        if ($hasAapt2 -and $hasJar) {
            return @{ Aapt2 = $flatAapt2; AndroidJar = $flatJar; Root = $c }
        }

        # Standard SDK layout: build-tools/<ver> + platforms/android-<n>.
        $btDir = Join-Path $c 'build-tools'
        $pfDir = Join-Path $c 'platforms'
        if (-not (Test-Path -LiteralPath $btDir)) { continue }
        if (-not (Test-Path -LiteralPath $pfDir)) { continue }

        $buildTools = Get-ChildItem -LiteralPath $btDir -Directory -ErrorAction SilentlyContinue |
            Sort-Object Name -Descending | Select-Object -First 1
        $platform = Get-ChildItem -LiteralPath $pfDir -Directory -ErrorAction SilentlyContinue |
            Sort-Object Name -Descending | Select-Object -First 1
        if ($buildTools -and $platform) {
            $candidateAapt2 = Join-Path $buildTools.FullName 'aapt2.exe'
            $candidateJar = Join-Path $platform.FullName 'android.jar'
            $hasA = Test-Path -LiteralPath $candidateAapt2
            $hasJ = Test-Path -LiteralPath $candidateJar
            if ($hasA -and $hasJ) {
                return @{ Aapt2 = $candidateAapt2; AndroidJar = $candidateJar; Root = $c }
            }
        }
    }

    Fail 'No Android toolchain found. Pass -Sdk <dir containing aapt2.exe and android.jar>.'
}

Step 'Locating toolchain'
$tools = Resolve-Toolchain $Sdk
Ok "aapt2       : $($tools.Aapt2)"
Ok "android.jar : $($tools.AndroidJar)"

if (Test-Path -LiteralPath $work) { Remove-Item -LiteralPath $work -Recurse -Force }
New-Item -ItemType Directory -Path $work -Force | Out-Null

$resSrc = Join-Path $mainDir 'res'
$resDir = Join-Path $work 'res'
Copy-Item -LiteralPath $resSrc -Destination $resDir -Recurse -Force

# Swap the splash theme for a local equivalent: Theme.SplashScreen comes from
# androidx.core:core-splashscreen, which standalone aapt2 cannot see.
$minimalTheme = @'
<?xml version="1.0" encoding="utf-8"?>
<resources>
    <style name="Theme.Sign" parent="android:Theme.Material.Light.NoActionBar">
        <item name="android:windowBackground">@color/splash_background</item>
    </style>
</resources>
'@
$themesPath = Join-Path $resDir 'values\themes.xml'
Set-Content -LiteralPath $themesPath -Value $minimalTheme -Encoding UTF8

$v29 = Join-Path $resDir 'values-v29'
if (Test-Path -LiteralPath $v29) { Remove-Item -LiteralPath $v29 -Recurse -Force }

# Manifest: add package attr, drop splash ref, downgrade specialUse (API 34 only)
# to dataSync so the API 33 android.jar accepts it.
$manifestSrc = Join-Path $mainDir 'AndroidManifest.xml'
$manifest = Get-Content -LiteralPath $manifestSrc -Raw -Encoding UTF8
$manifest = $manifest -replace '<manifest xmlns:android="http://schemas.android.com/apk/res/android"',
    '<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="cn.crux92.tiebasign"'
$manifest = $manifest -replace '@style/Theme\.Sign\.Splash', '@style/Theme.Sign'
$manifest = $manifest -replace 'android:foregroundServiceType="specialUse"', 'android:foregroundServiceType="dataSync"'
$manifest = $manifest -replace '(?s)<property\s+android:name="android\.app\.PROPERTY_SPECIAL_USE_FGS_SUBTYPE".*?/>', ''

$manifestPath = Join-Path $work 'AndroidManifest.xml'
Set-Content -LiteralPath $manifestPath -Value $manifest -Encoding UTF8

Step 'aapt2 compile (res/)'
$resZip = Join-Path $work 'res.zip'
& $tools.Aapt2 compile --dir $resDir -o $resZip
if ($LASTEXITCODE -ne 0) { Fail 'aapt2 compile failed.' }
if (-not (Test-Path -LiteralPath $resZip)) { Fail 'aapt2 compile produced no output.' }
$resSize = (Get-Item -LiteralPath $resZip).Length / 1KB
Ok ('resources compiled ({0:N1} KB)' -f $resSize)

Step 'aapt2 link (manifest + resources)'
$apk = Join-Path $work 'base.apk'
$gen = Join-Path $work 'gen'
& $tools.Aapt2 link -o $apk -I $tools.AndroidJar --manifest $manifestPath `
    --min-sdk-version 24 --target-sdk-version 33 --version-code 1 --version-name '1.0.0' `
    -R $resZip --java $gen --auto-add-overlay
if ($LASTEXITCODE -ne 0) { Fail 'aapt2 link failed.' }
if (-not (Test-Path -LiteralPath $apk)) { Fail 'aapt2 link produced no APK.' }
$apkSize = (Get-Item -LiteralPath $apk).Length / 1KB
Ok ('linked ({0:N2} KB)' -f $apkSize)

$rJava = Join-Path $gen 'cn\crux92\tiebasign\R.java'
if (-not (Test-Path -LiteralPath $rJava)) { Fail 'R.java was not generated.' }
Ok 'R.java generated'

Step 'Cross-check R.* references in Kotlin sources'
$rContent = Get-Content -LiteralPath $rJava -Raw
$declaredNames = [regex]::Matches($rContent, 'public static final int (\w+)=') |
    ForEach-Object { $_.Groups[1].Value }

$javaRoot = Join-Path $project 'app\src\main\java'
$ktFiles = Get-ChildItem -LiteralPath $javaRoot -Recurse -Filter *.kt
$missing = @()
foreach ($file in $ktFiles) {
    $txt = Get-Content -LiteralPath $file.FullName -Raw
    foreach ($m in [regex]::Matches($txt, '\bR\.(color|drawable|mipmap|string|style|xml)\.(\w+)')) {
        $name = $m.Groups[2].Value
        if ($declaredNames -notcontains $name) {
            $missing += ('{0}: R.{1}.{2}' -f $file.Name, $m.Groups[1].Value, $name)
        }
    }
}

if ($missing.Count -gt 0) {
    Write-Host '  missing resource references:' -ForegroundColor Yellow
    $missing | Sort-Object -Unique | ForEach-Object { Write-Host "    $_" -ForegroundColor Yellow }
    Fail 'Kotlin references resources that aapt2 did not produce.'
}
Ok 'all R.* references resolve'

Step 'Summary'
Write-Host '  Offline verification passed.' -ForegroundColor Green
Write-Host '  Still requires Gradle + network:'
Write-Host '    - Kotlin compilation'
Write-Host '    - KSP code generation (Hilt / Room)'
Write-Host '    - D8 dexing and APK signing'
Write-Host ''
Write-Host "  Artifacts: $work"
