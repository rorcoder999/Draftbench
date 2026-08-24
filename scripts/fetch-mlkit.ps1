# Resolves and downloads the ML Kit text-recognition closure into build/mlkit-libs.
#
# Needed only because Gradle cannot run on this machine (see HANDOFF). A normal
# build resolves these from the coordinates in app/build.gradle.kts; this script
# exists so the manual APK pipeline has the same jars to compile and dex against.
#
# It is a deliberately small resolver: nearest-wins on version, no BOM handling,
# no profiles. That is enough for a closure this shallow, and anything it gets
# wrong shows up immediately as a missing class at compile time.

$ErrorActionPreference = "Continue"

$ROOT = Split-Path -Parent $PSScriptRoot
$OUT  = Join-Path $ROOT "build\mlkit-libs"
New-Item -ItemType Directory -Force -Path $OUT | Out-Null

$repos = @(
  "https://dl.google.com/dl/android/maven2",
  "https://repo1.maven.org/maven2"
)

$roots = @(
  "com.google.mlkit:text-recognition:16.0.1"
)

$seen = @{}
$queue = New-Object System.Collections.Generic.Queue[string]
$roots | ForEach-Object { $queue.Enqueue($_) }

function Try-Download([string]$path, [string]$dest) {
  foreach ($repo in $repos) {
    try {
      Invoke-WebRequest -Uri "$repo/$path" -OutFile $dest -UseBasicParsing -TimeoutSec 40
      if ((Get-Item $dest).Length -gt 0) { return $true }
    } catch { }
  }
  return $false
}

$artifacts = New-Object System.Collections.Generic.List[object]

while ($queue.Count -gt 0) {
  $coord = $queue.Dequeue()
  $parts = $coord.Split(':')
  if ($parts.Count -lt 3) { continue }
  $g = $parts[0]; $a = $parts[1]; $v = $parts[2]
  $key = "$g`:$a"
  # Nearest-wins: the first version reached for an artifact is the one kept.
  if ($seen.ContainsKey($key)) { continue }
  $seen[$key] = $v

  $gp = $g.Replace('.', '/')
  $pomPath = "$gp/$a/$v/$a-$v.pom"
  $pomFile = Join-Path $OUT "$a-$v.pom"
  if (-not (Try-Download $pomPath $pomFile)) {
    Write-Host "  no pom: $coord"
    continue
  }

  [xml]$pom = Get-Content $pomFile -Raw
  $packaging = $pom.project.packaging
  if (-not $packaging) { $packaging = "jar" }
  $artifacts.Add([pscustomobject]@{ g = $g; a = $a; v = $v; packaging = $packaging })

  foreach ($d in @($pom.project.dependencies.dependency)) {
    if (-not $d -or -not $d.groupId) { continue }
    $scope = if ($d.scope) { $d.scope } else { "compile" }
    if ($scope -ne "compile" -and $scope -ne "runtime") { continue }
    if ($d.optional -eq "true") { continue }
    if (-not $d.version) { continue }
    $queue.Enqueue("$($d.groupId):$($d.artifactId):$($d.version)")
  }
}

Write-Host "resolved $($artifacts.Count) artifacts"

$jars = New-Object System.Collections.Generic.List[string]
foreach ($art in $artifacts) {
  $gp = $art.g.Replace('.', '/')
  $ext = if ($art.packaging -eq "aar") { "aar" } else { "jar" }
  $file = Join-Path $OUT "$($art.a)-$($art.v).$ext"
  if (-not (Test-Path $file)) {
    if (-not (Try-Download "$gp/$($art.a)/$($art.v)/$($art.a)-$($art.v).$ext" $file)) {
      # Some poms are pure dependency aggregators with no binary of their own.
      Write-Host "  no binary: $($art.g):$($art.a):$($art.v) ($ext)"
      continue
    }
  }
  if ($ext -eq "aar") {
    $dir = Join-Path $OUT "x_$($art.a)"
    if (-not (Test-Path "$dir\classes.jar")) {
      New-Item -ItemType Directory -Force -Path $dir | Out-Null
      Copy-Item $file "$dir\a.zip" -Force
      try { Expand-Archive "$dir\a.zip" -DestinationPath $dir -Force } catch {}
      Remove-Item "$dir\a.zip" -Force -EA SilentlyContinue
    }
    if (Test-Path "$dir\classes.jar") { $jars.Add("$dir\classes.jar") }
  } else {
    $jars.Add($file)
  }
}

$total = ($jars | ForEach-Object { (Get-Item $_).Length } | Measure-Object -Sum).Sum
Write-Host "jars: $($jars.Count)   total: $([math]::Round($total/1MB,1)) MB"
$jars | Out-File (Join-Path $OUT "classpath.txt") -Encoding utf8
Write-Host "classpath written to $OUT\classpath.txt"
