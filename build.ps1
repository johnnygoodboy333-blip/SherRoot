<# Builds SherRoot.apk manually (no Gradle in this repo) and signs it.
   Signing key defaults to %USERPROFILE%\sherroot-release.jks; set
   SHERROOT_KEYSTORE_PASSWORD in the environment (never commit the keystore). #>
param(
    [string]$Keystore = "$env:USERPROFILE\sherroot-release.jks",
    [string]$KeyAlias = "sherroot"
)

$ErrorActionPreference = "Stop"

function Invoke-Checked([scriptblock]$Cmd) {
    & $Cmd
    if ($LASTEXITCODE -ne 0) { throw "command failed with exit code $LASTEXITCODE" }
}

$sdk = $env:ANDROID_SDK_ROOT
if (-not $sdk -and (Test-Path "D:\Dev\Android\Sdk")) { $sdk = "D:\Dev\Android\Sdk" }
if (-not $sdk) { $sdk = "$env:LOCALAPPDATA\Android\Sdk" }

$buildTools = Get-ChildItem "$sdk\build-tools" | Sort-Object Name -Descending | Select-Object -First 1
$platformJar = Get-ChildItem "$sdk\platforms" | Sort-Object Name -Descending | Select-Object -First 1
$androidJar = Join-Path $platformJar.FullName "android.jar"
$aapt2 = Join-Path $buildTools.FullName "aapt2.exe"
$d8 = Join-Path $buildTools.FullName "d8.bat"
$zipalign = Join-Path $buildTools.FullName "zipalign.exe"
$apksigner = Join-Path $buildTools.FullName "apksigner.bat"

$manifest = Get-Content "AndroidManifest.xml" -Raw
$version = [regex]::Match($manifest, 'versionName="([^"]+)"').Groups[1].Value
$outApk = "SherRoot-v$version.apk"

if (-not $env:SHERROOT_KEYSTORE_PASSWORD) { throw "Set SHERROOT_KEYSTORE_PASSWORD (see README/release notes)" }
if (-not (Test-Path $Keystore)) { throw "Keystore not found: $Keystore" }

Remove-Item -Recurse -Force "build" -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force "build\classes", "build\dex", "build\gen" | Out-Null

Invoke-Checked { & $aapt2 compile --dir res -o "build\compiled.zip" }
Invoke-Checked { & $aapt2 link -o "build\unsigned.apk" -I $androidJar --manifest "AndroidManifest.xml" --min-sdk-version 24 --target-sdk-version 28 --java "build\gen" "build\compiled.zip" }

$sources = @((Get-ChildItem "src" -Recurse -Filter *.java).FullName) + @((Get-ChildItem "build\gen" -Recurse -Filter *.java).FullName)
Invoke-Checked { & javac --release 8 -cp $androidJar -d "build\classes" $sources }

$classes = (Get-ChildItem "build\classes" -Recurse -Filter *.class).FullName
Invoke-Checked { & $d8 --lib $androidJar --output "build\dex" $classes }

Copy-Item "build\unsigned.apk" "build\with-dex.apk"
Invoke-Checked { & jar uf "build\with-dex.apk" -C "build\dex" classes.dex }

Invoke-Checked { & $zipalign -f -p 4 "build\with-dex.apk" "build\aligned.apk" }
Invoke-Checked { & $apksigner sign --ks $Keystore --ks-pass "env:SHERROOT_KEYSTORE_PASSWORD" --key-pass "env:SHERROOT_KEYSTORE_PASSWORD" --ks-key-alias $KeyAlias --out $outApk "build\aligned.apk" }
Invoke-Checked { & $apksigner verify --verbose $outApk }

Write-Output "Built $outApk"
Get-FileHash $outApk -Algorithm SHA256
