# Copies the built APKs to dist\ (ignored by Git) with stable names and prints their SHA-256.
$root = Split-Path $PSScriptRoot -Parent
New-Item -ItemType Directory -Force "$root\dist" | Out-Null
$map = @{
  "app\build\outputs\apk\debug\app-debug.apk"              = "personal-media-debug.apk"
  "app\build\outputs\apk\release\app-release-unsigned.apk" = "personal-media-release-unsigned.apk"
  "app\build\outputs\apk\release\app-release.apk"          = "personal-media-release.apk"
  "app\build\outputs\bundle\release\app-release.aab"      = "personal-media-release.aab"
}
foreach ($k in $map.Keys) {
  $src = Join-Path $root $k
  if (Test-Path $src) {
    Copy-Item $src (Join-Path "$root\dist" $map[$k]) -Force
    $h = (Get-FileHash $src -Algorithm SHA256).Hash
    "{0}  {1}  {2:N1} MB" -f $map[$k], $h, ((Get-Item $src).Length / 1MB)
  }
}
