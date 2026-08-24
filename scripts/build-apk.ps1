# Assembles an installable debug APK without Gradle.
#
# WHY THIS EXISTS: no Gradle daemon can start on this machine — Selector.open()
# fails in every installed JDK, so the client cannot talk to the daemon. The
# Android build tools (aapt2, d8, zipalign, apksigner) are standalone and do not
# need it, and kotlinc runs in-process, so the pipeline can be driven by hand.
#
# WHAT IT IS NOT: this is not `:app:assembleDebug`. It does not run R8 and does not
# run the spec IV.3 CI gates. Ship nothing from this script — it is for getting
# current code onto a device to test, and that is all.
#
# Two things it learned the hard way, both of which crashed or would have crashed
# the app on launch:
#
#   1. Library ASSETS are not optional. PDFBox keeps 112 font-metric and CMap files
#      there and DraftbenchApplication.onCreate initialises it, so an APK without
#      them dies before the first frame with nothing pointing at assets as
#      the cause.
#   2. Library MANIFEST components must be merged, not hand-picked. Hand-picking
#      worked until ML Kit arrived with a provider, three services, an activity and
#      required meta-data. They are now collected automatically and components
#      declared by several libraries have their meta-data unioned, as the real
#      merger does.
#
# Network permissions contributed by libraries are refused here on purpose and
# reported loudly — see the note in app/src/main/AndroidManifest.xml.

$ErrorActionPreference = "Continue"

$ROOT = Split-Path -Parent $PSScriptRoot
$WORK = Join-Path $ROOT "build\manual-apk"
$LIB  = Join-Path $ROOT "build\kotlinc-verify\applib"
$SRC  = Join-Path $ROOT "app\src\main"
$G    = "$env:USERPROFILE\.gradle\caches\modules-2\files-2.1"
$SDK  = "$env:LOCALAPPDATA\Android\Sdk"
# Newest available, not the compileSdk-matching one: some cached androidx artifacts
# carry Java 21 bytecode (class file major 65), which build-tools 34's d8 refuses.
# aapt2 and d8 are independent of compileSdk, which is fixed by the android.jar
# passed to -I / --lib below.
$BT   = (Get-ChildItem (Join-Path $SDK "build-tools") -Directory |
          Sort-Object { try { [version]$_.Name } catch { [version]"0.0.0" } } |
          Select-Object -Last 1).FullName
$ANDROID = Join-Path $SDK "platforms\android-34\android.jar"
$JAVA = Join-Path $env:JAVA_HOME "bin\java.exe"
$JAVAC = Join-Path $env:JAVA_HOME "bin\javac.exe"

$APP_ID = "com.draftbench.debug"

foreach ($p in @($BT, $ANDROID, $JAVA, $JAVAC, $LIB)) {
  if (-not (Test-Path $p)) { Write-Host "MISSING: $p"; exit 1 }
}

if (Test-Path $WORK) { Remove-Item $WORK -Recurse -Force }
New-Item -ItemType Directory -Force -Path "$WORK\res","$WORK\gen","$WORK\classes","$WORK\dex" | Out-Null

# --- 1. dependencies --------------------------------------------------------
# Resolved straight from the Gradle cache: plain jars are taken as they are, aars
# are unpacked for their classes.jar and their res/. Versions are pinned to what
# build.gradle.kts declares — without that, a newer copy left in the cache by
# another project silently changes the API being compiled against.
$pins = @{
  "androidx.compose.runtime"    = "1.7."
  "androidx.compose.ui"         = "1.7."
  "androidx.compose.foundation" = "1.7."
  "androidx.compose.material"   = "1.7."
  "androidx.compose.animation"  = "1.7."
  "androidx.compose.material3"  = "1.3."
  "androidx.activity"           = "1.9."
  "androidx.lifecycle"          = "2.8."
  "androidx.navigation"         = "2.8."
  "androidx.core"               = "1.13."
  # 1.9 rather than 1.8, because kotlinx-coroutines-android — which supplies
  # Dispatchers.Main — has no 1.8.x in this cache, and dropping it would break
  # anything that touches the main dispatcher at runtime.
  "org.jetbrains.kotlinx"       = "1.9."
}

# material-icons-extended is banned outright by spec VII.5.2 trap #1. The test and
# tooling artifacts are not dependencies of this app; they only appear because the
# cache is shared with other projects.
$excluded = @(
  "androidx.compose.material:material-icons-extended",
  "androidx.compose.ui:ui-test",
  "androidx.compose.ui:ui-test-android",
  "androidx.compose.ui:ui-test-junit4",
  "androidx.compose.ui:ui-test-junit4-android",
  "androidx.compose.ui:ui-test-manifest",
  "androidx.appcompat:appcompat",
  "org.jetbrains.kotlinx:kotlinx-coroutines-test",
  "org.jetbrains.kotlinx:kotlinx-coroutines-test-jvm"
)

$groups = @(
  "androidx.compose.runtime","androidx.compose.ui","androidx.compose.foundation",
  "androidx.compose.material3","androidx.compose.material","androidx.compose.animation",
  "androidx.core","androidx.activity","androidx.lifecycle","androidx.navigation",
  "androidx.documentfile","androidx.annotation","androidx.collection","androidx.savedstate",
  "androidx.emoji2","androidx.autofill","androidx.customview","androidx.versionedparcelable",
  "androidx.arch.core","androidx.profileinstaller","androidx.startup","androidx.tracing",
  "androidx.concurrent","androidx.interpolator","androidx.loader","androidx.window",
  "androidx.graphics","androidx.compose","androidx.navigationevent","androidx.resourceinspection",
  "androidx.exifinterface","androidx.print","androidx.vectordrawable",
  "com.google.zxing","com.tom-roush","org.bouncycastle","org.jetbrains.kotlinx"
)

# Defined here rather than further down because the ML Kit merge below needs the
# Kotlin runtime's location to dedupe against it.
function J($p) {
  (Get-ChildItem -Path "$G\$p" -Recurse -Filter "*.jar" -EA SilentlyContinue |
    Where-Object { $_.Name -notmatch 'sources|javadoc' } | Select-Object -First 1).FullName
}
$STDLIB = J "org.jetbrains.kotlin\kotlin-stdlib\2.0.21"

function Pick-Version([string]$artifactDir, [string]$group) {
  $vs = Get-ChildItem $artifactDir -Directory -EA SilentlyContinue
  if (-not $vs) { return $null }
  $pin = $pins[$group]
  if ($pin) {
    $vs = $vs | Where-Object { $_.Name.StartsWith($pin) }
    # No version in the pinned line means this artifact is not part of that release
    # — androidx.compose.runtime:runtime-annotation, for instance, was split out of
    # runtime in 1.9. Taking the newest anyway duplicates classes that already live
    # in the pinned artifact, and d8 rejects the result.
    if (-not $vs) { return $null }
  }
  ($vs | Sort-Object { try { [version](($_.Name -replace '[^0-9.].*$','').TrimEnd('.')) } catch { [version]"0.0.0" } } |
    Select-Object -Last 1).FullName
}

$UNPACK = Join-Path $WORK "libs"
New-Item -ItemType Directory -Force -Path $UNPACK | Out-Null
$libJars = New-Object System.Collections.Generic.List[string]
$resDirs = New-Object System.Collections.Generic.List[string]
$libAssetDirs = New-Object System.Collections.Generic.List[string]
$jniDirs = New-Object System.Collections.Generic.List[string]
# Artifact names already satisfied from the Gradle cache. ML Kit's closure carries
# its own, older, copies of several androidx libraries; taking both puts the same
# class in the dex twice and d8 refuses. Gradle would resolve this to the highest
# version, so the cache copy — which is the pinned one — wins.
$haveArtifacts = New-Object System.Collections.Generic.HashSet[string]

foreach ($grp in $groups) {
  $grpDir = Join-Path $G $grp
  if (-not (Test-Path $grpDir)) { continue }
  foreach ($art in Get-ChildItem $grpDir -Directory) {
    if ($excluded -contains "$($grp):$($art.Name)") { continue }
    # BouncyCastle ships the same classes under several JDK-target variants. Only
    # jdk15to18 is built for Android's Java level (see HANDOFF), and mixing it with
    # a jdk15on copy left in the cache by another project duplicates every class.
    if ($grp -eq "org.bouncycastle" -and $art.Name -notlike "*-jdk15to18") { continue }
    $verDir = Pick-Version $art.FullName $grp
    if (-not $verDir) { continue }
    [void]$haveArtifacts.Add($art.Name)
    # androidx publishes some libraries as both "foo" and "foo-jvm"/"foo-android";
    # they carry the same classes, so record both spellings.
    [void]$haveArtifacts.Add(($art.Name -replace '-(jvm|android)$',''))
    $files = Get-ChildItem $verDir -Recurse -File -EA SilentlyContinue |
      Where-Object { $_.Extension -in @(".jar",".aar") -and $_.Name -notmatch 'sources|javadoc' }
    foreach ($f in $files) {
      if ($f.Extension -eq ".jar") { $libJars.Add($f.FullName); continue }
      $dest = Join-Path $UNPACK ("{0}_{1}" -f $grp, $art.Name)
      if (-not (Test-Path $dest)) {
        New-Item -ItemType Directory -Force -Path $dest | Out-Null
        Copy-Item $f.FullName "$dest\a.zip" -Force
        try { Expand-Archive "$dest\a.zip" -DestinationPath $dest -Force } catch {}
        Remove-Item "$dest\a.zip" -Force -EA SilentlyContinue
      }
      if (Test-Path "$dest\classes.jar") { $libJars.Add("$dest\classes.jar") }
      $r = Join-Path $dest "res"
      if ((Test-Path $r) -and (Get-ChildItem $r -Recurse -File -EA SilentlyContinue).Count -gt 0) {
        $resDirs.Add($r)
      }
      # Library assets are not optional. PDFBox keeps its font metrics and CMaps
      # here (112 files), and DraftbenchApplication.onCreate calls
      # PDFBoxResourceLoader.init() — so omitting them crashes the app on launch,
      # before any UI, with no clue that assets are the cause.
      $la = Join-Path $dest "assets"
      if ((Test-Path $la) -and (Get-ChildItem $la -Recurse -File -EA SilentlyContinue).Count -gt 0) {
        $libAssetDirs.Add($la)
      }
      $lj = Join-Path $dest "jni"
      if (Test-Path $lj) { $jniDirs.Add($lj) }
    }
  }
}
# ML Kit (feature 58). Fetched separately by scripts\fetch-mlkit.ps1 because it is
# not in the Gradle cache — a real Gradle build resolves it from the coordinate in
# build.gradle.kts instead.
$mlkitDir = Join-Path $ROOT "build\mlkit-libs"

function Artifact-NameOf([string]$path) {
  # Either "<artifact>-<version>.jar", or the unpacked aar "x_<artifact>\classes.jar",
  # or a Gradle cache path ".../<group>/<artifact>/<version>/<hash>/<file>".
  if ($path -match '\\x_([^\\]+)\\classes\.jar$') { return $Matches[1] }
  if ($path -match '\\([^\\]+)\\[^\\]+\\[0-9a-f]{20,}\\[^\\]+$') { return $Matches[1] }
  return ([System.IO.Path]::GetFileNameWithoutExtension($path) -replace '-\d[\d.]*(-.*)?$','')
}

if (Test-Path "$mlkitDir\classpath.txt") {
  # Everything already on the classpath, by artifact name, including the jars added
  # explicitly rather than through the group scan.
  foreach ($existing in ($libJars + @($STDLIB))) {
    if (-not $existing) { continue }
    $n = Artifact-NameOf $existing
    [void]$haveArtifacts.Add($n)
    [void]$haveArtifacts.Add(($n -replace '-(jvm|android)$',''))
  }
  # The Kotlin runtime ships under several artifact names that all carry the same
  # classes; ML Kit's closure drags in an old one.
  foreach ($n in @("kotlin-stdlib","kotlin-stdlib-common","kotlin-stdlib-jdk7","kotlin-stdlib-jdk8")) {
    [void]$haveArtifacts.Add($n)
  }

  $skipped = 0
  foreach ($j in (Get-Content "$mlkitDir\classpath.txt" | Where-Object { $_ -and (Test-Path $_) })) {
    $name = Artifact-NameOf $j
    if ($haveArtifacts.Contains($name) -or $haveArtifacts.Contains(($name -replace '-(jvm|android)$',''))) {
      $skipped++
      continue
    }
    [void]$haveArtifacts.Add($name)
    $libJars.Add($j)
  }
  if ($skipped -gt 0) { Write-Host "mlkit: skipped $skipped artifact(s) already provided by the cache" }
  foreach ($d in Get-ChildItem $mlkitDir -Directory -Filter "x_*") {
    $r = Join-Path $d.FullName "res"
    if ((Test-Path $r) -and (Get-ChildItem $r -Recurse -File -EA SilentlyContinue).Count -gt 0) {
      $resDirs.Add($r)
    }
    # The recognition model lives in assets and must be packaged, or the recognizer
    # fails at runtime with a missing-model error rather than at build time.
    $jn = Join-Path $d.FullName "jni"
    if (Test-Path $jn) { $jniDirs.Add($jn) }
    $a = Join-Path $d.FullName "assets"
    if ((Test-Path $a) -and (Get-ChildItem $a -Recurse -File -EA SilentlyContinue).Count -gt 0) {
      $libAssetDirs.Add($a)
    }
  }
  Write-Host "mlkit: jars added"
} else {
  Write-Host "mlkit: NOT FETCHED - run scripts\fetch-mlkit.ps1 first (OCR will not compile)"
}

Write-Host "library jars: $($libJars.Count)   resource dirs: $($resDirs.Count)"

# --- 2. resources -----------------------------------------------------------
Write-Host "=== compiling resources ==="
& "$BT\aapt2.exe" compile --dir "$SRC\res" -o "$WORK\res\app.zip"
if ($LASTEXITCODE -ne 0) { Write-Host "aapt2 compile (app) FAILED"; exit 1 }

$resZips = @("$WORK\res\app.zip")
$n = 0
foreach ($r in $resDirs) {
  $n++
  $out = "$WORK\res\lib$n.zip"
  & "$BT\aapt2.exe" compile --dir $r -o $out 2>$null
  if ($LASTEXITCODE -eq 0 -and (Test-Path $out)) { $resZips += $out }
}
Write-Host "resource sets: $($resZips.Count)"

# --- 2. manifest ------------------------------------------------------------
# Collect the components libraries contribute, rather than hand-picking them.
# Hand-picking is what let ML Kit's provider and services go missing, and it does
# not scale past the first dependency someone adds.
#
# Components with the same tag and android:name appear in several libraries (three
# separate aars each declare MlKitComponentDiscoveryService); their meta-data is
# unioned into one element, which is what the real manifest merger does.
$BANNED_PERMISSIONS = @(
  "android.permission.INTERNET",
  "android.permission.ACCESS_NETWORK_STATE",
  "android.permission.RECORD_AUDIO"
)
$componentsByKey = [ordered]@{}
$rejectedPermissions = @{}

$manifestDirs = @()
$manifestDirs += Get-ChildItem $UNPACK -Directory -EA SilentlyContinue
$manifestDirs += Get-ChildItem (Join-Path $ROOT "build\mlkit-libs") -Directory -Filter "x_*" -EA SilentlyContinue

foreach ($d in $manifestDirs) {
  $mf = Join-Path $d.FullName "AndroidManifest.xml"
  if (-not (Test-Path $mf)) { continue }
  $raw = (Get-Content $mf -Raw).Replace('${applicationId}', $APP_ID)
  try { $doc = [xml]$raw } catch { continue }

  foreach ($p in @($doc.manifest.'uses-permission')) {
    if ($p -and $p.name -and ($BANNED_PERMISSIONS -contains $p.name)) {
      if (-not $rejectedPermissions[$p.name]) { $rejectedPermissions[$p.name] = @() }
      $rejectedPermissions[$p.name] += $d.Name
    }
  }

  $app = $doc.manifest.application
  if (-not $app) { continue }
  foreach ($child in @($app.ChildNodes)) {
    if ($child.NodeType -ne "Element") { continue }
    if ($child.LocalName -notin @("provider","service","receiver","activity","meta-data","uses-library")) { continue }
    $name = $child.GetAttribute("android:name")
    if (-not $name) { continue }
    # Compose's tooling PreviewActivity comes from ui-tooling, which is a debug-only
    # dependency for IDE previews. It has no business in an installable APK.
    if ($name -like "androidx.compose.ui.tooling.*") { continue }
    $key = "$($child.LocalName)|$name"
    if ($componentsByKey.Contains($key)) {
      # Same component from another library: union its meta-data children.
      $existing = $componentsByKey[$key]
      foreach ($meta in @($child.ChildNodes)) {
        if ($meta.NodeType -ne "Element") { continue }
        $metaName = $meta.GetAttribute("android:name")
        $already = @($existing.ChildNodes) | Where-Object {
          $_.NodeType -eq "Element" -and $_.GetAttribute("android:name") -eq $metaName
        }
        if (-not $already) {
          [void]$existing.AppendChild($existing.OwnerDocument.ImportNode($meta, $true))
        }
      }
    } else {
      $holder = New-Object System.Xml.XmlDocument
      [void]$holder.AppendChild($holder.ImportNode($child, $true))
      # tools: attributes are instructions to the manifest merger, consumed at build
      # time. The real merger strips them; leaving them in a shipped binary manifest
      # is meaningless at best.
      $stripTools = {
        param($node)
        foreach ($attr in @($node.Attributes)) {
          if ($attr.Prefix -eq "tools" -or $attr.Name -like "xmlns:tools") {
            [void]$node.Attributes.Remove($attr)
          }
        }
        foreach ($kid in @($node.ChildNodes)) {
          if ($kid.NodeType -eq "Element") { & $stripTools $kid }
        }
      }
      & $stripTools $holder.DocumentElement
      $componentsByKey[$key] = $holder.DocumentElement
    }
  }
}

# A ContentProvider authority must be unique across the device, so anything a
# library left templated has to be made app-specific.
$LIBRARY_COMPONENTS = ($componentsByKey.Values | ForEach-Object {
  "        " + $_.OuterXml
}) -join "`r`n"

Write-Host "manifest: merged $($componentsByKey.Count) library component(s)"
if ($rejectedPermissions.Count -gt 0) {
  Write-Host ""
  Write-Host "  !! REFUSED to merge network permissions (spec IV.1 still holds):"
  $rejectedPermissions.GetEnumerator() | ForEach-Object {
    Write-Host "     $($_.Key)  requested by $($_.Value -join ', ')"
  }
  Write-Host "     A real Gradle build WILL fail verifyNoNetworkPermission on these"
  Write-Host "     unless the app manifest strips them with tools:node=`"remove`"."
  Write-Host ""
}
# The app manifest with ${applicationId} resolved and the two library
# contributions merged in by hand.
$manifest = @"
<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android"
    package="$APP_ID"
    android:versionCode="1"
    android:versionName="0.1.0-alpha">

    <uses-sdk android:minSdkVersion="28" android:targetSdkVersion="34" />

    <!-- Spec IV.1: no INTERNET, no ACCESS_NETWORK_STATE, no RECORD_AUDIO. Every
         library manifest was read to confirm none of them contributes one. -->
    <uses-permission android:name="android.permission.CAMERA" />
    <uses-permission android:name="android.permission.POST_NOTIFICATIONS" />
    <uses-permission android:name="android.permission.FOREGROUND_SERVICE" />
    <uses-permission android:name="android.permission.FOREGROUND_SERVICE_DATA_SYNC" />

    <!-- From androidx.core, for non-exported runtime receivers on Android 14. -->
    <permission
        android:name="$APP_ID.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"
        android:protectionLevel="signature" />
    <uses-permission android:name="$APP_ID.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION" />

    <uses-feature android:name="android.hardware.camera.any" android:required="false" />

    <!--
      extractNativeLibs is set explicitly on the application below. This APK is
      assembled by hand, so the .so files are stored with ordinary compression
      rather than the uncompressed, page-aligned layout AGP produces; asking the
      system to extract them at install time avoids "Failed to extract native
      libraries".
    -->

    <application
        android:name="com.draftbench.DraftbenchApplication"
        android:allowBackup="false"
        android:largeHeap="true"
        android:hardwareAccelerated="true"
        android:dataExtractionRules="@xml/data_extraction_rules"
        android:icon="@mipmap/ic_launcher"
        android:label="@string/app_name"
        android:roundIcon="@mipmap/ic_launcher"
        android:supportsRtl="true"
        android:debuggable="true"
        android:extractNativeLibs="true"
        android:theme="@style/Theme.Draftbench.Splash">

        <activity
            android:name="com.draftbench.MainActivity"
            android:exported="true"
            android:configChanges="orientation|screenSize|screenLayout|keyboardHidden|uiMode"
            android:theme="@style/Theme.Draftbench.Splash"
            android:windowSoftInputMode="adjustResize">
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LAUNCHER" />
            </intent-filter>
        </activity>

        <provider
            android:name="androidx.core.content.FileProvider"
            android:authorities="$APP_ID.files"
            android:exported="false"
            android:grantUriPermissions="true">
            <meta-data
                android:name="android.support.FILE_PROVIDER_PATHS"
                android:resource="@xml/file_paths" />
        </provider>

$LIBRARY_COMPONENTS
    </application>
</manifest>
"@
[System.IO.File]::WriteAllText("$WORK\AndroidManifest.xml", $manifest, (New-Object System.Text.UTF8Encoding($false)))

Write-Host "=== linking resources ==="
$linkArgs = @("link","-o","$WORK\base.apk","-I",$ANDROID,
  "--manifest","$WORK\AndroidManifest.xml",
  "--java","$WORK\gen","--custom-package","com.draftbench",
  "--min-sdk-version","28","--target-sdk-version","34",
  "--auto-add-overlay")
# Assets are merged into one directory here but packaged by hand further down,
# NOT passed to aapt2 with -A. On Windows aapt2 writes asset zip entries using the
# native separator, producing names like "assets/models\latin\model.fb". Android's
# AssetManager looks up with forward slashes, so the model is present in the APK
# and still not findable at runtime. AGP never hits this because it packages assets
# itself rather than through aapt2.
$assetsDir = Join-Path $WORK "assets"
New-Item -ItemType Directory -Force -Path $assetsDir | Out-Null
$appAssets = Join-Path $SRC "assets"
if (Test-Path $appAssets) { Copy-Item "$appAssets\*" $assetsDir -Recurse -Force -EA SilentlyContinue }
foreach ($a in $libAssetDirs) { Copy-Item "$a\*" $assetsDir -Recurse -Force -EA SilentlyContinue }
foreach ($z in $resZips) { $linkArgs += @("-R", $z) }
& "$BT\aapt2.exe" @linkArgs
if ($LASTEXITCODE -ne 0) { Write-Host "aapt2 link FAILED"; exit 1 }

# --- 3. R class -------------------------------------------------------------
Write-Host "=== compiling R ==="
$rFiles = @(Get-ChildItem "$WORK\gen" -Recurse -Filter "R.java" | Select-Object -ExpandProperty FullName)
& $JAVAC -nowarn -source 17 -target 17 -bootclasspath $ANDROID -d "$WORK\classes" @rFiles 2>$null
if ($LASTEXITCODE -ne 0) {
  & $JAVAC -nowarn -d "$WORK\classes" @rFiles
  if ($LASTEXITCODE -ne 0) { Write-Host "javac R FAILED"; exit 1 }
}

# --- 4. Kotlin --------------------------------------------------------------
$COMPILER = J "org.jetbrains.kotlin\kotlin-compiler-embeddable\2.0.21"
$COROUT   = J "org.jetbrains.kotlinx\kotlinx-coroutines-core-jvm\1.9.0"
$SCRIPTRT = J "org.jetbrains.kotlin\kotlin-script-runtime"
$DAEMON   = J "org.jetbrains.kotlin\kotlin-daemon-embeddable"
$TROVE    = J "org.jetbrains.intellij.deps\trove4j\1.0.20200330"
$ANNOT    = J "org.jetbrains\annotations\23.0.0"
$PLUGIN   = J "org.jetbrains.kotlin\kotlin-compose-compiler-plugin-embeddable\2.0.21"
$RUNCP = ($COMPILER,$STDLIB,$COROUT,$SCRIPTRT,$DAEMON,$TROVE,$ANNOT) -join ';'

# Coroutines already came from the group scan above; adding it again here would
# put two versions on the dex classpath.
$libJars.Add($STDLIB)
$allJars = $libJars | Select-Object -Unique

$KCP = (($allJars + @($ANDROID, "$WORK\classes")) -join ';')
$sources = @(Get-ChildItem "$SRC\java" -Recurse -Filter *.kt | Select-Object -ExpandProperty FullName)
$argFile = "$WORK\ksources.txt"
[System.IO.File]::WriteAllLines($argFile,
  ($sources | ForEach-Object { '"' + ($_ -replace '\\','/') + '"' }),
  (New-Object System.Text.UTF8Encoding($false)))

Write-Host "=== compiling kotlin ($($sources.Count) files) ==="
& $JAVA -Xmx3g -cp $RUNCP org.jetbrains.kotlin.cli.jvm.K2JVMCompiler `
  -no-stdlib -nowarn -jvm-target 17 -Xplugin="$PLUGIN" `
  -classpath $KCP -d "$WORK\classes" "@$argFile"
if ($LASTEXITCODE -ne 0) { Write-Host "kotlinc FAILED"; exit 1 }

# --- 5. dex -----------------------------------------------------------------
Write-Host "=== dexing ==="
# d8 takes jars and class files, not a directory of classes, so the compiled app
# output is packed first.
Add-Type -AssemblyName System.IO.Compression.FileSystem
$appJar = "$WORK\app-classes.jar"
if (Test-Path $appJar) { Remove-Item $appJar -Force }
[System.IO.Compression.ZipFile]::CreateFromDirectory("$WORK\classes", $appJar)

$d8Args = @("--min-api","28","--output","$WORK\dex","--lib",$ANDROID,$appJar)
foreach ($j in $allJars) {
  if ((Test-Path $j) -and ([System.IO.Path]::GetExtension($j) -eq ".jar")) { $d8Args += $j }
}
$d8ArgFile = "$WORK\d8args.txt"
[System.IO.File]::WriteAllLines($d8ArgFile, $d8Args, (New-Object System.Text.UTF8Encoding($false)))
& "$BT\d8.bat" "@$d8ArgFile"
if ($LASTEXITCODE -ne 0) { Write-Host "d8 FAILED"; exit 1 }

# --- 6. package, align, sign ------------------------------------------------
Write-Host "=== packaging ==="
Copy-Item "$WORK\base.apk" "$WORK\unsigned.apk" -Force
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [System.IO.Compression.ZipFile]::Open("$WORK\unsigned.apk", "Update")
foreach ($dexFile in Get-ChildItem "$WORK\dex" -Filter "*.dex") {
  [System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip, $dexFile.FullName, $dexFile.Name) | Out-Null
}
# Native libraries. ML Kit's bundled recogniser is 39 MB of .so across four ABIs;
# without them OCR dies with UnsatisfiedLinkError the moment it is used.
#
# Only arm64-v8a is packaged. Spec VII.5.2 trap #4 is explicit about never shipping
# a fat universal APK, and the target device is arm64. That does mean this build
# will not run on a 32-bit device — acceptable for a test build, not for release.
$ABI = "arm64-v8a"
$nativeCount = 0
foreach ($jni in $jniDirs) {
  $abiDir = Join-Path $jni $ABI
  if (-not (Test-Path $abiDir)) { continue }
  foreach ($so in Get-ChildItem $abiDir -File -Filter "*.so") {
    [System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile(
      $zip, $so.FullName, "lib/$ABI/$($so.Name)") | Out-Null
    $nativeCount++
  }
}
Write-Host "packaged $nativeCount native library file(s) for $ABI"

# Asset entry names are built explicitly with forward slashes — see the note by the
# link step for why aapt2 could not be trusted with these on Windows.
$assetCount = 0
if (Test-Path $assetsDir) {
  $prefixLength = $assetsDir.Length + 1
  foreach ($file in Get-ChildItem $assetsDir -Recurse -File) {
    $relative = $file.FullName.Substring($prefixLength).Replace('\', '/')
    [System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile(
      $zip, $file.FullName, "assets/$relative") | Out-Null
    $assetCount++
  }
}
$zip.Dispose()
Write-Host "packaged $assetCount asset file(s)"

& "$BT\zipalign.exe" -p -f 4 "$WORK\unsigned.apk" "$WORK\aligned.apk"
if ($LASTEXITCODE -ne 0) { Write-Host "zipalign FAILED"; exit 1 }

$OUT = Join-Path $ROOT "app\build\outputs\apk\manual\draftbench-manual-debug.apk"
New-Item -ItemType Directory -Force -Path (Split-Path $OUT) | Out-Null
& "$BT\apksigner.bat" sign `
  --ks "$env:USERPROFILE\.android\debug.keystore" `
  --ks-pass pass:android --key-pass pass:android --ks-key-alias androiddebugkey `
  --out $OUT "$WORK\aligned.apk"
if ($LASTEXITCODE -ne 0) { Write-Host "apksigner FAILED"; exit 1 }

Write-Host ""
Write-Host "APK: $OUT"
Write-Host ("size: {0:N1} MB" -f ((Get-Item $OUT).Length / 1MB))
