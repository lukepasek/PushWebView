#!/bin/bash
cd "$(dirname "$0")"

PKG="pl.net.xtech.rvdashlauncher"
ACTIVITY="pl.net.xtech.launcher.HomeActivity"
APK="launcher/build/outputs/apk/debug/launcher-debug.apk"
APK_RELEASE="launcher/build/outputs/apk/release/launcher-release.apk"
EMULATOR="/home/luke/Android/Sdk/emulator/emulator"
AVD="@Pixel_3a_API_36_extension_level_17_x86_64"
GRADLE_FILE="launcher/build.gradle"
GDRIVE_DIR="${GDRIVE_DIR:-$HOME/Google Drive/RVDash}"
GDRIVE_CREDS="${GDRIVE_CREDS:-.gdrive_credentials}"
GDRIVE_FOLDER_ID="${GDRIVE_FOLDER_ID:-}"

# Bump versionCode and versionName on every build
OLD_CODE=$(grep -oP 'versionCode \K\d+' "$GRADLE_FILE")
NEW_CODE=$((OLD_CODE + 1))
sed -i "s/versionCode $OLD_CODE/versionCode $NEW_CODE/" "$GRADLE_FILE"
OLD_NAME=$(grep -oP 'versionName "\K[^"]+' "$GRADLE_FILE")
MAJOR=$(echo "$OLD_NAME" | cut -d. -f1)
MINOR=$(echo "$OLD_NAME" | cut -d. -f2)
NEW_NAME="$MAJOR.$((MINOR + 1))"
sed -i "s/versionName \"$OLD_NAME\"/versionName \"$NEW_NAME\"/" "$GRADLE_FILE"
echo "version: $OLD_NAME ($OLD_CODE) -> $NEW_NAME ($NEW_CODE)"

CLEAN=""
REBOOT=""
RELEASE=""
REBOOT_ONLY=""
PUBLISH=""
for arg in "$@"; do
    case "$arg" in
        clean|-c|--clean) CLEAN=1 ;;
        device|-d|--device) TARGET="-d" ;;
        reboot|-r|--reboot) REBOOT=1 ;;
        release|--release) RELEASE=1 ;;
        reboot-only|--reboot-only) REBOOT_ONLY=1 ;;
        publish|-p|--publish) PUBLISH=1 ;;
    esac
done

if [[ -z "$TARGET" ]]; then
    EMU_SERIAL=$(adb devices | grep -oP 'emulator-\d+' | head -1)
    if [[ -n "$EMU_SERIAL" ]]; then
        TARGET="-s $EMU_SERIAL"
    else
        echo "No emulator running, starting one..."
        EMU=$($EMULATOR -list-avds | head -1)
        if [[ -z "$EMU" ]]; then
            echo "No AVDs found. Create one in Android Studio first."
            exit 1
        fi
        $EMULATOR -avd "$EMU" &
        adb wait-for-device
        echo "Emulator started: $EMU"
        EMU_SERIAL=$(adb devices | grep -oP 'emulator-\d+' | head -1)
        TARGET="-s $EMU_SERIAL"
    fi
fi

if [[ -n "$REBOOT_ONLY" ]]; then
    echo "Rebooting device..."
    adb $TARGET reboot
    adb wait-for-device
    echo "Device back online"
    exit 0
fi

if [[ -n "$RELEASE" ]]; then
    BUILD_TASK=":launcher:assembleRelease"
    INSTALL_APK="$APK_RELEASE"
    echo "Release build..."
else
    BUILD_TASK=":launcher:assembleDebug"
    INSTALL_APK="$APK"
fi

if [[ -n "$CLEAN" ]]; then
    echo "Clean build..."
    ./gradlew clean $BUILD_TASK 2>&1 
    # | grep -E "BUILD|FAIL" | tail -3
else
    rm -rf launcher/build
    ./gradlew $BUILD_TASK 2>&1 
    # | grep -E "BUILD|FAIL" | tail -3
fi

adb $TARGET install -r "$INSTALL_APK" && \
adb $TARGET shell am force-stop "$PKG" && \
adb $TARGET shell am kill "$PKG" && \
sleep 1 && \
if [[ -n "$REBOOT" ]]; then
    echo "Rebooting device..."
    adb $TARGET reboot
    adb wait-for-device
    sleep 5
    adb $TARGET shell am start -W -n "$PKG/$ACTIVITY"
else
    adb $TARGET shell am start -W -n "$PKG/$ACTIVITY"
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