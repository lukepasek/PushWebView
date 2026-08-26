#Requires -Version 5.1
<#
.SYNOPSIS
    Windows port of deploy.sh -- build, install and launch RVDashLauncher.
.DESCRIPTION
    With no arguments: install the APK on the emulator (starting it if needed) and
    restart the app. The APK is only rebuilt if it is not there -- pass 'clean' to
    force a rebuild. The version is bumped only when a build actually happens, so
    the installed APK and the version in build.gradle never disagree.

    devices  -- list what adb can see and stop (no version bump, no build)
.EXAMPLE
    .\deploy.ps1 build
    .\deploy.ps1 clean release device
    .\deploy.ps1 publish release
    .\deploy.ps1 devices
#>

$ErrorActionPreference = 'Stop'
Set-Location -LiteralPath $PSScriptRoot

$PKG           = 'pl.net.xtech.rvdashlauncher'
$ACTIVITY      = 'pl.net.xtech.launcher.HomeActivity'
$APK           = 'launcher\build\outputs\apk\debug\launcher-debug.apk'
$APK_RELEASE   = 'launcher\build\outputs\apk\release\launcher-release.apk'
$GRADLE_FILE   = 'launcher\build.gradle'
$GDRIVE_CREDS  = if ($env:GDRIVE_CREDS) { $env:GDRIVE_CREDS } else { '.gdrive_credentials' }
$GDRIVE_DIR    = if ($env:GDRIVE_DIR) { $env:GDRIVE_DIR } else { Join-Path $HOME 'Google Drive\RVDash' }
$GDRIVE_FOLDER_ID = $env:GDRIVE_FOLDER_ID

# ---------------------------------------------------------------- SDK tooling
# adb/emulator are usually not on PATH on Windows; resolve them from the SDK.
# $script:SdkSource records which candidate won, for the banner below: four
# silently ordered sources is what wastes an afternoon once a second SDK exists.
function Resolve-AndroidSdk {
    if (Test-Path 'local.properties') {
        foreach ($line in Get-Content 'local.properties') {
            if ($line -match '^\s*sdk\.dir\s*=\s*(.+?)\s*$') {
                $script:SdkSource = 'local.properties'
                # .properties escaping: \: -> :, \\ -> \
                return $matches[1].Replace('\:', ':').Replace('\\', '\')
            }
        }
    }
    foreach ($candidate in @(
            @{ Path = $env:ANDROID_HOME;     Source = 'ANDROID_HOME' },
            @{ Path = $env:ANDROID_SDK_ROOT; Source = 'ANDROID_SDK_ROOT' },
            @{ Path = (Join-Path $env:LOCALAPPDATA 'Android\Sdk'); Source = 'default location' })) {
        if ($candidate.Path -and (Test-Path $candidate.Path)) {
            $script:SdkSource = $candidate.Source
            return $candidate.Path
        }
    }
    throw "Android SDK not found. Set sdk.dir in local.properties or ANDROID_HOME."
}

$SDK = Resolve-AndroidSdk
$ADB = Join-Path $SDK 'platform-tools\adb.exe'
$EMULATOR = Join-Path $SDK 'emulator\emulator.exe'
# Printed before the check below, so a broken SDK still says which one it was.
Write-Host "sdk: $SDK ($script:SdkSource)"
Write-Host "adb: $ADB"
if (-not (Test-Path $ADB)) { throw "adb not found at $ADB" }

function Invoke-Adb { & $ADB @script:AdbTarget @args }

# -------------------------------------------------------------- argument parse
$CLEAN = $false; $BUILD_ONLY = $false; $REBOOT = $false
$RELEASE = $false; $REBOOT_ONLY = $false; $PUBLISH = $false
$EMULATOR_ONLY = $false; $DEVICES = $false
$script:AdbTarget = @()

foreach ($arg in $args) {
    switch -Regex ($arg) {
        '^(clean|-c|--clean)$'          { $CLEAN = $true }
        '^(build|-b|--build)$'          { $BUILD_ONLY = $true }
        '^(device|-d|--device)$'        { $script:AdbTarget = @('-d') }
        '^(reboot|-r|--reboot)$'        { $REBOOT = $true }
        '^(release|--release)$'         { $RELEASE = $true }
        '^(reboot-only|--reboot-only)$' { $REBOOT_ONLY = $true }
        '^(publish|-p|--publish)$'      { $PUBLISH = $true }
        '^(devices|--devices)$'         { $DEVICES = $true }
        '^(emulator|-e|--emulator|emulator-only|--emulator-only)$' { $EMULATOR_ONLY = $true }
        default { Write-Warning "Unknown argument: $arg" }
    }
}

# Just report what adb can see. Before the version bump on purpose: asking what is
# attached should not leave a version change behind in the working tree. -l adds the
# model and transport, which is the difference between two anonymous serials and
# knowing which one is the head unit.
if ($DEVICES) {
    & $ADB devices -l
    exit 0
}

# --------------------------------------------------------------- emulator boot
function Start-EmulatorIfNeeded {
    param([switch]$WaitForBoot)

    $serial = (& $ADB devices | Select-String -Pattern 'emulator-\d+' |
               Select-Object -First 1).Matches.Value

    if ($serial) {
        Write-Host "Emulator already running: $serial"
    } else {
        Write-Host 'No emulator running, starting one...'
        if (-not (Test-Path $EMULATOR)) { throw "emulator not found at $EMULATOR" }
        if ($env:AVD) { $avd = $env:AVD }
        else { $avd = & $EMULATOR -list-avds | Select-Object -First 1 }
        if (-not $avd) { throw 'No AVDs found. Create one in Android Studio first.' }
        Start-Process -FilePath $EMULATOR -ArgumentList '-avd', $avd
        & $ADB wait-for-device
        Write-Host "Emulator started: $avd"
        $serial = (& $ADB devices | Select-String -Pattern 'emulator-\d+' |
                   Select-Object -First 1).Matches.Value
    }

    if ($WaitForBoot) {
        # wait-for-device only waits for adbd; the UI is not up until this flips.
        Write-Host 'Waiting for boot to complete...'
        while ("$(& $ADB -s $serial shell getprop sys.boot_completed)".Trim() -ne '1') {
            Start-Sleep -Seconds 2
        }
        Write-Host 'Boot complete.'
    }
    return $serial
}

# Start the emulator and stop there -- no version bump, no build, no install.
if ($EMULATOR_ONLY) {
    $serial = Start-EmulatorIfNeeded -WaitForBoot
    Write-Host "Ready: $serial"
    exit 0
}

# ---------------------------------------------------------------- version bump
# Called only where a build follows: bumping without building would leave a
# version in the tree that no APK has been built with.
function Update-Version {
    $gradleText = Get-Content $GRADLE_FILE -Raw

    if ($gradleText -notmatch 'versionCode\s+(\d+)') { throw "versionCode not found in $GRADLE_FILE" }
    $oldCode = [int]$matches[1]
    $newCode = $oldCode + 1

    if ($gradleText -notmatch 'versionName\s+"([^"]+)"') { throw "versionName not found in $GRADLE_FILE" }
    $oldName = $matches[1]
    $parts = $oldName.Split('.')
    $newName = "$($parts[0]).$([int]$parts[1] + 1)"

    $gradleText = $gradleText -replace "versionCode\s+$oldCode", "versionCode $newCode"
    $gradleText = $gradleText -replace "versionName\s+`"$([regex]::Escape($oldName))`"", "versionName `"$newName`""
    # UTF-8 *without* BOM -- PS 5.1's -Encoding UTF8 emits a BOM, which Groovy rejects.
    [System.IO.File]::WriteAllText(
        (Join-Path $PSScriptRoot $GRADLE_FILE), $gradleText,
        (New-Object System.Text.UTF8Encoding $false))
    Write-Host "version: $oldName ($oldCode) -> $newName ($newCode)"
}

# Reusing an APK is the point of the default path, but doing it silently after a
# source edit would install yesterday's code and report success.
function Write-StaleWarning {
    param([string]$Apk)
    $apkTime = (Get-Item $Apk).LastWriteTime
    $newer = Get-ChildItem 'launcher\src', $GRADLE_FILE -Recurse -File -ErrorAction SilentlyContinue |
             Where-Object { $_.LastWriteTime -gt $apkTime } | Select-Object -First 1
    if ($newer) {
        Write-Host 'WARNING: sources are newer than this APK -- it does not include your latest edits.'
        Write-Host "         Run with 'clean' to rebuild."
    }
}

if ($RELEASE) {
    $BUILD_TASK = ':launcher:assembleRelease'
    $INSTALL_APK = $APK_RELEASE
} else {
    $BUILD_TASK = ':launcher:assembleDebug'
    $INSTALL_APK = $APK
}

function Invoke-Gradle {
    param([string[]]$Tasks)
    & .\gradlew.bat @Tasks
    if ($LASTEXITCODE -ne 0) { throw "Gradle failed ($LASTEXITCODE)" }
}

# ------------------------------------------------------------------ build only
if ($BUILD_ONLY) {
    Write-Host 'Build only, skipping install...'
    Update-Version
    Invoke-Gradle @($BUILD_TASK)
    exit 0
}

# --------------------------------------------------------------- pick a target
if ($script:AdbTarget.Count -eq 0) {
    $script:AdbTarget = @('-s', (Start-EmulatorIfNeeded))
}

if ($REBOOT_ONLY) {
    Write-Host 'Rebooting device...'
    Invoke-Adb reboot
    Invoke-Adb wait-for-device
    Write-Host 'Device back online'
    exit 0
}

# ------------------------------------------------------------------- the build
if ($CLEAN) {
    if ($RELEASE) { Write-Host 'Release build...' }
    Write-Host 'Clean build...'
    Update-Version
    Invoke-Gradle @('clean', $BUILD_TASK)
} elseif (-not (Test-Path $INSTALL_APK)) {
    if ($RELEASE) { Write-Host 'Release build...' }
    Write-Host "No APK at $INSTALL_APK, building..."
    Update-Version
    # No Remove-Item on launcher\build here, which is where it used to be. That
    # made sense when every run built: it guaranteed the installed APK was the one
    # just produced. Now that a run can install an existing APK, wiping the whole
    # module output to build one variant would throw away the other variant's APK
    # and force the next default run to rebuild -- exactly what reuse avoids.
    # 'clean' is the way to ask for a scorched build.
    Invoke-Gradle @($BUILD_TASK)
} else {
    Write-Host "Reusing existing APK: $INSTALL_APK"
    Write-StaleWarning $INSTALL_APK
}

# ----------------------------------------------------------- install + launch
if (-not (Test-Path $INSTALL_APK)) { throw "APK not found: $INSTALL_APK" }

function Install-Apk {
    param([string]$Apk)
    # 2>&1 on a native exe turns stderr into ErrorRecords under 'Stop', so relax
    # the preference just long enough to capture adb's failure text.
    # ToString() per record, not Out-String: the latter hard-wraps at console
    # width and would split INSTALL_FAILED_UPDATE_INCOMPATIBLE across lines.
    $prevEap = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    $out = (& $ADB @script:AdbTarget install -r $Apk 2>&1 |
            ForEach-Object { $_.ToString() }) -join "`n"
    $code = $LASTEXITCODE
    $ErrorActionPreference = $prevEap

    Write-Host $out.TrimEnd()
    return [pscustomobject]@{ Output = $out; Code = $code }
}

$install = Install-Apk $INSTALL_APK

# A debug build signed with a different keystore cannot upgrade in place.
# The only fix is to drop the installed copy first (this wipes its app data).
if ($install.Output -match 'INSTALL_FAILED_UPDATE_INCOMPATIBLE') {
    Write-Host "Signature mismatch -- uninstalling $PKG (app data will be lost) and retrying..."
    Invoke-Adb uninstall $PKG
    $install = Install-Apk $INSTALL_APK
}

if ($install.Code -ne 0) { throw 'adb install failed' }

Invoke-Adb shell am force-stop $PKG
Invoke-Adb shell am kill $PKG
Start-Sleep -Seconds 1

if ($REBOOT) {
    Write-Host 'Rebooting device...'
    Invoke-Adb reboot
    Invoke-Adb wait-for-device
    Start-Sleep -Seconds 5
}
Invoke-Adb shell am start -W -n "$PKG/$ACTIVITY"

# ----------------------------------------------------------------- publishing
if (-not $PUBLISH) { exit 0 }

$SRC_DIR = Split-Path $INSTALL_APK -Parent

if (-not (Test-Path $GDRIVE_CREDS)) {
    # Fallback: copy to a local folder.
    New-Item -ItemType Directory -Force -Path $GDRIVE_DIR | Out-Null
    Copy-Item $INSTALL_APK $GDRIVE_DIR
    Copy-Item (Join-Path $SRC_DIR 'output-metadata.json') $GDRIVE_DIR
    Write-Host "Published to: $GDRIVE_DIR"
    Write-Host ''
    Write-Host "For Google Drive HTTP upload, create $GDRIVE_CREDS with:"
    Write-Host '  GDRIVE_CLIENT_ID=your_client_id'
    Write-Host '  GDRIVE_CLIENT_SECRET=your_client_secret'
    Write-Host '  GDRIVE_REFRESH_TOKEN=your_refresh_token'
    exit 0
}

# Same KEY=value format the bash version sources.
$creds = @{}
foreach ($line in Get-Content $GDRIVE_CREDS) {
    if ($line -match '^\s*([A-Z_]+)\s*=\s*(.*?)\s*$') {
        $creds[$matches[1]] = $matches[2].Trim('"').Trim("'")
    }
}

try {
    $token = Invoke-RestMethod -Method Post -Uri 'https://oauth2.googleapis.com/token' -Body @{
        client_id     = $creds['GDRIVE_CLIENT_ID']
        client_secret = $creds['GDRIVE_CLIENT_SECRET']
        refresh_token = $creds['GDRIVE_REFRESH_TOKEN']
        grant_type    = 'refresh_token'
    }
} catch {
    Write-Host 'Failed to get access token'
    Write-Host $_.Exception.Message
    exit 1
}

$authHeader = @{ Authorization = "Bearer $($token.access_token)" }

function Publish-ToDrive {
    param([string]$File, [string]$Mime)

    $name = Split-Path $File -Leaf
    $query = "name='$name'"
    if ($GDRIVE_FOLDER_ID) { $query += " and '$GDRIVE_FOLDER_ID' in parents" }

    $listUri = 'https://www.googleapis.com/drive/v3/files?q=' +
               [uri]::EscapeDataString($query) + '&fields=files(id)'
    $existing = (Invoke-RestMethod -Headers $authHeader -Uri $listUri).files |
                Select-Object -First 1

    if ($existing) {
        $id = $existing.id
        $verb = 'Updated'
    } else {
        # Create the metadata-only entry first, then PATCH the bytes in.
        # Avoids multipart, which Invoke-RestMethod can't build on PS 5.1.
        $meta = @{ name = $name }
        if ($GDRIVE_FOLDER_ID) { $meta['parents'] = @($GDRIVE_FOLDER_ID) }
        $created = Invoke-RestMethod -Method Post -Headers $authHeader `
            -Uri 'https://www.googleapis.com/drive/v3/files' `
            -ContentType 'application/json; charset=UTF-8' `
            -Body ($meta | ConvertTo-Json -Compress)
        $id = $created.id
        $verb = 'Uploaded'
    }

    Invoke-RestMethod -Method Patch -Headers $authHeader `
        -Uri "https://www.googleapis.com/upload/drive/v3/files/$id`?uploadType=media" `
        -ContentType $Mime -InFile $File | Out-Null

    Write-Host "  $verb`: $name"
}

Write-Host 'Publishing to Google Drive...'
Publish-ToDrive -File $INSTALL_APK -Mime 'application/vnd.android.package-archive'
Publish-ToDrive -File (Join-Path $SRC_DIR 'output-metadata.json') -Mime 'application/json'
Write-Host 'Done.'
