# Type-checks every Kotlin file in app/src/main with the Compose compiler plugin,
# using jars from the Gradle dependency cache.
#
# Why: the development environment cannot start Gradle's daemon ("Unable to establish
# loopback connection"), and the last real build broke on a Compose type error that
# would have been caught here in seconds.
#
# What this does NOT do, so a green run is not mistaken for a green build:
#   - no aapt (the single R.drawable reference is stubbed below)
#   - no manifest merge, no dexing, no packaging
#   - none of the spec IV.3 CI gates
#   - dependency versions are "highest in the cache", not the declared ones
# It proves the Kotlin type-checks. Confirm a release with the real build.

$ErrorActionPreference = "Continue"

$ROOT = Split-Path -Parent $PSScriptRoot
$WORK = Join-Path $ROOT "build\kotlinc-verify"
$G    = "$env:USERPROFILE\.gradle\caches\modules-2\files-2.1"
$SRC  = Join-Path $ROOT "app\src\main\java"
$LIB  = Join-Path $WORK "applib"
$JAVA = Join-Path $env:JAVA_HOME "bin\java.exe"
if (-not (Test-Path $JAVA)) { $JAVA = "C:\Program Files\Android\Android Studio\jbr\bin\java.exe" }
if (-not (Test-Path $JAVA)) { Write-Host "No JDK found. Set JAVA_HOME."; exit 1 }

New-Item -ItemType Directory -Force -Path $LIB | Out-Null

# Only the groups the app depends on. Anything else in the cache belongs to another
# project and would just add version noise.
$groups = @(
  "androidx.compose.runtime","androidx.compose.ui","androidx.compose.foundation",
  "androidx.compose.material3","androidx.compose.material","androidx.compose.animation",
  "androidx.core","androidx.activity","androidx.lifecycle","androidx.navigation",
  "androidx.documentfile","androidx.annotation","androidx.collection","androidx.savedstate",
  "androidx.emoji2","androidx.autofill","androidx.customview","androidx.versionedparcelable",
  "androidx.arch.core","androidx.profileinstaller","androidx.startup","androidx.tracing",
  "androidx.concurrent","androidx.interpolator","androidx.loader","androidx.window",
  "androidx.graphics","androidx.compose","androidx.navigationevent","androidx.resourceinspection",
  "androidx.exifinterface","androidx.print","androidx.vectordrawable","androidx.appcompat",
  "com.google.zxing","com.tom-roush","org.bouncycastle","org.jetbrains.kotlinx"
)

# Pin the libraries whose API surface the app actually depends on to the versions
# the build declares, otherwise a newer copy sitting in the cache silently widens
# the API and this script reports a green that Gradle will not reproduce. That is
# not hypothetical: it once accepted TextOverflow.MiddleEllipsis, which needs
# Compose 1.8, against a project on the 2024.10.01 BOM (Compose 1.7.x).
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
}

function Pick-Version([string]$artifactDir, [string]$group) {
  $vs = Get-ChildItem $artifactDir -Directory -EA SilentlyContinue
  if (-not $vs) { return $null }
  $pin = $pins[$group]
  if ($pin) {
    $matching = $vs | Where-Object { $_.Name.StartsWith($pin) }
    if ($matching) { $vs = $matching }
  }
  ($vs | Sort-Object { try { [version](($_.Name -replace '[^0-9.].*$','').TrimEnd('.')) } catch { [version]"0.0.0" } } |
    Select-Object -Last 1).FullName
}

$cp = New-Object System.Collections.Generic.List[string]
foreach ($grp in $groups) {
  $grpDir = Join-Path $G $grp
  if (-not (Test-Path $grpDir)) { continue }
  foreach ($art in Get-ChildItem $grpDir -Directory) {
    $verDir = Pick-Version $art.FullName $grp
    if (-not $verDir) { continue }
    $files = Get-ChildItem $verDir -Recurse -File -EA SilentlyContinue |
      Where-Object { $_.Extension -in @(".jar",".aar") -and $_.Name -notmatch 'sources|javadoc' }
    foreach ($f in $files) {
      if ($f.Extension -eq ".jar") { $cp.Add($f.FullName); continue }
      $dest = Join-Path $LIB ("{0}_{1}" -f $grp, $art.Name)
      if (-not (Test-Path "$dest\classes.jar")) {
        New-Item -ItemType Directory -Force -Path $dest | Out-Null
        Copy-Item $f.FullName "$dest\a.zip" -Force
        try { Expand-Archive "$dest\a.zip" -DestinationPath $dest -Force } catch {}
        Remove-Item "$dest\a.zip" -Force -EA SilentlyContinue
      }
      if (Test-Path "$dest\classes.jar") { $cp.Add("$dest\classes.jar") }
    }
  }
}

function J($p) {
  (Get-ChildItem -Path "$G\$p" -Recurse -Filter "*.jar" -EA SilentlyContinue |
    Where-Object { $_.Name -notmatch 'sources|javadoc' } | Select-Object -First 1).FullName
}
$COMPILER = J "org.jetbrains.kotlin\kotlin-compiler-embeddable\2.0.21"
$STDLIB   = J "org.jetbrains.kotlin\kotlin-stdlib\2.0.21"
$COROUT   = J "org.jetbrains.kotlinx\kotlinx-coroutines-core-jvm\1.8.0"
$SCRIPTRT = J "org.jetbrains.kotlin\kotlin-script-runtime"
$DAEMON   = J "org.jetbrains.kotlin\kotlin-daemon-embeddable"
$TROVE    = J "org.jetbrains.intellij.deps\trove4j\1.0.20200330"
$ANNOT    = J "org.jetbrains\annotations\23.0.0"
$PLUGIN   = J "org.jetbrains.kotlin\kotlin-compose-compiler-plugin-embeddable\2.0.21"
$ANDROID  = "$env:LOCALAPPDATA\Android\Sdk\platforms\android-34\android.jar"

if (-not $COMPILER -or -not $PLUGIN) {
  Write-Host "Kotlin 2.0.21 compiler or Compose plugin not in the Gradle cache. Run a Gradle build once first."
  exit 1
}

# ML Kit (feature 58), fetched by scripts\fetch-mlkit.ps1.
$mlkitCp = Join-Path $ROOT "build\mlkit-libs\classpath.txt"
if (Test-Path $mlkitCp) { Get-Content $mlkitCp | Where-Object { $_ -and (Test-Path $_) } | ForEach-Object { $cp.Add($_) } }
$cp.Add($STDLIB); $cp.Add($ANDROID)
$MAINCP = ($cp | Select-Object -Unique) -join ';'
$RUNCP  = ($COMPILER,$STDLIB,$COROUT,$SCRIPTRT,$DAEMON,$TROVE,$ANNOT) -join ';'
Write-Host "classpath entries: $($cp.Count)"

# Stand-in for the aapt-generated R. One drawable is referenced in the whole app;
# if that changes, this stub has to grow with it.
$stub = Join-Path $WORK "stub"
New-Item -ItemType Directory -Force -Path $stub | Out-Null
@'
package com.draftbench

/** Stand-in for the aapt-generated R, so sources type-check without running aapt. */
object R {
    object drawable {
        const val ic_draftbench_mark: Int = 0x7f080000
    }
}
'@ | Out-File "$stub\RStub.kt" -Encoding utf8

$sources = @(Get-ChildItem $SRC -Recurse -Filter *.kt | Select-Object -ExpandProperty FullName)
$sources += "$stub\RStub.kt"
Write-Host "source files: $($sources.Count)"

# No BOM: the compiler reads this as a raw arg list, and a BOM becomes part of the
# first path.
$argFile = Join-Path $WORK "args.txt"
$lines = $sources | ForEach-Object { '"' + ($_ -replace '\\','/') + '"' }
[System.IO.File]::WriteAllLines($argFile, $lines, (New-Object System.Text.UTF8Encoding($false)))

& $JAVA -Xmx3g -cp $RUNCP org.jetbrains.kotlin.cli.jvm.K2JVMCompiler `
  -no-stdlib -nowarn -jvm-target 17 -Xplugin="$PLUGIN" `
  -classpath $MAINCP -d "$WORK\appout" "@$argFile"
Write-Host "APP COMPILE EXIT=$LASTEXITCODE"
exit $LASTEXITCODE
