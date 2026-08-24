# Installs the manual debug APK on a connected device and, when the install is
# refused, reports the reason instead of the useless "App not installed".
#
# WHY THIS EXISTS: tapping the APK in a file manager on MIUI reports failure with
# no code. adb prints the actual INSTALL_FAILED_* reason, which is the only thing
# that distinguishes "the APK is broken" from "the phone refused it". The APK has
# been verified sound (v1+v2+v3 signatures, zipalign, uncompressed resources.arsc),
# so the interesting failures are all device-side.

param(
  [string]$Apk = "",
  [switch]$KeepData   # -KeepData reinstalls over the existing app instead of removing it first
)

$ErrorActionPreference = "Continue"

$ROOT = Split-Path -Parent $PSScriptRoot
$ADB  = Join-Path $env:LOCALAPPDATA "Android\Sdk\platform-tools\adb.exe"
$APP  = "com.draftbench.debug"

if ($Apk -eq "") { $Apk = Join-Path $ROOT "app\build\outputs\apk\manual\draftbench-manual-debug.apk" }

foreach ($p in @($ADB, $Apk)) {
  if (-not (Test-Path $p)) { Write-Host "MISSING: $p"; exit 1 }
}

Write-Host ("APK: {0} ({1:N1} MB)" -f $Apk, ((Get-Item $Apk).Length / 1MB))

$devices = (& $ADB devices) | Select-Object -Skip 1 |
             ForEach-Object { $_.Trim() } | Where-Object { $_ -ne "" }
# "device" as the state, not "unauthorized", "offline" or "recovery". Trimmed
# first because a stray carriage return would defeat the end anchor.
$ready   = @($devices | Where-Object { $_ -match "\sdevice$" })

if (-not $ready) {
  Write-Host ""
  Write-Host "No device is ready for install."
  if ($devices) { Write-Host "adb sees:"; $devices | ForEach-Object { Write-Host "  $_" } }
  Write-Host @"

On the Redmi Note 10 Pro, all of these have to be on before adb can install:
  Settings > About phone > tap MIUI version 7 times      (unlocks Developer options)
  Settings > Additional settings > Developer options:
    USB debugging                 ON
    Install via USB               ON   (Xiaomi may require a Mi account and a SIM)
    USB debugging (Security settings)  ON
  Plug in with a cable that carries data, set USB mode to File transfer (MTP),
  then accept the "Allow USB debugging?" prompt on the phone screen.

If the phone shows as 'unauthorized', the prompt was missed or declined:
  adb kill-server ; adb devices     and watch the phone.
"@
  exit 1
}

if ($ready.Count -gt 1) {
  Write-Host "more than one device is connected; using the first:"
  $ready | ForEach-Object { Write-Host "  $_" }
}
$serial = ($ready[0] -split "\s+")[0]
Write-Host "device: $serial"

# The device's own ABI decides whether this APK can install at all: the build
# packages arm64-v8a only, so a 32-bit or x86 device is refused outright.
$abi = (& $ADB -s $serial shell getprop ro.product.cpu.abi).Trim()
$sdk = (& $ADB -s $serial shell getprop ro.build.version.sdk).Trim()
Write-Host "device abi: $abi   android sdk: $sdk"
if ($abi -ne "arm64-v8a") {
  Write-Host "  !! This APK ships lib/arm64-v8a only and will be refused with"
  Write-Host "     INSTALL_FAILED_NO_MATCHING_ABIS. Rebuild for $abi."
}
if ([int]$sdk -lt 28) {
  Write-Host "  !! minSdk is 28; this device is SDK $sdk and will be refused."
}

# An existing copy signed by a different key is the most common silent refusal.
$installed = (& $ADB -s $serial shell "pm path $APP 2>/dev/null") | Out-String
if ($installed -match "package:") {
  Write-Host "already installed: $installed"
  if (-not $KeepData) {
    Write-Host "removing the existing copy first (pass -KeepData to reinstall over it)"
    & $ADB -s $serial uninstall $APP | Out-Null
  }
}

Write-Host ""
Write-Host "installing..."
# adb prints INSTALL_FAILED_* on stdout, so no stderr redirection is needed --
# and in PowerShell 5.1 redirecting a native command's stderr would wrap every
# line in an ErrorRecord and bury the code this script exists to read.
$out = (& $ADB -s $serial install -r -d $Apk) | Out-String
Write-Host $out

if ($out -match "Success") {
  Write-Host "installed. launching..."
  & $ADB -s $serial shell monkey -p $APP -c android.intent.category.LAUNCHER 1 | Out-Null
  Write-Host ""
  Write-Host "Watch for a crash on first frame with:"
  Write-Host "  adb logcat --pid=`$(adb shell pidof -s $APP)"
  exit 0
}

Write-Host "install FAILED. What the code means:"
switch -Regex ($out) {
  "NO_MATCHING_ABIS"        { Write-Host "  The APK has no native code for this device's CPU. Rebuild for $abi." }
  "UPDATE_INCOMPATIBLE|DUPLICATE_PERMISSION|INCONSISTENT_CERTIFICATES" {
                              Write-Host "  A copy signed with a different key is installed. Uninstall it for every"
                              Write-Host "  user on the phone: adb uninstall --user 0 $APP, then Settings > Apps." }
  "INSUFFICIENT_STORAGE"    { Write-Host "  Not enough free space. The APK needs ~120 MB once extracted." }
  "USER_RESTRICTED"         { Write-Host "  MIUI refused it. Turn on Developer options > Install via USB, and turn OFF" 
                              Write-Host "  MIUI optimization in Developer options, then retry." }
  "VERIFICATION_FAILURE|VERIFICATION_TIMEOUT" {
                              Write-Host "  Play Protect / MIUI scanning blocked it. Settings > Google > Play Protect >"
                              Write-Host "  turn off 'Scan apps with Play Protect', then retry." }
  "INVALID_APK|PARSE_FAILED" { Write-Host "  The package itself was rejected. Re-run scripts\build-apk.ps1 and check the log." }
  "TEST_ONLY"               { Write-Host "  Built as test-only. Install with: adb install -t -r $Apk" }
  default                   { Write-Host "  Unrecognised. Paste the block above; the exact code is what identifies it." }
}
exit 1
