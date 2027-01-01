#!/bin/bash
set -e
ROOT="$(cd "$(dirname "$0")" && pwd)"
SDK=/home/hatch/workspace/.tools/android-sdk
REPO=/home/hatch/workspace/.tools/maven-repo
JAVA_HOME=/home/hatch/workspace/.tools/jdk-17.0.21.1+2
WORK="$ROOT/out-v9"
BT=$SDK/build-tools/34.0.0
ANDROID_JAR=$SDK/platforms/android-34/android.jar
export JAVA_HOME PATH=$JAVA_HOME/bin:$PATH
rm -rf "$WORK"; mkdir -p "$WORK/compiled" "$WORK/gen" "$WORK/classes" "$WORK/dex" "$WORK/libs"
cp "$REPO/org/jetbrains/kotlin/kotlin-stdlib/1.9.24/kotlin-stdlib-1.9.24.jar" "$WORK/libs/"
cp "$REPO/org/jetbrains/kotlinx/kotlinx-coroutines-core-jvm/1.9.0/kotlinx-coroutines-core-jvm-1.9.0.jar" "$WORK/libs/"
cp "$REPO/org/jetbrains/kotlinx/kotlinx-coroutines-android/1.9.0/kotlinx-coroutines-android-1.9.0.jar" "$WORK/libs/"
mkdir -p "$WORK/aar" && (cd "$WORK/aar" && unzip -qo "$ROOT/whisper-android-1.0.0.aar")
cp "$WORK/aar/classes.jar" "$WORK/libs/whisper-classes.jar"
[ -f "$REPO/org/jetbrains/annotations/13.0/annotations-13.0.jar" ] && cp "$REPO/org/jetbrains/annotations/13.0/annotations-13.0.jar" "$WORK/libs/" || true
CP="$(ls "$WORK/libs/"*.jar | tr '\n' ':')$ANDROID_JAR"
"$BT/aapt2" compile --dir "$ROOT/app/src/main/res" -o "$WORK/compiled/app.zip"
"$BT/aapt2" link -o "$WORK/app.unaligned.apk" --manifest "$ROOT/app/src/main/AndroidManifest.xml" -I "$ANDROID_JAR" --java "$WORK/gen" --min-sdk-version 26 --target-sdk-version 34 "$WORK/compiled/app.zip"
find "$WORK/gen" -name "*.java" > "$WORK/r-sources.txt" || true
find "$ROOT/app/src/main/java" -name "*.kt" > "$WORK/kt-sources.txt"
KOTLINC_CP="$REPO/org/jetbrains/kotlin/kotlin-compiler-embeddable/1.9.24/kotlin-compiler-embeddable-1.9.24.jar:$REPO/org/jetbrains/kotlin/kotlin-stdlib/1.9.24/kotlin-stdlib-1.9.24.jar:$REPO/org/jetbrains/intellij/deps/trove4j/1.0.20200330/trove4j-1.0.20200330.jar:$REPO/org/jetbrains/kotlin/kotlin-reflect/1.9.22/kotlin-reflect-1.9.22.jar:$REPO/org/jetbrains/kotlin/kotlin-script-runtime/1.9.24/kotlin-script-runtime-1.9.24.jar:$REPO/org/jetbrains/annotations/13.0/annotations-13.0.jar"
java -cp "$KOTLINC_CP" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -jvm-target 17 -no-stdlib -no-reflect -cp "$CP" -d "$WORK/classes" @"$WORK/kt-sources.txt"
java -cp "$SDK/cmdline-tools/latest/lib/r8.jar" com.android.tools.r8.D8 --release --min-api 26 --output "$WORK/dex" --lib "$ANDROID_JAR" $(find "$WORK/classes" -name "*.class") "$WORK/libs/"*.jar
python3 - "$WORK/app.unaligned.apk" "$WORK/dex" "$WORK/aar/jni" <<'PYEOF'
import sys, zipfile, os
apk, dex_dir, jni_dir = sys.argv[1:4]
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
print("packaged")
PYEOF
"$BT/zipalign" -f -p 4 "$WORK/app.unaligned.apk" "$WORK/app-aligned.apk" || "$BT/zipalign" -f 4 "$WORK/app.unaligned.apk" "$WORK/app-aligned.apk"
STAMP=$(TZ=Asia/Taipei date +%Y%m%d%H%M)
OUT_APK="/home/hatch/workspace/your_files/bili2txt-v9-$(TZ=Asia/Taipei date +%Y%m%d-%H%M).apk"
"$BT/apksigner" sign --ks "/home/hatch/workspace/goals/goal-2/scroll-recorder/manual-build/out/debug.keystore" --ks-pass pass:android --key-pass pass:android --out "$OUT_APK" "$WORK/app-aligned.apk"
"$BT/apksigner" verify "$OUT_APK" && echo "APK OK: $OUT_APK" && ls -lh "$OUT_APK"
