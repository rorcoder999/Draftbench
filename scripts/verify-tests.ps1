# Compiles Draftbench's pure-JVM engines and their unit tests with kotlinc directly,
# then runs them under JUnit.
#
# This exists because Gradle's daemon cannot start in the development environment
# ("Unable to establish loopback connection"), which would otherwise leave the tests
# unrunnable. The Kotlin compiler itself runs fine in-process, and every jar needed is
# already in the Gradle dependency cache.
#
# This is NOT a substitute for `.\gradlew.bat :app:testDebugUnitTest` — it runs no CI
# gates and resolves dependency versions as "highest in the cache". It is a fast check
# that the engines and their tests still compile and pass.

$ErrorActionPreference = "Continue"

$ROOT  = Split-Path -Parent $PSScriptRoot
$WORK  = Join-Path $ROOT "build\kotlinc-verify"
$G     = "$env:USERPROFILE\.gradle\caches\modules-2\files-2.1"
$SRC   = Join-Path $ROOT "app\src"
$JAVA  = Join-Path $env:JAVA_HOME "bin\java.exe"
if (-not (Test-Path $JAVA)) { $JAVA = "C:\Program Files\Android\Android Studio\jbr\bin\java.exe" }
if (-not (Test-Path $JAVA)) { Write-Host "No JDK found. Set JAVA_HOME."; exit 1 }

New-Item -ItemType Directory -Force -Path "$WORK\lib","$WORK\out","$WORK\tout" | Out-Null

function J($p) {
  (Get-ChildItem -Path "$G\$p" -Recurse -Filter "*.jar" -EA SilentlyContinue |
    Where-Object { $_.Name -notmatch 'sources|javadoc' } | Select-Object -First 1).FullName
}

# PDFBox ships as an .aar; PdfDiff needs it on the compile classpath.
$pdfboxAar = (Get-ChildItem -Path "$G\com.tom-roush\pdfbox-android" -Recurse -Filter "*.aar" -EA SilentlyContinue |
  Select-Object -First 1).FullName
$PDFBOX = "$WORK\lib\pdfbox\classes.jar"
if ($pdfboxAar -and -not (Test-Path $PDFBOX)) {
  New-Item -ItemType Directory -Force -Path "$WORK\lib\pdfbox" | Out-Null
  Copy-Item $pdfboxAar "$WORK\lib\pdfbox.zip" -Force
  Expand-Archive "$WORK\lib\pdfbox.zip" -DestinationPath "$WORK\lib\pdfbox" -Force
}

$COMPILER = J "org.jetbrains.kotlin\kotlin-compiler-embeddable\2.0.21"
$STDLIB   = J "org.jetbrains.kotlin\kotlin-stdlib\2.0.21"
$COROUT   = J "org.jetbrains.kotlinx\kotlinx-coroutines-core-jvm\1.8.0"
$SCRIPTRT = J "org.jetbrains.kotlin\kotlin-script-runtime"
$DAEMON   = J "org.jetbrains.kotlin\kotlin-daemon-embeddable"
$TROVE    = J "org.jetbrains.intellij.deps\trove4j\1.0.20200330"
$ANNOT    = J "org.jetbrains\annotations\23.0.0"
$JUNIT    = J "junit\junit\4.13.2"
$HAMCREST = J "org.hamcrest\hamcrest-core\1.3"
$ANDROID  = "$env:LOCALAPPDATA\Android\Sdk\platforms\android-34\android.jar"

if (-not $COMPILER) { Write-Host "kotlin-compiler-embeddable 2.0.21 not in the Gradle cache. Run a Gradle build once first."; exit 1 }
if (-not $JUNIT)    { Write-Host "junit 4.13.2 not in the Gradle cache. Run a Gradle build once first."; exit 1 }

# The compiler's own runtime needs stdlib, coroutines, trove and the annotations it emits.
$RUNCP  = ($COMPILER,$STDLIB,$COROUT,$SCRIPTRT,$DAEMON,$TROVE,$ANNOT) -join ';'
$MAINCP = ($STDLIB,$COROUT,$ANDROID,$PDFBOX) -join ';'

$mainSrc = @(
  "$SRC\main\java\com\draftbench\tools\texttopdf\TextSource.kt",
  "$SRC\main\java\com\draftbench\tools\office\OpcPackage.kt",
  "$SRC\main\java\com\draftbench\tools\rename\RenameEngine.kt",
  "$SRC\main\java\com\draftbench\tools\text\TextCheckEngine.kt",
  "$SRC\main\java\com\draftbench\tools\pdf\PdfDiff.kt",
  "$SRC\main\java\com\draftbench\tools\ToolRegistry.kt",
  "$SRC\main\java\com\draftbench\data\Handoff.kt"
)

Write-Host "=== compiling engines ==="
& $JAVA -Xmx2g -cp $RUNCP org.jetbrains.kotlin.cli.jvm.K2JVMCompiler `
  -no-stdlib -nowarn -jvm-target 17 -classpath $MAINCP -d "$WORK\out" @mainSrc
if ($LASTEXITCODE -ne 0) { Write-Host "ENGINE COMPILE FAILED"; exit 1 }

$testSrc = @(Get-ChildItem "$SRC\test" -Recurse -Filter *.kt | Select-Object -ExpandProperty FullName)
$TESTCP = ($MAINCP, "$WORK\out", $JUNIT, $HAMCREST) -join ';'

Write-Host "=== compiling tests ==="
& $JAVA -Xmx2g -cp $RUNCP org.jetbrains.kotlin.cli.jvm.K2JVMCompiler `
  -no-stdlib -nowarn -jvm-target 17 -classpath $TESTCP -d "$WORK\tout" @testSrc
if ($LASTEXITCODE -ne 0) { Write-Host "TEST COMPILE FAILED"; exit 1 }

Write-Host "=== running tests ==="
& $JAVA -cp (($TESTCP, "$WORK\tout") -join ';') org.junit.runner.JUnitCore `
  com.draftbench.tools.texttopdf.TextSourceTest `
  com.draftbench.tools.rename.RenameEngineTest `
  com.draftbench.tools.text.TextCheckEngineTest `
  com.draftbench.tools.pdf.PdfDiffTest `
  com.draftbench.tools.ToolRegistryTest `
  com.draftbench.data.HandoffTest
exit $LASTEXITCODE
