# Collects the files for a GitHub release, so that installed copies of Rhythm offer the update.
# Build the release APK first. Then run:
#   powershell -ExecutionPolicy Bypass -File tools\prepare-update.ps1 -Notes "What changed"
param([string]$Notes = '')
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot
$apk = "$root\app\build\outputs\apk\release\app-release.apk"
if (-not (Test-Path $apk)) { throw 'Build the release APK first: gradlew assembleRelease' }
if (-not $env:ANDROID_HOME) { $env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk" }
$aapt = Get-ChildItem "$env:ANDROID_HOME\build-tools\*\aapt2.exe" | Sort-Object FullName | Select-Object -Last 1
$package = (& $aapt.FullName dump badging $apk | Select-Object -First 1)
if ($package -notmatch "name='com\.v3shn\.rhythm' versionCode='(\d+)' versionName='([\d.]+)'") { throw "Unexpected package: $package" }
$code = [int]$Matches[1]
$version = $Matches[2]

# This folder holds only files that this script makes.
$out = "$root\release"
New-Item -ItemType Directory -Force $out | Out-Null
Get-ChildItem $out -File | Where-Object { $_.Name -match '^(update\.json|Rhythm-[\d.]+-(Universal\.apk|source\.zip))$' } | Remove-Item

$name = "Rhythm-$version-Universal.apk"
Copy-Item $apk "$out\$name"
$file = Get-Item "$out\$name"
$info = [ordered]@{
    code = $code; name = $version; file = $name; size = $file.Length
    sha256 = (Get-FileHash $file.FullName -Algorithm SHA256).Hash.ToLower(); notes = $Notes
}
[IO.File]::WriteAllText("$out\update.json", ($info | ConvertTo-Json), (New-Object Text.UTF8Encoding $false))

# The GPL asks for the source of each version that is given out. Keys and local files stay out of it.
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [IO.Compression.ZipFile]::Open("$out\Rhythm-$version-source.zip", 'Create')
try {
    $parts = 'app\src', 'app\build.gradle.kts', 'app\proguard-rules.pro', 'gradle', 'docs', 'tools',
        'build.gradle.kts', 'settings.gradle.kts', 'gradle.properties', 'gradlew', 'gradlew.bat',
        'README.md', 'PROJECT_PROGRESS.md', 'LICENSE', '.gitignore'
    foreach ($part in $parts) {
        $path = Join-Path $root $part
        if (-not (Test-Path $path)) { continue }
        $files = if (Test-Path $path -PathType Container) { Get-ChildItem $path -Recurse -File -Force } else { Get-Item $path -Force }
        foreach ($f in $files) {
            $entry = $f.FullName.Substring($root.Length + 1).Replace('\', '/')
            if ($entry -match '(^|/)(\.venv|\.cache|\.signing|\.work|__pycache__|build)/|\.(p12|jks|keystore|apk)$|(^|/)local\.properties$') { continue }
            [void][IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip, $f.FullName, $entry)
        }
    }
} finally { $zip.Dispose() }

"Files for version $version (code $code) are in $out"
Get-ChildItem $out -File | ForEach-Object { "  $($_.Name)  $([math]::Round($_.Length / 1KB)) KB" }
"Open this page, drag in all the files, and publish:"
"  https://github.com/v3shn/Rhythm/releases/new?tag=v$version&title=Rhythm%20$version"
