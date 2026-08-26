#!/bin/bash
cd "$(dirname "$0")"

PKG="pl.net.xtech.rvdashlauncher"
ACTIVITY="pl.net.xtech.launcher.HomeActivity"
APK="launcher/build/outputs/apk/debug/launcher-debug.apk"
APK_RELEASE="launcher/build/outputs/apk/release/launcher-release.apk"
AVD="@Pixel_3a_API_36_extension_level_17_x86_64"
GRADLE_FILE="launcher/build.gradle"
GDRIVE_DIR="${GDRIVE_DIR:-$HOME/Google Drive/RVDash}"
GDRIVE_CREDS="${GDRIVE_CREDS:-.gdrive_credentials}"
GDRIVE_FOLDER_ID="${GDRIVE_FOLDER_ID:-}"

# ---------------------------------------------------------------- SDK tooling
# Resolved rather than taken from PATH, so that the adb doing the installing and
# the SDK Gradle builds against are demonstrably the same one, and so the banner
# below can name it. local.properties comes first because Gradle reads it first.
# $SDK_SOURCE exists only to be printed: four silently ordered candidates is what
# wastes an afternoon once a second SDK is installed.
resolve_sdk() {
    if [[ -f local.properties ]]; then
        local dir
        dir=$(sed -nE 's/^[[:space:]]*sdk\.dir[[:space:]]*=[[:space:]]*(.+)$/\1/p' \
              local.properties | head -1)
        # .properties escaping: \: -> :, \\ -> \
        dir="${dir//\\:/:}"
        dir="${dir//\\\\/\\}"
        if [[ -n "$dir" ]]; then
            SDK="$dir"; SDK_SOURCE="local.properties"; return
        fi
    fi
    if [[ -n "$ANDROID_HOME" && -d "$ANDROID_HOME" ]]; then
        SDK="$ANDROID_HOME"; SDK_SOURCE="ANDROID_HOME"; return
    fi
    if [[ -n "$ANDROID_SDK_ROOT" && -d "$ANDROID_SDK_ROOT" ]]; then
        SDK="$ANDROID_SDK_ROOT"; SDK_SOURCE="ANDROID_SDK_ROOT"; return
    fi
    if [[ -d "$HOME/Android/Sdk" ]]; then
        SDK="$HOME/Android/Sdk"; SDK_SOURCE="default location"; return
    fi
}

resolve_sdk
if [[ -x "$SDK/platform-tools/adb" ]]; then
    ADB="$SDK/platform-tools/adb"
else
    # No resolvable SDK is not fatal on a box where adb is on PATH anyway; the
    # banner says where it came from so the difference is visible.
    ADB=$(command -v adb) || { echo "adb not found on PATH and no SDK found" >&2; exit 1; }
    SDK_SOURCE="${SDK_SOURCE:-not found}"
fi
EMULATOR="${EMULATOR:-$SDK/emulator/emulator}"
echo "sdk: ${SDK:-<not found>} (${SDK_SOURCE:-none})"
echo "adb: $ADB"

CLEAN=""
BUILD_ONLY=""
REBOOT=""
RELEASE=""
REBOOT_ONLY=""
PUBLISH=""
EMULATOR_ONLY=""
DEVICES=""
for arg in "$@"; do
    case "$arg" in
        clean|-c|--clean) CLEAN=1 ;;
        build|-b|--build) BUILD_ONLY=1 ;;
        device|-d|--device) TARGET="-d" ;;
        reboot|-r|--reboot) REBOOT=1 ;;
        release|--release) RELEASE=1 ;;
        reboot-only|--reboot-only) REBOOT_ONLY=1 ;;
        publish|-p|--publish) PUBLISH=1 ;;
        emulator|-e|--emulator|emulator-only|--emulator-only) EMULATOR_ONLY=1 ;;
        devices|--devices) DEVICES=1 ;;
    esac
done

# Just report what adb can see. Before the version bump on purpose: asking what is
# attached should not leave a version change behind in the working tree. -l adds the
# model and transport, which is the difference between two anonymous serials and
# knowing which one is the head unit.
if [[ -n "$DEVICES" ]]; then
    "$ADB" devices -l
    exit 0
fi

# Echoes the serial of a running emulator, starting one if needed.
start_emulator() {
    local serial
    serial=$("$ADB" devices | grep -oP 'emulator-\d+' | head -1)
    if [[ -z "$serial" ]]; then
        echo "No emulator running, starting one..." >&2
        local emu="${AVD:-$($EMULATOR -list-avds | head -1)}"
        if [[ -z "$emu" ]]; then
            echo "No AVDs found. Create one in Android Studio first." >&2
            exit 1
        fi
        $EMULATOR -avd "$emu" &
        "$ADB" wait-for-device
        echo "Emulator started: $emu" >&2
        serial=$("$ADB" devices | grep -oP 'emulator-\d+' | head -1)
    else
        echo "Emulator already running: $serial" >&2
    fi
    echo "$serial"
}

# Start the emulator and stop there -- no version bump, no build, no install.
if [[ -n "$EMULATOR_ONLY" ]]; then
    SERIAL=$(start_emulator)
    # wait-for-device only waits for adbd; the UI is not up until this flips.
    echo "Waiting for boot to complete..."
    until [[ "$("$ADB" -s "$SERIAL" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" == "1" ]]; do
        sleep 2
    done
    echo "Boot complete. Ready: $SERIAL"
    exit 0
fi

# Bumps versionCode and the versionName minor. Called only where a build follows:
# bumping without building would leave a version in the tree that no APK has been
# built with.
bump_version() {
    OLD_CODE=$(grep -oP 'versionCode \K\d+' "$GRADLE_FILE")
    NEW_CODE=$((OLD_CODE + 1))
    sed -i "s/versionCode $OLD_CODE/versionCode $NEW_CODE/" "$GRADLE_FILE"
    OLD_NAME=$(grep -oP 'versionName "\K[^"]+' "$GRADLE_FILE")
    MAJOR=$(echo "$OLD_NAME" | cut -d. -f1)
    MINOR=$(echo "$OLD_NAME" | cut -d. -f2)
    NEW_NAME="$MAJOR.$((MINOR + 1))"
    sed -i "s/versionName \"$OLD_NAME\"/versionName \"$NEW_NAME\"/" "$GRADLE_FILE"
    echo "version: $OLD_NAME ($OLD_CODE) -> $NEW_NAME ($NEW_CODE)"
}

if [[ -n "$RELEASE" ]]; then
    BUILD_TASK=":launcher:assembleRelease"
    INSTALL_APK="$APK_RELEASE"
else
    BUILD_TASK=":launcher:assembleDebug"
    INSTALL_APK="$APK"
fi

if [[ -n "$BUILD_ONLY" ]]; then
    echo "Build only, skipping install..."
    bump_version
    ./gradlew $BUILD_TASK 2>&1
    # | grep -E "BUILD|FAIL" | tail -3
    exit 0
fi

if [[ -z "$TARGET" ]]; then
    TARGET="-s $(start_emulator)"
fi

if [[ -n "$REBOOT_ONLY" ]]; then
    echo "Rebooting device..."
    "$ADB" $TARGET reboot
    "$ADB" wait-for-device
    echo "Device back online"
    exit 0
fi

if [[ -n "$CLEAN" ]]; then
    [[ -n "$RELEASE" ]] && echo "Release build..."
    echo "Clean build..."
    bump_version
    ./gradlew clean $BUILD_TASK 2>&1
    # | grep -E "BUILD|FAIL" | tail -3
elif [[ ! -f "$INSTALL_APK" ]]; then
    [[ -n "$RELEASE" ]] && echo "Release build..."
    echo "No APK at $INSTALL_APK, building..."
    bump_version
    # No `rm -rf launcher/build` here, which is where it used to be. That made
    # sense when every run built: it guaranteed the installed APK was the one
    # just produced. Now that a run can install an existing APK, wiping the whole
    # module output to build one variant would throw away the other variant's APK
    # and force the next default run to rebuild -- exactly what reuse avoids.
    # `clean` is the way to ask for a scorched build.
    ./gradlew $BUILD_TASK 2>&1
    # | grep -E "BUILD|FAIL" | tail -3
else
    echo "Reusing existing APK: $INSTALL_APK"
    # Reusing is the point of the default path, but doing it silently after a
    # source edit would install yesterday's code and report success.
    if [[ -n "$(find launcher/src "$GRADLE_FILE" -newer "$INSTALL_APK" -print -quit 2>/dev/null)" ]]; then
        echo "WARNING: sources are newer than this APK -- it does not include your latest edits."
        echo "         Run with 'clean' to rebuild."
    fi
fi

if [[ ! -f "$INSTALL_APK" ]]; then
    echo "APK not found: $INSTALL_APK" >&2
    exit 1
fi

INSTALL_OUT=$("$ADB" $TARGET install -r "$INSTALL_APK" 2>&1)
INSTALL_RC=$?
echo "$INSTALL_OUT"

# A debug build signed with a different keystore cannot upgrade in place.
# The only fix is to drop the installed copy first (this wipes its app data).
if [[ "$INSTALL_OUT" == *INSTALL_FAILED_UPDATE_INCOMPATIBLE* ]]; then
    echo "Signature mismatch -- uninstalling $PKG (app data will be lost) and retrying..."
    "$ADB" $TARGET uninstall "$PKG"
    INSTALL_OUT=$("$ADB" $TARGET install -r "$INSTALL_APK" 2>&1)
    INSTALL_RC=$?
    echo "$INSTALL_OUT"
fi

if [[ $INSTALL_RC -ne 0 ]]; then
    echo "adb install failed"
    exit 1
fi

"$ADB" $TARGET shell am force-stop "$PKG" && \
"$ADB" $TARGET shell am kill "$PKG" && \
sleep 1 && \
if [[ -n "$REBOOT" ]]; then
    echo "Rebooting device..."
    "$ADB" $TARGET reboot
    "$ADB" wait-for-device
    sleep 5
    "$ADB" $TARGET shell am start -W -n "$PKG/$ACTIVITY"
else
    "$ADB" $TARGET shell am start -W -n "$PKG/$ACTIVITY"
fi

if [[ -n "$PUBLISH" ]]; then
    if [[ -n "$RELEASE" ]]; then
        SRC_DIR="launcher/build/outputs/apk/release"
    else
        SRC_DIR="launcher/build/outputs/apk/debug"
    fi

    # Try Google Drive API upload via HTTP
    if [[ -f "$GDRIVE_CREDS" ]]; then
        source "$GDRIVE_CREDS"
        # Refresh access token
        TOKEN_RESPONSE=$(curl -s -X POST "https://oauth2.googleapis.com/token" \
            -d "client_id=$GDRIVE_CLIENT_ID" \
            -d "client_secret=$GDRIVE_CLIENT_SECRET" \
            -d "refresh_token=$GDRIVE_REFRESH_TOKEN" \
            -d "grant_type=refresh_token")
        ACCESS_TOKEN=$(echo "$TOKEN_RESPONSE" | grep -oP '"access_token"\s*:\s*"\K[^"]+')

        if [[ -z "$ACCESS_TOKEN" ]]; then
            echo "Failed to get access token"
            echo "$TOKEN_RESPONSE"
            exit 1
        fi

        gdrive_upload() {
            local FILE="$1"
            local NAME=$(basename "$FILE")
            local MIME="$2"

            # Check if file already exists in folder
            local QUERY="name='$NAME'"
            [[ -n "$GDRIVE_FOLDER_ID" ]] && QUERY="$QUERY and '$GDRIVE_FOLDER_ID' in parents"
            local EXISTING=$(curl -s -H "Authorization: Bearer $ACCESS_TOKEN" \
                "https://www.googleapis.com/drive/v3/files?q=$(python3 -c "import urllib.parse; print(urllib.parse.quote('$QUERY'))")&fields=files(id)" \
                | grep -oP '"id"\s*:\s*"\K[^"]+' | head -1)

            if [[ -n "$EXISTING" ]]; then
                # Update existing file
                curl -s -X PATCH \
                    -H "Authorization: Bearer $ACCESS_TOKEN" \
                    -H "Content-Type: $MIME" \
                    --upload-file "$FILE" \
                    "https://www.googleapis.com/upload/drive/v3/files/$EXISTING?uploadType=media" \
                    | grep -oP '"id"\s*:\s*"\K[^"]+'
                echo "  Updated: $NAME"
            else
                # Create new file
                local METADATA="{\"name\":\"$NAME\""
                [[ -n "$GDRIVE_FOLDER_ID" ]] && METADATA="$METADATA,\"parents\":[\"$GDRIVE_FOLDER_ID\"]"
                METADATA="$METADATA}"

                curl -s -X POST \
                    -H "Authorization: Bearer $ACCESS_TOKEN" \
                    -F "metadata=$METADATA;type=application/json;charset=UTF-8" \
                    -F "file=@$FILE;type=$MIME" \
                    "https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart" \
                    | grep -oP '"id"\s*:\s*"\K[^"]+'
                echo "  Uploaded: $NAME"
            fi
        }

        echo "Publishing to Google Drive..."
        gdrive_upload "$INSTALL_APK" "application/vnd.android.package-archive"
        gdrive_upload "$SRC_DIR/output-metadata.json" "application/json"
        echo "Done."
    else
        # Fallback: copy to local folder
        mkdir -p "$GDRIVE_DIR"
        cp "$INSTALL_APK" "$GDRIVE_DIR/"
        cp "$SRC_DIR/output-metadata.json" "$GDRIVE_DIR/"
        echo "Published to: $GDRIVE_DIR"
        echo ""
        echo "For Google Drive HTTP upload, create $GDRIVE_CREDS with:"
        echo "  GDRIVE_CLIENT_ID=your_client_id"
        echo "  GDRIVE_CLIENT_SECRET=your_client_secret"
        echo "  GDRIVE_REFRESH_TOKEN=your_refresh_token"
    fi
fi