#!/bin/bash
set -e
ROOT="$(cd "$(dirname "$0")" && pwd)"
SDK=/home/hatch/workspace/.tools/android-sdk
REPO=/home/hatch/workspace/.tools/maven-repo
JAVA_HOME=/home/hatch/workspace/.tools/jdk-17.0.21.1+2
WORK="$ROOT/out-v10"
BT=$SDK/build-tools/34.0.0
ANDROID_JAR=$SDK/platforms/android-34/android.jar
export JAVA_HOME PATH=$JAVA_HOME/bin:$PATH
rm -rf "$WORK"; mkdir -p "$WORK/compiled" "$WORK/gen" "$WORK/classes" "$WORK/dex" "$WORK/libs" "$WORK/assets" "$WORK/jni"
cp "$REPO/org/jetbrains/kotlin/kotlin-stdlib/1.9.24/kotlin-stdlib-1.9.24.jar" "$WORK/libs/"
cp "$REPO/org/jetbrains/kotlinx/kotlinx-coroutines-core-jvm/1.9.0/kotlinx-coroutines-core-jvm-1.9.0.jar" "$WORK/libs/"
cp "$REPO/org/jetbrains/kotlinx/kotlinx-coroutines-android/1.9.0/kotlinx-coroutines-android-1.9.0.jar" "$WORK/libs/"
mkdir -p "$WORK/aar" && (cd "$WORK/aar" && unzip -qo "$ROOT/whisper-android-1.0.0.aar")
cp "$WORK/aar/classes.jar" "$WORK/libs/whisper-classes.jar"
# V10: ML Kit 中文 OCR（同捲動工具 deps-v7，模型包在 APK 內）
DEPS=/home/hatch/workspace/goals/goal-2/scroll-recorder/manual-build/deps-v7
cp "$DEPS/firebase-encoders-16.1.0.jar" "$WORK/libs/"
cp "$REPO/com/google/dagger/dagger/2.28.3/dagger-2.28.3.jar" "$WORK/libs/"
cp "$REPO/javax/inject/javax.inject/1/javax.inject-1.jar" "$WORK/libs/"
cp "$REPO/androidx/collection/collection-jvm/1.4.2/collection-jvm-1.4.2.jar" "$WORK/libs/"
AARS="$DEPS/text-recognition-chinese-16.0.1.aar $DEPS/play-services-mlkit-text-recognition-chinese-16.0.1.aar $DEPS/play-services-mlkit-text-recognition-common-19.1.0.aar $DEPS/common-18.11.0.aar $DEPS/text-recognition-bundled-common-17.0.0.aar $DEPS/vision-common-17.3.0.aar $DEPS/vision-interfaces-16.0.0.aar $DEPS/firebase-components-16.1.0.aar $DEPS/firebase-encoders-json-17.1.0.aar $DEPS/transport-api-2.2.1.aar $DEPS/transport-backend-cct-2.3.3.aar $DEPS/transport-runtime-2.2.6.aar $DEPS/play-services-base-18.5.0.aar $DEPS/play-services-basement-18.4.0.aar $REPO/com/google/android/gms/play-services-tasks/18.1.0/play-services-tasks-18.1.0.aar $REPO/androidx/core/core/1.13.1/core-1.13.1.aar $REPO/androidx/annotation/annotation/1.8.1/annotation-1.8.1.jar $REPO/androidx/lifecycle/lifecycle-common/2.6.2/lifecycle-common-2.6.2.jar"
for aar in $AARS; do
  [ -f "$aar" ] || { echo "MISSING $aar"; exit 1; }
  name=$(basename "$aar" | sed 's/\.[^.]*$//')
  if echo "$aar" | grep -q '\.jar$'; then cp "$aar" "$WORK/libs/$name.jar"; continue; fi
  mkdir -p "$WORK/aar/$name"; unzip -q -o "$aar" -d "$WORK/aar/$name"; chmod -R u+w "$WORK/aar/$name"
  cp "$WORK/aar/$name/classes.jar" "$WORK/libs/$name.jar"
  [ -d "$WORK/aar/$name/assets" ] && cp -rn "$WORK/aar/$name/assets/." "$WORK/assets/" 2>/dev/null || true
  for abi in arm64-v8a x86_64; do
    if [ -d "$WORK/aar/$name/jni/$abi" ]; then mkdir -p "$WORK/jni/$abi"; cp -n "$WORK/aar/$name/jni/$abi/"*.so "$WORK/jni/$abi/" 2>/dev/null || true; fi
  done
done
[ -f "$REPO/org/jetbrains/annotations/13.0/annotations-13.0.jar" ] && cp "$REPO/org/jetbrains/annotations/13.0/annotations-13.0.jar" "$WORK/libs/" || true
CP="$(ls "$WORK/libs/"*.jar | tr '\n' ':')$ANDROID_JAR"
"$BT/aapt2" compile --dir "$ROOT/app/src/main/res" -o "$WORK/compiled/app.zip"
"$BT/aapt2" link -o "$WORK/app.unaligned.apk" --manifest "$ROOT/app/src/main/AndroidManifest.xml" -I "$ANDROID_JAR" --java "$WORK/gen" --min-sdk-version 26 --target-sdk-version 34 "$WORK/compiled/app.zip"
find "$WORK/gen" -name "*.java" > "$WORK/r-sources.txt" || true
find "$ROOT/app/src/main/java" -name "*.kt" > "$WORK/kt-sources.txt"
KOTLINC_CP="$REPO/org/jetbrains/kotlin/kotlin-compiler-embeddable/1.9.24/kotlin-compiler-embeddable-1.9.24.jar:$REPO/org/jetbrains/kotlin/kotlin-stdlib/1.9.24/kotlin-stdlib-1.9.24.jar:$REPO/org/jetbrains/intellij/deps/trove4j/1.0.20200330/trove4j-1.0.20200330.jar:$REPO/org/jetbrains/kotlin/kotlin-reflect/1.9.22/kotlin-reflect-1.9.22.jar:$REPO/org/jetbrains/kotlin/kotlin-script-runtime/1.9.24/kotlin-script-runtime-1.9.24.jar:$REPO/org/jetbrains/annotations/13.0/annotations-13.0.jar"
java -cp "$KOTLINC_CP" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -jvm-target 17 -no-stdlib -no-reflect -cp "$CP" -d "$WORK/classes" @"$WORK/kt-sources.txt"
java -cp "$SDK/cmdline-tools/latest/lib/r8.jar" com.android.tools.r8.D8 --release --min-api 26 --output "$WORK/dex" --lib "$ANDROID_JAR" $(find "$WORK/classes" -name "*.class") "$WORK/libs/"*.jar
python3 - "$WORK/app.unaligned.apk" "$WORK/dex" "$WORK/aar/jni" "$WORK/assets" "$WORK/jni" <<'PYEOF'
import sys, zipfile, os
apk, dex_dir, jni_dir, assets_dir, mlkit_jni = sys.argv[1:6]
with zipfile.ZipFile(apk,'a',zipfile.ZIP_DEFLATED) as z:
    existing=set(z.namelist())
    for f in sorted(os.listdir(dex_dir)):
        if f.endswith('.dex') and f not in existing: z.write(os.path.join(dex_dir,f),f)
    for root,dirs,files in os.walk(jni_dir):
        for f in files:
            if f.endswith('.so'):
                full=os.path.join(root,f)
                arc='lib/'+os.path.relpath(full,jni_dir)
                if arc not in existing: z.write(full,arc)
    for base,prefix in [(assets_dir,'assets'),(mlkit_jni,'lib')]:
        for dirpath,_,files in os.walk(base):
            for f in files:
                full=os.path.join(dirpath,f)
                arc=os.path.join(prefix,os.path.relpath(full,base))
                if arc not in existing: z.write(full,arc)
print("packaged")
PYEOF
"$BT/zipalign" -f -p 4 "$WORK/app.unaligned.apk" "$WORK/app-aligned.apk" || "$BT/zipalign" -f 4 "$WORK/app.unaligned.apk" "$WORK/app-aligned.apk"
STAMP=$(TZ=Asia/Taipei date +%Y%m%d%H%M)
OUT_APK="/home/hatch/workspace/your_files/bili2txt-v10-$(TZ=Asia/Taipei date +%Y%m%d-%H%M).apk"
"$BT/apksigner" sign --ks "/home/hatch/workspace/goals/goal-2/scroll-recorder/manual-build/out/debug.keystore" --ks-pass pass:android --key-pass pass:android --out "$OUT_APK" "$WORK/app-aligned.apk"
"$BT/apksigner" verify "$OUT_APK" && echo "APK OK: $OUT_APK" && ls -lh "$OUT_APK"
