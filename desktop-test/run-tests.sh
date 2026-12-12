#!/bin/sh
# Runs every desktop proof for Hatch by CJVFX:
#   1. TestMain shrink / keep / corrupt - the original shrink engine
#      proofs (archive ends at 0 bytes; Keep leaves it untouched; a
#      damaged file stops extraction without over-truncating).
#   2. GroupTestMain   - the grouped "What is inside" list.
#   3. RescueTestMain  - Rescue mode on the corrupt ZIP (item 2).
#   4. SimpleTestMain  - 7z / RAR listing + stored extraction (item 6).
#   5. PrivDestTestMain- extraction into a game folder through the
#      root backend + fake su (item 1).
#   6. TestMain queue  - three archives back to back, the middle one
#      damaged (item 4, engine level).
#   7. PasswordTestMain- ZipCrypto + WinZip AES-128/256 (item 20):
#      wrong password refused with archive untouched, right
#      password shrink-extracts to zero.
#   8. UpdateTestMain  - the update popup decision (UpdatePopupPolicy):
#      due only for a pending, not-yet-announced version, and never
#      while a job is running.
# Usage: sh desktop-test/run-tests.sh [jdk-bin-dir]
# Output is written to desktop-test.log in the project root.
set -e
cd "$(dirname "$0")/.."
JDK="${1:-$HOME/workspace/toolchain/jdk17/bin}"
export PATH="$JDK:$PATH"
SRC=app/src/main/java/com/cjd/spaceextract
OUT="$(mktemp -d)"
LOG=desktop-test.log

javac -encoding UTF-8 -d "$OUT" \
    $SRC/ArchiveFile.java $SRC/RafArchiveFile.java $SRC/SpaceExtractor.java \
    $SRC/OutputSink.java $SRC/FileOutputSink.java $SRC/Friendly.java \
    $SRC/EntryGroups.java $SRC/SimpleArchive.java $SRC/SevenZip.java \
    $SRC/RarArchive.java $SRC/Lzma.java $SRC/PrivProtocol.java $SRC/PrivServer.java \
    $SRC/PrivClient.java $SRC/PrivBackend.java $SRC/FileBackend.java \
    $SRC/RootBackend.java $SRC/RootHelperMain.java $SRC/PrivOutputSink.java \
    $SRC/GameFolders.java $SRC/UpdatePopupPolicy.java $SRC/BackNav.java \
    desktop-test/TestMain.java desktop-test/GroupTestMain.java \
    desktop-test/RescueTestMain.java desktop-test/SimpleTestMain.java \
    desktop-test/PrivDestTestMain.java desktop-test/UpdateTestMain.java \
    desktop-test/AuditTestMain.java desktop-test/PasswordTestMain.java \
    desktop-test/BackNavTestMain.java \
    desktop-test/FriendlyTestMain.java

{
    echo "=== Hatch by CJVFX desktop proofs — $(date) ==="
    echo
    python3 desktop-test/make_test_zip.py > /dev/null
    if python3 -c "import py7zr" 2>/dev/null; then
        python3 desktop-test/make_fixtures.py > /dev/null
    else
        echo "(py7zr not installed - using the fixtures already in desktop-test/fixtures)"
    fi

    echo "### 1. Shrink engine (original proofs)"
    for mode in shrink keep corrupt; do
        rm -rf desktop-test/run/$mode
        mkdir -p desktop-test/run/$mode
        if [ "$mode" = "corrupt" ]; then
            cp desktop-test/test_corrupt.zip desktop-test/run/$mode/work.zip
        else
            cp desktop-test/test.zip desktop-test/run/$mode/work.zip
        fi
        echo "--- mode: $mode"
        java -cp "$OUT" TestMain $mode \
            desktop-test/run/$mode/work.zip desktop-test/run/$mode/out
        echo
    done

    echo "### 2. Grouped list"
    java -cp "$OUT" GroupTestMain
    echo

    echo "### 3. Rescue mode"
    rm -rf desktop-test/run/rescue && mkdir -p desktop-test/run/rescue
    java -cp "$OUT" RescueTestMain \
        desktop-test/test_corrupt.zip desktop-test/run/rescue
    echo

    echo "### 4. 7z / RAR support"
    rm -rf desktop-test/run/simple && mkdir -p desktop-test/run/simple
    java -cp "$OUT" SimpleTestMain \
        desktop-test/fixtures desktop-test/run/simple
    echo

    echo "### 5. Privileged (game folder) destination"
    java -cp "$OUT" com.cjd.spaceextract.PrivDestTestMain \
        desktop-test/run/priv "$OUT" \
        desktop-test/test.zip desktop-test/test_corrupt.zip
    echo

    echo "### 6. Queue (engine level)"
    rm -rf desktop-test/run/queue && mkdir -p desktop-test/run/queue
    java -cp "$OUT" TestMain queue \
        desktop-test/fixtures desktop-test/run/queue
    echo

    echo "### 7. Update popup decision"
    java -cp "$OUT" com.cjd.spaceextract.UpdateTestMain
    echo

    echo "### 8. Password ZIPs (ZipCrypto + AES)"
    if command -v openssl >/dev/null 2>&1; then
        rm -rf desktop-test/run/password && mkdir -p desktop-test/run/password/fixtures
        python3 desktop-test/make_password_fixtures.py desktop-test/run/password/fixtures > /dev/null
        java -cp "$OUT" PasswordTestMain \
            desktop-test/run/password/fixtures desktop-test/run/password
    else
        echo "(openssl not installed - password fixtures skipped)"
    fi
    echo
    echo "### 9. Audit regressions (preflight + path cleaning)"
    java -cp "$OUT" AuditTestMain
    echo

    echo
    echo "### 10. Friendly guide (show once, plain text)"
    java -cp "$OUT" FriendlyTestMain
    echo
    echo "### 11. Back button matrix"
    java -cp "$OUT" com.cjd.spaceextract.BackNavTestMain
    echo
    echo "ALL DESKTOP PROOFS PASSED"
} 2>&1 | tee "$LOG"
