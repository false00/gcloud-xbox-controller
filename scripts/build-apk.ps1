param(
    [switch]$Install,
    [switch]$Launch,
    [switch]$SkipTests
)

$ErrorActionPreference = "Stop"

$root = Split-Path -Parent (Split-Path -Parent $MyInvocation.MyCommand.Path)
$androidDir = Join-Path $root "android"
$buildDir = Join-Path $root "build"
$resFlatDir = Join-Path $buildDir "res-flat"
$genDir = Join-Path $buildDir "gen"
$classesDir = Join-Path $buildDir "classes"
$testClassesDir = Join-Path $buildDir "test-classes"
$dexDir = Join-Path $buildDir "dex"
$keystore = Join-Path $buildDir "debug.keystore"
$apkUnsigned = Join-Path $buildDir "gcloud-controller-unsigned.apk"
$apkAligned = Join-Path $buildDir "gcloud-controller-aligned.apk"
$apkFinal = Join-Path $buildDir "gcloud-controller.apk"

if (-not $env:JAVA_HOME -or -not (Test-Path "$env:JAVA_HOME\bin\javac.exe")) {
    $jdk = (Get-ChildItem "C:\Program Files\Eclipse Adoptium\jdk-17*" -Directory -ErrorAction SilentlyContinue | Select-Object -First 1).FullName
    if (-not $jdk) { throw "JDK 17 not found. Install Eclipse Temurin JDK 17 or set JAVA_HOME." }
    $env:JAVA_HOME = $jdk
}
$env:PATH = "$env:JAVA_HOME\bin;$env:PATH"

$sdkRoot = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { "$env:LOCALAPPDATA\Android\Sdk" }
$androidJar = Join-Path $sdkRoot "platforms\android-30\android.jar"
$buildTools = Join-Path $sdkRoot "build-tools\34.0.0"
$aapt2 = Join-Path $buildTools "aapt2.exe"
$d8 = Join-Path $buildTools "d8.bat"
$zipalign = Join-Path $buildTools "zipalign.exe"
$apksigner = Join-Path $buildTools "apksigner.bat"

foreach ($f in @($androidJar, $aapt2, $d8, $zipalign, $apksigner)) {
    if (-not (Test-Path $f)) { throw "Required Android SDK tool not found: $f" }
}

foreach ($d in @($resFlatDir, $genDir, $classesDir, $testClassesDir, $dexDir)) {
    if (Test-Path $d) { Remove-Item -Recurse -Force $d }
    New-Item -ItemType Directory -Force -Path $d | Out-Null
}

if (-not $SkipTests) {
    Write-Host "[1/6] Running protocol unit tests..."
    & javac -source 11 -target 11 -encoding UTF-8 -d $testClassesDir `
        (Join-Path $androidDir "src\com\gcloud\xboxcontroller\XboxBleProtocol.java") `
        (Join-Path $androidDir "test\com\gcloud\xboxcontroller\XboxBleProtocolTest.java")
    if ($LASTEXITCODE -ne 0) { throw "Test compilation failed" }
    & java -cp $testClassesDir com.gcloud.xboxcontroller.XboxBleProtocolTest
    if ($LASTEXITCODE -ne 0) { throw "Protocol unit tests failed" }
}

Write-Host "[2/6] Compiling resources with aapt2..."
& $aapt2 compile --dir (Join-Path $androidDir "res") -o (Join-Path $resFlatDir "resources.zip")
if ($LASTEXITCODE -ne 0) { throw "aapt2 compile failed" }

Write-Host "[3/6] Linking resources & generating R.java..."
& $aapt2 link `
    -I $androidJar `
    --manifest (Join-Path $androidDir "AndroidManifest.xml") `
    --java $genDir `
    -o $apkUnsigned `
    (Join-Path $resFlatDir "resources.zip")
if ($LASTEXITCODE -ne 0) { throw "aapt2 link failed" }

Write-Host "[4/6] Compiling Java sources with javac..."
$javaFiles = @(Get-ChildItem -Path (Join-Path $androidDir "src"), $genDir -Filter "*.java" -Recurse | Select-Object -ExpandProperty FullName)
& javac -source 11 -target 11 -encoding UTF-8 -classpath $androidJar -d $classesDir $javaFiles
if ($LASTEXITCODE -ne 0) { throw "javac failed" }

Write-Host "[5/6] Dexing bytecode with d8..."
$classFiles = @(Get-ChildItem -Path $classesDir -Filter "*.class" -Recurse | Select-Object -ExpandProperty FullName)
& $d8 --min-api 28 --lib $androidJar --output $dexDir $classFiles
if ($LASTEXITCODE -ne 0) { throw "d8 failed" }

Push-Location $dexDir
& jar uf $apkUnsigned "classes.dex"
Pop-Location
if ($LASTEXITCODE -ne 0) { throw "jar uf classes.dex failed" }

Write-Host "[6/6] Zipaligning and signing APK..."
if (Test-Path $apkAligned) { Remove-Item -Force $apkAligned }
& $zipalign -f -p 4 $apkUnsigned $apkAligned
if ($LASTEXITCODE -ne 0) { throw "zipalign failed" }

if (-not (Test-Path $keystore)) {
    & keytool -genkeypair -v -keystore $keystore -alias gcloud -keyalg RSA -keysize 2048 -validity 10000 `
        -storepass android -keypass android -dname "CN=GCloudController,O=gcloud-xbox-controller,C=US" | Out-Null
    if ($LASTEXITCODE -ne 0) { throw "keytool failed" }
}

if (Test-Path $apkFinal) { Remove-Item -Force $apkFinal }
& $apksigner sign --ks $keystore --ks-key-alias gcloud --ks-pass pass:android --key-pass pass:android --out $apkFinal $apkAligned
if ($LASTEXITCODE -ne 0) { throw "apksigner failed" }

Write-Host "APK built successfully: $apkFinal"

if ($Install -or $Launch) {
    $env:ADB_LIBUSB = "1"
    $adbCmd = Get-Command adb -ErrorAction SilentlyContinue
    $adb = if ($adbCmd) {
        $adbCmd.Source
    } else {
        (Get-ChildItem "$env:LOCALAPPDATA\Microsoft\WinGet\Packages\Google.PlatformTools*" -Filter "adb.exe" -Recurse -ErrorAction SilentlyContinue | Select-Object -First 1).FullName
    }
    if (-not $adb) { throw "adb.exe not found. Install Google Android Platform-Tools." }

    if ($Install) {
        Write-Host "Installing APK onto connected Logitech G Cloud..."
        & $adb install -r $apkFinal
        if ($LASTEXITCODE -ne 0) { throw "adb install failed" }
    }
    if ($Launch) {
        Write-Host "Launching G Cloud Controller..."
        & $adb shell am start -n com.gcloud.xboxcontroller/.MainActivity
    }
}
