<# Builds SherRoot.apk manually (no Gradle in this repo) and signs it.
   SherRoot v2 cleanup runs either as root (su) or, when root is unavailable,
   over Wireless ADB using LibADB-Android (Muntashir Al-Islam, dual
   GPL-3.0-or-later/Apache-2.0 - used here under Apache-2.0), BouncyCastle,
   Conscrypt and spake2-java, downloaded below into build\deps (gitignored).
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

function Get-Dep($Url, $Out) {
    if (-not (Test-Path $Out)) {
        Write-Output "downloading $(Split-Path $Out -Leaf)"
        Invoke-WebRequest -Uri $Url -OutFile $Out
    }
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

# --- dependencies (LibADB for wireless pairing + shell) ---
$deps = "build\deps"
New-Item -ItemType Directory -Force $deps, "build\deps-src" | Out-Null
Get-Dep "https://repo1.maven.org/maven2/org/bouncycastle/bcprov-jdk15to18/1.87/bcprov-jdk15to18-1.87.jar" "$deps\bcprov.jar"
Get-Dep "https://repo1.maven.org/maven2/org/bouncycastle/bcutil-jdk15to18/1.87/bcutil-jdk15to18-1.87.jar" "$deps\bcutil.jar"
Get-Dep "https://repo1.maven.org/maven2/org/bouncycastle/bcpkix-jdk15to18/1.87/bcpkix-jdk15to18-1.87.jar" "$deps\bcpkix.jar"
Get-Dep "https://dl.google.com/dl/android/maven2/androidx/annotation/annotation-jvm/1.9.1/annotation-jvm-1.9.1.jar" "$deps\annotation.jar"
Get-Dep "https://repo1.maven.org/maven2/org/conscrypt/conscrypt-android/2.5.3/conscrypt-android-2.5.3.aar" "$deps\conscrypt.aar"
Get-Dep "https://jitpack.io/com/github/MuntashirAkon/spake2-java/spake2-android/3.0.0/spake2-android-3.0.0.aar" "$deps\spake2.aar"
Get-Dep "https://codeload.github.com/MuntashirAkon/libadb-android/zip/refs/tags/3.1.1" "$deps\libadb.zip"

function Expand-DepAar($Aar, $Dest) {
    if (Test-Path $Dest) { Remove-Item -Recurse -Force $Dest }
    New-Item -ItemType Directory -Force $Dest | Out-Null
    Copy-Item $Aar "$Dest\dep.zip"
    Expand-Archive "$Dest\dep.zip" -DestinationPath $Dest -Force
    Remove-Item "$Dest\dep.zip"
}
Expand-DepAar "$deps\conscrypt.aar" "$deps\conscrypt"
Expand-DepAar "$deps\spake2.aar" "$deps\spake2"
if (-not (Test-Path "build\deps-src\libadb-android-3.1.1")) {
    Expand-Archive "$deps\libadb.zip" -DestinationPath "build\deps-src" -Force
}
$libadbSrc = "build\deps-src\libadb-android-3.1.1\libadb\src\main\java"

Remove-Item -Recurse -Force "build\classes", "build\dex", "build\gen", "build\compiled.zip", "build\unsigned.apk", "build\with-dex.apk", "build\aligned.apk" -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force "build\classes", "build\dex", "build\gen" | Out-Null

Invoke-Checked { & $aapt2 compile --dir res -o "build\compiled.zip" }
Invoke-Checked { & $aapt2 link -o "build\unsigned.apk" -I $androidJar --manifest "AndroidManifest.xml" --min-sdk-version 26 --target-sdk-version 34 --java "build\gen" "build\compiled.zip" }

$cp = "$androidJar;$deps\bcprov.jar;$deps\bcutil.jar;$deps\bcpkix.jar;$deps\annotation.jar;$deps\conscrypt\classes.jar;$deps\spake2\classes.jar"
$sources = @((Get-ChildItem "src" -Recurse -Filter *.java).FullName) + @((Get-ChildItem "build\gen" -Recurse -Filter *.java).FullName) + @((Get-ChildItem $libadbSrc -Recurse -Filter *.java).FullName)
Invoke-Checked { & javac --release 8 -cp $cp -d "build\classes" $sources }

$classes = (Get-ChildItem "build\classes" -Recurse -Filter *.class).FullName
Invoke-Checked { & $d8 --lib $androidJar --output "build\dex" $classes "$deps\bcprov.jar" "$deps\bcutil.jar" "$deps\bcpkix.jar" "$deps\annotation.jar" "$deps\conscrypt\classes.jar" "$deps\spake2\classes.jar" }

Copy-Item "build\unsigned.apk" "build\with-dex.apk"
$dexNames = (Get-ChildItem "build\dex" -Filter *.dex).Name
Invoke-Checked { & jar uf "build\with-dex.apk" -C "build\dex" $dexNames }

# native libraries (spake2 pairing + conscrypt TLS), all ABIs from both AARs
$nativelibs = "build\nativelibs\lib"
Remove-Item -Recurse -Force "build\nativelibs" -ErrorAction SilentlyContinue
foreach ($aarDir in @("$deps\conscrypt\jni", "$deps\spake2\jni")) {
    Get-ChildItem $aarDir -Directory | ForEach-Object {
        $dest = Join-Path $nativelibs $_.Name
        New-Item -ItemType Directory -Force $dest | Out-Null
        Copy-Item (Join-Path $_.FullName "*.so") $dest -Force
    }
}
Invoke-Checked { & jar uf "build\with-dex.apk" -C "build\nativelibs" lib }

Invoke-Checked { & $zipalign -f -p 4 "build\with-dex.apk" "build\aligned.apk" }
Invoke-Checked { & $apksigner sign --ks $Keystore --ks-pass "env:SHERROOT_KEYSTORE_PASSWORD" --key-pass "env:SHERROOT_KEYSTORE_PASSWORD" --ks-key-alias $KeyAlias --out $outApk "build\aligned.apk" }
Invoke-Checked { & $apksigner verify --verbose $outApk }

Write-Output "Built $outApk"
Get-FileHash $outApk -Algorithm SHA256
