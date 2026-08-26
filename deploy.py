#!/usr/bin/env python3
"""Build, install and launch RVDashLauncher. Port of deploy.sh / deploy.ps1.

With no arguments: install the APK on the emulator (starting it if needed) and
restart the app. The APK is only rebuilt if it is not there -- pass `clean` to
force a rebuild. The version is bumped only when a build actually happens, so
the installed APK and the version in build.gradle never disagree.

Usage:
    python deploy.py [clean] [build] [device] [reboot] [release]
                     [reboot-only] [emulator] [devices] [publish]

    clean        force a rebuild: gradle clean, then assemble
    build        assemble only -- no install, no launch (always builds)
    device       target a physical device (adb -d) instead of the emulator
    reboot       reboot the device after installing, before launching
    release      assembleRelease and install the release APK
    reboot-only  reboot the target and stop
    emulator     start the AVD and wait for boot, then stop (no version bump)
    devices      list what adb can see and stop (no version bump, no build)
    publish      upload the APK and its metadata to Google Drive after launching

Every word also accepts a -x / --word form, as in the shell versions.

Stdlib only, on purpose: this runs on a fresh checkout with nothing installed
but Python, on both the Linux box and the Windows one.
"""

import json
import os
import re
import shutil
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parent

PKG = "pl.net.xtech.rvdashlauncher"
ACTIVITY = "pl.net.xtech.launcher.HomeActivity"
APK_DEBUG = ROOT / "launcher/build/outputs/apk/debug/launcher-debug.apk"
APK_RELEASE = ROOT / "launcher/build/outputs/apk/release/launcher-release.apk"
GRADLE_FILE = ROOT / "launcher/build.gradle"

GDRIVE_CREDS = Path(os.environ.get("GDRIVE_CREDS") or ROOT / ".gdrive_credentials")
GDRIVE_DIR = Path(os.environ.get("GDRIVE_DIR") or Path.home() / "Google Drive/RVDash")
GDRIVE_FOLDER_ID = os.environ.get("GDRIVE_FOLDER_ID") or ""

IS_WINDOWS = os.name == "nt"


# --------------------------------------------------------------------- plumbing

def die(message):
    print(message, file=sys.stderr)
    sys.exit(1)


def run(argv, check=True):
    """Runs a command with its output going straight to this terminal."""
    # A child writes to the fd directly while print() sits in Python's buffer, so
    # without this the script's own lines land after output they introduced --
    # visible the moment stdout is a pipe rather than a console.
    sys.stdout.flush()
    result = subprocess.run([str(a) for a in argv], cwd=ROOT)
    if check and result.returncode != 0:
        die("failed (%d): %s" % (result.returncode, " ".join(str(a) for a in argv)))
    return result.returncode


def capture(argv):
    """Runs a command and returns (combined output, exit code).

    stderr is folded into stdout because that is where adb puts the half of its
    reporting this script has to match on: INSTALL_FAILED_UPDATE_INCOMPATIBLE
    arrives on stderr on some platform-tools builds and stdout on others.
    """
    result = subprocess.run(
        [str(a) for a in argv], cwd=ROOT,
        stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
        universal_newlines=True)
    return result.stdout or "", result.returncode


# ------------------------------------------------------------------ SDK tooling

def resolve_sdk():
    """Finds the SDK, and reports which of the several sources won.

    local.properties comes first for the same reason Gradle reads it first: it is
    the one setting that is definitely in agreement with the build. adb and the
    emulator are usually absent from PATH on Windows, so nothing here relies on
    a bare name resolving.

    Returns (path, where it came from) -- the second half exists only to be
    printed. Four candidate sources, silently ordered, is exactly the arrangement
    that wastes an afternoon when a second SDK is installed and the build and the
    install end up disagreeing about which one is current.
    """
    props = ROOT / "local.properties"
    if props.exists():
        for line in props.read_text(encoding="utf-8", errors="replace").splitlines():
            match = re.match(r"\s*sdk\.dir\s*=\s*(.+?)\s*$", line)
            if match:
                # .properties escaping: \: -> :, \\ -> \
                return Path(match.group(1).replace("\\:", ":").replace("\\\\", "\\")), \
                    "local.properties"

    candidates = [(os.environ.get("ANDROID_HOME"), "ANDROID_HOME"),
                  (os.environ.get("ANDROID_SDK_ROOT"), "ANDROID_SDK_ROOT")]
    if IS_WINDOWS:
        candidates.append((os.path.join(os.environ.get("LOCALAPPDATA", ""), "Android", "Sdk"),
                           "default location"))
    else:
        candidates.append((str(Path.home() / "Android/Sdk"), "default location"))
        candidates.append((str(Path.home() / "Library/Android/sdk"), "default location"))
    for candidate, source in candidates:
        if candidate and Path(candidate).is_dir():
            return Path(candidate), source
    die("Android SDK not found. Set sdk.dir in local.properties or ANDROID_HOME.")


def sdk_tool(sdk, *parts):
    exe = ".exe" if IS_WINDOWS else ""
    return sdk.joinpath(*parts).with_name(parts[-1] + exe)


# Resolved by init_sdk() rather than at import, so that --help works on a machine
# with no SDK at all.
ADB = None
EMULATOR = None

# Filled in once a target is chosen; every adb call carries it.
adb_target = []


def init_sdk():
    global ADB, EMULATOR
    sdk, source = resolve_sdk()
    ADB = sdk_tool(sdk, "platform-tools", "adb")
    EMULATOR = sdk_tool(sdk, "emulator", "emulator")
    # Printed before the check below, so a broken SDK still says which one it was.
    print("sdk: %s (%s)" % (sdk, source))
    print("adb: %s" % ADB)
    if not ADB.exists():
        die("adb not found at %s" % ADB)


def adb(*args, check=True):
    return run([ADB, *adb_target, *args], check=check)


def adb_capture(*args):
    return capture([ADB, *adb_target, *args])


# --------------------------------------------------------------- emulator boot

def start_emulator(wait_for_boot=False):
    """Returns the serial of a running emulator, starting one if there is none."""
    serial = first_emulator_serial()
    if serial:
        print("Emulator already running: %s" % serial)
    else:
        print("No emulator running, starting one...")
        if not EMULATOR.exists():
            die("emulator not found at %s" % EMULATOR)
        avd = os.environ.get("AVD")
        if not avd:
            listed, _ = capture([EMULATOR, "-list-avds"])
            names = [n.strip() for n in listed.splitlines() if n.strip()]
            avd = names[0] if names else None
        if not avd:
            die("No AVDs found. Create one in Android Studio first.")
        # Detached, and deliberately not waited on: the emulator process lives for
        # as long as the VM does, so a blocking call here would never return.
        kwargs = {"creationflags": 0x00000008} if IS_WINDOWS else {"start_new_session": True}
        subprocess.Popen([str(EMULATOR), "-avd", avd.lstrip("@")],
                         stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, **kwargs)
        run([ADB, "wait-for-device"])
        print("Emulator started: %s" % avd)
        serial = first_emulator_serial()

    if not serial:
        die("emulator is up but adb does not list it; check 'adb devices'")

    if wait_for_boot:
        # wait-for-device only waits for adbd; the UI is not up until this flips.
        print("Waiting for boot to complete...")
        while True:
            out, _ = capture([ADB, "-s", serial, "shell", "getprop", "sys.boot_completed"])
            if out.strip() == "1":
                break
            time.sleep(2)
        print("Boot complete.")
    return serial


def first_emulator_serial():
    out, _ = capture([ADB, "devices"])
    match = re.search(r"emulator-\d+", out)
    return match.group(0) if match else None


# --------------------------------------------------- version bump on every build

def bump_version():
    """Raises versionCode by one and the versionName minor by one."""
    # newline="" keeps the file's existing line endings: rewriting LF as CRLF (or
    # the reverse) would turn a two-line change into a whole-file diff.
    with open(GRADLE_FILE, "r", encoding="utf-8", newline="") as handle:
        text = handle.read()

    code_match = re.search(r"versionCode\s+(\d+)", text)
    if not code_match:
        die("versionCode not found in %s" % GRADLE_FILE)
    old_code = int(code_match.group(1))
    new_code = old_code + 1

    name_match = re.search(r'versionName\s+"([^"]+)"', text)
    if not name_match:
        die("versionName not found in %s" % GRADLE_FILE)
    old_name = name_match.group(1)
    parts = old_name.split(".")
    new_name = "%s.%d" % (parts[0], int(parts[1]) + 1)

    text = text[:code_match.start()] + "versionCode %d" % new_code + text[code_match.end():]
    # Re-found rather than reused: the substitution above shifts every offset after it.
    text = re.sub(r'versionName\s+"%s"' % re.escape(old_name),
                  'versionName "%s"' % new_name, text, count=1)

    # No BOM, which Groovy rejects, and no newline translation on the way out.
    with open(GRADLE_FILE, "w", encoding="utf-8", newline="") as handle:
        handle.write(text)
    print("version: %s (%d) -> %s (%d)" % (old_name, old_code, new_name, new_code))


# ------------------------------------------------------------------- the build

def gradle(*tasks):
    wrapper = ROOT / ("gradlew.bat" if IS_WINDOWS else "gradlew")
    if not wrapper.exists():
        die("gradle wrapper not found at %s" % wrapper)
    # CreateProcess cannot start a .bat on its own -- officially it needs the
    # command interpreter named explicitly -- so the wrapper goes through cmd on
    # Windows. cmd /c passes the child's exit code straight back out.
    prefix = ["cmd", "/c"] if IS_WINDOWS else []
    run([*prefix, wrapper, *tasks])


def newest_source_time():
    """Latest mtime across the sources a build would consume.

    Used only to warn. Reusing an APK is the point of the default path, but doing
    it silently after a source edit would install yesterday's code and report
    success, which is the one failure mode of this shortcut that looks like it
    worked.
    """
    newest = 0.0
    for name in ("launcher/build.gradle", "build.gradle", "gradle.properties"):
        path = ROOT / name
        if path.exists():
            newest = max(newest, path.stat().st_mtime)
    for parent, _, files in os.walk(ROOT / "launcher/src"):
        for name in files:
            try:
                newest = max(newest, os.stat(os.path.join(parent, name)).st_mtime)
            except OSError:
                pass
    return newest


def warn_if_stale(apk):
    if newest_source_time() > apk.stat().st_mtime:
        print("WARNING: sources are newer than this APK -- it does not include your "
              "latest edits.")
        print("         Run with 'clean' to rebuild.")


def install_apk(apk):
    out, code = adb_capture("install", "-r", apk)
    print(out.rstrip())

    # A debug build signed with a different keystore cannot upgrade in place.
    # The only fix is to drop the installed copy first (this wipes its app data).
    if "INSTALL_FAILED_UPDATE_INCOMPATIBLE" in out:
        print("Signature mismatch -- uninstalling %s (app data will be lost) "
              "and retrying..." % PKG)
        adb("uninstall", PKG, check=False)
        out, code = adb_capture("install", "-r", apk)
        print(out.rstrip())

    if code != 0:
        die("adb install failed")


# ------------------------------------------------------------------ publishing

def read_creds(path):
    """Reads the same KEY=value file the bash version sources."""
    creds = {}
    for line in path.read_text(encoding="utf-8", errors="replace").splitlines():
        match = re.match(r"\s*([A-Z_]+)\s*=\s*(.*?)\s*$", line)
        if match:
            creds[match.group(1)] = match.group(2).strip("\"'")
    return creds


def http(url, method="GET", headers=None, data=None, content_type=None):
    """One request, with the response parsed as JSON when there is a body."""
    request = urllib.request.Request(url, data=data, method=method)
    for key, value in (headers or {}).items():
        request.add_header(key, value)
    if content_type:
        request.add_header("Content-Type", content_type)
    try:
        with urllib.request.urlopen(request) as response:
            body = response.read()
    except urllib.error.HTTPError as error:
        detail = error.read().decode("utf-8", "replace")
        raise RuntimeError("%s %s -> %d %s" % (method, url, error.code, detail)) from None
    return json.loads(body) if body else {}


def drive_access_token(creds):
    """Trades the long-lived refresh token for an access token.

    A refresh token is what makes this usable unattended: the interactive consent
    happened once, when the credentials file was created, and nothing here can
    prompt for a browser.
    """
    payload = urllib.parse.urlencode({
        "client_id": creds.get("GDRIVE_CLIENT_ID", ""),
        "client_secret": creds.get("GDRIVE_CLIENT_SECRET", ""),
        "refresh_token": creds.get("GDRIVE_REFRESH_TOKEN", ""),
        "grant_type": "refresh_token",
    }).encode()
    token = http("https://oauth2.googleapis.com/token", method="POST", data=payload,
                 content_type="application/x-www-form-urlencoded")
    if not token.get("access_token"):
        raise RuntimeError("no access_token in response: %s" % token)
    return token["access_token"]


def drive_upload(token, path, mime):
    """Uploads one file, replacing the previous build of the same name.

    Replace rather than add, because Drive happily keeps several files with one
    name and the point of publishing here is that a fixed link always resolves to
    the newest build. Metadata and bytes go in two requests rather than one
    multipart body, which is both simpler to build by hand and the shape the
    PowerShell version settled on.
    """
    headers = {"Authorization": "Bearer %s" % token}
    name = path.name

    query = "name='%s'" % name
    if GDRIVE_FOLDER_ID:
        query += " and '%s' in parents" % GDRIVE_FOLDER_ID
    listing = http("https://www.googleapis.com/drive/v3/files?q=%s&fields=files(id)"
                   % urllib.parse.quote(query), headers=headers)
    existing = listing.get("files") or []

    if existing:
        file_id = existing[0]["id"]
        verb = "Updated"
    else:
        metadata = {"name": name}
        if GDRIVE_FOLDER_ID:
            metadata["parents"] = [GDRIVE_FOLDER_ID]
        created = http("https://www.googleapis.com/drive/v3/files", method="POST",
                       headers=headers, data=json.dumps(metadata).encode(),
                       content_type="application/json; charset=UTF-8")
        file_id = created["id"]
        verb = "Uploaded"

    http("https://www.googleapis.com/upload/drive/v3/files/%s?uploadType=media" % file_id,
         method="PATCH", headers=headers, data=path.read_bytes(), content_type=mime)
    print("  %s: %s" % (verb, name))


def publish(install_apk_path):
    src_dir = install_apk_path.parent
    metadata = src_dir / "output-metadata.json"

    if not GDRIVE_CREDS.exists():
        # Fallback: copy into a locally synced folder and let the desktop client
        # do the upload. Works with no credentials at all, at the cost of needing
        # Drive actually mounted.
        GDRIVE_DIR.mkdir(parents=True, exist_ok=True)
        shutil.copy2(install_apk_path, GDRIVE_DIR)
        if metadata.exists():
            shutil.copy2(metadata, GDRIVE_DIR)
        print("Published to: %s" % GDRIVE_DIR)
        print()
        print("For Google Drive HTTP upload, create %s with:" % GDRIVE_CREDS)
        print("  GDRIVE_CLIENT_ID=your_client_id")
        print("  GDRIVE_CLIENT_SECRET=your_client_secret")
        print("  GDRIVE_REFRESH_TOKEN=your_refresh_token")
        return

    try:
        token = drive_access_token(read_creds(GDRIVE_CREDS))
    except RuntimeError as error:
        print("Failed to get access token")
        die(str(error))

    print("Publishing to Google Drive...")
    try:
        drive_upload(token, install_apk_path, "application/vnd.android.package-archive")
        if metadata.exists():
            drive_upload(token, metadata, "application/json")
    except RuntimeError as error:
        die("upload failed: %s" % error)
    print("Done.")


# ------------------------------------------------------------------------ main

FLAGS = {
    "clean": ("clean", "-c", "--clean"),
    "build_only": ("build", "-b", "--build"),
    "device": ("device", "-d", "--device"),
    "reboot": ("reboot", "-r", "--reboot"),
    "release": ("release", "--release"),
    "reboot_only": ("reboot-only", "--reboot-only"),
    "publish": ("publish", "-p", "--publish"),
    "emulator_only": ("emulator", "-e", "--emulator", "emulator-only", "--emulator-only"),
    "devices": ("devices", "--devices"),
}


def parse_args(argv):
    """Hand-rolled rather than argparse, to keep the shell versions' bare words.

    argparse has no notion of an option spelled both `clean` and `--clean`, and
    these three scripts are called interchangeably from the same shell history.
    """
    options = {name: False for name in FLAGS}
    for arg in argv:
        if arg in ("-h", "--help", "help"):
            print(__doc__)
            sys.exit(0)
        for name, aliases in FLAGS.items():
            if arg in aliases:
                options[name] = True
                break
        else:
            print("Unknown argument: %s" % arg, file=sys.stderr)
    return options


def main(argv):
    global adb_target
    options = parse_args(argv)
    init_sdk()

    # Just report what adb can see. Before the version bump on purpose: asking what
    # is attached should not leave a version change behind in the working tree.
    if options["devices"]:
        # -l adds the model and transport, which is the difference between two
        # anonymous serials and knowing which one is the head unit.
        adb("devices", "-l")
        return 0

    # Start the emulator and stop there -- no version bump, no build, no install.
    if options["emulator_only"]:
        serial = start_emulator(wait_for_boot=True)
        print("Ready: %s" % serial)
        return 0

    release = options["release"]
    task = ":launcher:assembleRelease" if release else ":launcher:assembleDebug"
    install_path = APK_RELEASE if release else APK_DEBUG

    # The version bump lives with the build rather than at the top of the script,
    # so that a run which installs an existing APK leaves build.gradle alone. A
    # bump without a build would put a version number in the tree that no APK
    # anywhere has been built with.
    if options["build_only"]:
        print("Build only, skipping install...")
        bump_version()
        gradle(task)
        return 0

    adb_target = ["-d"] if options["device"] else ["-s", start_emulator()]

    if options["reboot_only"]:
        print("Rebooting device...")
        adb("reboot")
        adb("wait-for-device")
        print("Device back online")
        return 0

    if options["clean"]:
        if release:
            print("Release build...")
        print("Clean build...")
        bump_version()
        gradle("clean", task)
    elif not install_path.exists():
        if release:
            print("Release build...")
        print("No APK at %s, building..." % install_path.relative_to(ROOT))
        bump_version()
        # No wipe of launcher/build here, which is where the shell versions put
        # their `rm -rf`. That made sense when every run built: it guaranteed the
        # installed APK was the one just produced. Now that a run can install an
        # existing APK, wiping the whole module output to build one variant would
        # throw away the other variant's APK and force the next default run to
        # rebuild -- exactly what reuse is meant to avoid. `clean` is the way to
        # ask for a scorched build, and assemble overwrites its own output anyway.
        gradle(task)
    else:
        print("Reusing existing APK: %s" % install_path.relative_to(ROOT))
        warn_if_stale(install_path)

    if not install_path.exists():
        die("APK not found: %s" % install_path)

    install_apk(install_path)

    # Not checked: force-stop and kill both fail harmlessly when the app is not
    # running, which is the normal case right after a fresh install.
    adb("shell", "am", "force-stop", PKG, check=False)
    adb("shell", "am", "kill", PKG, check=False)
    time.sleep(1)

    if options["reboot"]:
        print("Rebooting device...")
        adb("reboot")
        adb("wait-for-device")
        time.sleep(5)
    adb("shell", "am", "start", "-W", "-n", "%s/%s" % (PKG, ACTIVITY))

    if options["publish"]:
        publish(install_path)
    return 0


if __name__ == "__main__":
    try:
        sys.exit(main(sys.argv[1:]))
    except KeyboardInterrupt:
        sys.exit(130)
