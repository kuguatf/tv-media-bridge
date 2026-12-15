#!/bin/bash
# 构建并部署 APK 到电视盒或模拟器
# 用法: ./deploy.sh tv | emulator

set -e

SERIAL=""
case "$1" in
  tv)       SERIAL="192.168.31.125:5555" ;;
  emulator) SERIAL="127.0.0.1:6555" ;;
  *)
    echo "用法: ./deploy.sh tv | emulator"
    exit 1
    ;;
esac

ADB="${ANDROID_HOME:-$HOME/Library/Android/sdk}/platform-tools/adb"
APK="app/build/outputs/apk/debug/app-debug.apk"

echo "==> 构建 APK..."
./gradlew :app:assembleDebug

echo "==> 安装到 $SERIAL..."
$ADB -s "$SERIAL" install -r "$APK"

echo "==> 启动 App..."
$ADB -s "$SERIAL" shell am start -n com.kuguatf.tvmediabridge/.MainActivity

echo "==> 完成"
