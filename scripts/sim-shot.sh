#!/usr/bin/env bash
# Local iOS Simulator screenshot loop for iGuani (Debug build, minutes instead of the CI run).
#
#   scripts/sim-shot.sh <route> <out.png>
#
# <route> is an IGUANI_DEBUG_ROUTE spec (see composeApp/src/iosMain/kotlin/com/nuvio/app/DebugRoute.kt):
#   home | search | library | settings | downloads | settings:<page>
#   details:movie:603 | details:series:1399 | folder:netflix | folder:<collectionId>:<folderId>
#
# Steps: incremental Debug build for the simulator (Gradle + Xcode only redo what changed), install, launch
# with the route, wait until the screen stops changing, save a landscape PNG.
#
# Environment knobs:
#   IGUANI_SIM_DEVICE       simulator name (default "iGuani iPad Pro 13"; created if missing)
#   IGUANI_SIM_ORIENTATION  landscape (default) | portrait
#   IGUANI_SIM_NO_BUILD=1   skip the build, reuse the installed app
#   IGUANI_SIM_SETTLE       max seconds to wait for the screen to settle (default 40)
#   IGUANI_SIM_MIN_WAIT     seconds to wait before checking (default 6)
#   IGUANI_SWIFT_DEFINES    defaults to -DIGUANI_NO_IOS27 when Xcode is older than 27
#   JAVA_HOME / GRADLE_OPTS picked automatically when unset

set -euo pipefail

if [[ $# -lt 2 ]]; then
    sed -n '2,20p' "$0" >&2
    exit 64
fi
route="$1"
out="$2"
mkdir -p "$(dirname "${out}")"
out="$(cd "$(dirname "${out}")" && pwd -P)/$(basename "${out}")"

repository_root="$(cd "$(dirname "$0")/.." && pwd -P)"
device_name="${IGUANI_SIM_DEVICE:-iGuani iPad Pro 13}"
orientation="${IGUANI_SIM_ORIENTATION:-landscape}"
derived_data="${IGUANI_SIM_DERIVED_DATA:-${repository_root}/build/ios-sim-debug}"
bundle_id="com.iguani.mobile"
settle_seconds="${IGUANI_SIM_SETTLE:-40}"
min_wait="${IGUANI_SIM_MIN_WAIT:-6}"
log() { printf '[sim-shot %s] %s\n' "$(date '+%H:%M:%S')" "$*" >&2; }

# --- Java + Gradle memory (16 GB Mac: keep the daemon well below the repo's 12 GB default) ---
if [[ -z "${JAVA_HOME:-}" ]]; then
    for candidate in \
        "$(/usr/libexec/java_home -v 17 2>/dev/null || true)" \
        /opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home \
        /opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home; do
        if [[ -n "${candidate}" && -x "${candidate}/bin/java" ]]; then
            export JAVA_HOME="${candidate}"
            break
        fi
    done
fi
[[ -n "${JAVA_HOME:-}" ]] || { log "No JDK 17/21 found (brew install --cask temurin@17)."; exit 1; }
export PATH="${JAVA_HOME}/bin:/opt/homebrew/bin:${PATH}"
export GRADLE_OPTS="${GRADLE_OPTS:--Dorg.gradle.jvmargs=-Xmx6g -Dkotlin.daemon.jvm.options=-Xmx3g}"
export KOTLIN_DAEMON_JVMARGS="${KOTLIN_DAEMON_JVMARGS:--Xmx3g}"
export NUVIO_IOS_DISTRIBUTION="${NUVIO_IOS_DISTRIBUTION:-full}"

xcode_major="$(xcodebuild -version | awk 'NR==1 {split($2, v, "."); print v[1]}')"
if [[ -z "${IGUANI_SWIFT_DEFINES+x}" && "${xcode_major}" -lt 27 ]]; then
    IGUANI_SWIFT_DEFINES="-DIGUANI_NO_IOS27"
fi

# --- Simulator ---
udid="$(xcrun simctl list devices available -j | python3 -c '
import json, sys
name = sys.argv[1]
for runtime, devices in json.load(sys.stdin)["devices"].items():
    for d in devices:
        if d["name"] == name:
            print(d["udid"]); sys.exit()
' "${device_name}")"
if [[ -z "${udid}" ]]; then
    runtime="$(xcrun simctl list runtimes available -j | python3 -c '
import json, sys
ios = [r for r in json.load(sys.stdin)["runtimes"] if r["platform"] == "iOS"]
print(ios[-1]["identifier"] if ios else "")')"
    [[ -n "${runtime}" ]] || { log "No iOS simulator runtime installed."; exit 1; }
    udid="$(xcrun simctl create "${device_name}" com.apple.CoreSimulator.SimDeviceType.iPad-Pro-13-inch-M4-8GB "${runtime}")"
    log "Created simulator ${device_name} (${udid})"
fi
if ! xcrun simctl list devices | grep -q "${udid}) (Booted)"; then
    log "Booting ${device_name}"
    xcrun simctl boot "${udid}"
fi
xcrun simctl bootstatus "${udid}" -b >/dev/null

# --- Build (incremental) ---
app_path="${derived_data}/Build/Products/Debug-iphonesimulator/Nuvio.app"
if [[ "${IGUANI_SIM_NO_BUILD:-0}" != "1" ]]; then
    "${repository_root}/scripts/prepare-ios-dependencies.sh"
    build_log="${derived_data}/sim-shot-build.log"
    mkdir -p "${derived_data}"
    log "Building Debug for the simulator (log: ${build_log})"
    build_start=$(date +%s)
    if ! (
        cd "${repository_root}"
        xcodebuild \
            -project iosApp/iosApp.xcodeproj \
            -scheme iosApp \
            -configuration Debug \
            -sdk iphonesimulator \
            -destination "id=${udid}" \
            -derivedDataPath "${derived_data}" \
            -skipPackagePluginValidation \
            ONLY_ACTIVE_ARCH=YES \
            ARCHS=arm64 \
            COMPILER_INDEX_STORE_ENABLE=NO \
            ${IGUANI_SWIFT_DEFINES:+IGUANI_SWIFT_DEFINES="${IGUANI_SWIFT_DEFINES}"} \
            build
    ) >"${build_log}" 2>&1; then
        grep -E "error:|FAILED|e: " "${build_log}" | head -40 >&2 || tail -40 "${build_log}" >&2
        log "Build failed."
        exit 1
    fi
    log "Build finished in $(( $(date +%s) - build_start ))s"
    xcrun simctl install "${udid}" "${app_path}"
fi

# --- Launch with the route ---
xcrun simctl terminate "${udid}" "${bundle_id}" >/dev/null 2>&1 || true
log "Launching route '${route}' (${orientation})"
SIMCTL_CHILD_IGUANI_DEBUG_ROUTE="${route}" \
SIMCTL_CHILD_IGUANI_DEBUG_ORIENTATION="${orientation}" \
    xcrun simctl launch "${udid}" "${bundle_id}" >/dev/null

# --- Wait until two screenshots in a row are identical, then keep the last one ---
scratch="$(mktemp -d "${TMPDIR:-/tmp}/sim-shot.XXXXXX")"
trap 'rm -rf "${scratch}"' EXIT
sleep "${min_wait}"
previous=""
deadline=$(( $(date +%s) + settle_seconds ))
while :; do
    xcrun simctl io "${udid}" screenshot --type=png "${scratch}/shot.png" >/dev/null 2>&1
    digest="$(shasum "${scratch}/shot.png" | awk '{print $1}')"
    if [[ "${digest}" == "${previous}" ]]; then
        break
    fi
    if (( $(date +%s) >= deadline )); then
        log "Screen still changing after ${settle_seconds}s; keeping the last frame."
        break
    fi
    previous="${digest}"
    sleep 2
done

# simctl captures the panel in its native portrait orientation; turn it so the image reads in landscape.
width="$(sips -g pixelWidth "${scratch}/shot.png" | awk '/pixelWidth/ {print $2}')"
height="$(sips -g pixelHeight "${scratch}/shot.png" | awk '/pixelHeight/ {print $2}')"
if [[ "${orientation}" == landscape* && "${height}" -gt "${width}" ]]; then
    sips -r 270 "${scratch}/shot.png" >/dev/null
fi
mv "${scratch}/shot.png" "${out}"
log "Saved ${out}"
