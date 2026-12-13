# Builds (and optionally installs) AUSSIE with the local toolchain.
# Usage: .\scripts\build.ps1 [-Install] [-Release]

param(
    [switch]$Install,
    [switch]$Release
)

$ErrorActionPreference = "Stop"

$sdk = "C:\dev\ShieldTV\CartelTV\.android-sdk"
$env:JAVA_HOME = Join-Path $sdk "jdk-21.0.9+10"
$env:ANDROID_HOME = $sdk
$env:ANDROID_SDK_ROOT = $sdk

$root = Split-Path $PSScriptRoot -Parent
Push-Location $root
try {
    if ($Release) {
        & .\gradlew.bat :app:assembleRelease --console=plain --no-daemon
        $apk = "app\build\outputs\apk\release\app-release.apk"
    } else {
        & .\gradlew.bat :app:assembleDebug --console=plain --no-daemon
        $apk = "app\build\outputs\apk\debug\app-debug.apk"
    }
    if ($LASTEXITCODE -ne 0) { throw "gradle failed ($LASTEXITCODE)" }

    if ($Install) {
        adb install -r $apk
        adb shell cmd package set-home-activity --user 0 com.aussie.tv/.MainActivity
        adb shell input keyevent KEYCODE_HOME
    }
} finally {
    Pop-Location
}
