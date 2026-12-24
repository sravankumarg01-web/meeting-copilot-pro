#!/bin/bash
# ============================================================
# Build MeetingCopilot Pro with bundled FreeLLMAPI
# Run this on a Windows machine with Node.js + JDK 17
# Output: build/portable/MeetingCopilot/ (ready to distribute)
# ============================================================

set -e
DIR="$(cd "$(dirname "$0")" && pwd)"
cd "$DIR"

echo ""
echo "=== MeetingCopilot Pro Full Build ==="
echo ""

# Step 1: Build Java fat JAR
echo "[1/4] Building Java app..."
./gradlew clean fatJar --no-daemon
echo "  JAR built: build/libs/meeting-copilot-pro-3.0.0-all.jar"

# Step 2: Build FreeLLMAPI binary (if Node.js available)
if command -v node &>/dev/null; then
    echo "[2/4] Building FreeLLMAPI standalone binary..."

    # Clone FreeLLMAPI if not present
    if [ ! -d "freellmapi" ]; then
        if [ -d "../meeting-copilot-full/freellmapi" ]; then
            echo "  Copying FreeLLMAPI from meeting-copilot-full..."
            cp -r ../meeting-copilot-full/freellmapi ./freellmapi
        elif [ -d "../meeting-copilot-full/meeting-copilot-full/freellmapi" ]; then
            echo "  Copying FreeLLMAPI from meeting-copilot-full inner..."
            cp -r ../meeting-copilot-full/meeting-copilot-full/freellmapi ./freellmapi
        else
            echo "  ERROR: FreeLLMAPI not found. Copy it manually to ./freellmapi/"
            echo "  Skipping FreeLLMAPI build..."
        fi
    fi

    if [ -d "freellmapi" ]; then
        cd freellmapi

        # Install deps
        if [ ! -d "node_modules" ]; then
            echo "  Installing dependencies..."
            npm install 2>&1 | tail -1
        fi

        # Build TypeScript
        if [ ! -f "server/dist/index.js" ]; then
            echo "  Building TypeScript..."
            npm run build 2>&1 | tail -1
        fi

        # Compile to standalone binary with pkg
        echo "  Compiling to standalone binary..."
        npx pkg server/dist/index.js --targets node20-win-x64 --output ../build/freellmapi-server.exe 2>&1 | tail -3

        cd "$DIR"
        echo "  FreeLLMAPI binary: build/freellmapi-server.exe"
    fi
else
    echo "[2/4] SKIP: Node.js not found -- FreeLLMAPI binary not built"
    echo "  The app will use the built-in Java proxy instead"
fi

# Step 3: Create portable app with jpackage
echo "[3/4] Creating portable app with bundled JRE..."
JPACKAGE=$(which jpackage 2>/dev/null || find /c/Program\ Files/ -name "jpackage.exe" 2>/dev/null | head -1)

if [ -n "$JPACKAGE" ]; then
    rm -rf build/portable/MeetingCopilot
    "$JPACKAGE" \
        --input build/libs \
        --main-jar meeting-copilot-pro-3.0.0-all.jar \
        --main-class copilot.MeetingCopilotApp \
        --name MeetingCopilot \
        --app-version 3.0.0 \
        --type app-image \
        --dest build/portable \
        --java-options "--enable-native-access=ALL-UNNAMED"

    echo "  Portable app: build/portable/MeetingCopilot/"

    # Step 4: Copy FreeLLMAPI binary into the portable app
    if [ -f "build/freellmapi-server.exe" ]; then
        echo "[4/4] Bundling FreeLLMAPI binary..."
        cp build/freellmapi-server.exe build/portable/MeetingCopilot/
        echo "  FreeLLMAPI bundled into portable app"
    else
        echo "[4/4] SKIP: No FreeLLMAPI binary to bundle"
    fi
else
    echo "[3/4] SKIP: jpackage not found"
    echo "[4/4] SKIP"
fi

echo ""
echo "============================================================"
echo "  BUILD COMPLETE!"
echo ""
if [ -d "build/portable/MeetingCopilot" ]; then
    echo "  Portable app: build/portable/MeetingCopilot/"
    echo "  Just zip this folder and distribute!"
    echo ""
    ls -la build/portable/MeetingCopilot/*.exe 2>/dev/null
fi
echo ""
echo "  Fat JAR: build/libs/meeting-copilot-pro-3.0.0-all.jar"
echo "============================================================"
