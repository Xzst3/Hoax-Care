param(
    [string]$SDK = $env:ANDROID_SDK,
    [string]$JDK = $env:JAVA_HOME,
    [switch]$Release
)
$ErrorActionPreference = 'Stop'
if ($Release -and !(Test-Path -LiteralPath (Join-Path $PSScriptRoot 'debug.keystore') -PathType Leaf)) {
    throw 'Release requires the existing project signing key. No key was generated.'
}
if (-not $SDK) { $SDK = Join-Path $PSScriptRoot '..\sdk' }
if (-not $JDK) { $JDK = 'C:\Program Files\Java\jdk-17' }
$bt = Join-Path $SDK 'build-tools\30.0.3'
$android = Join-Path $SDK 'platforms\android-19\android.jar'
$android18 = Join-Path $SDK 'platforms\android-18\android.jar'
if ($env:ANDROID_18_JAR) { $android18 = $env:ANDROID_18_JAR }
$bin = Join-Path $JDK 'bin'
function Invoke-AndroidTool($Exe) {
    & $Exe @args
    if ($LASTEXITCODE -ne 0) { throw "Build failed ($LASTEXITCODE) at $Exe" }
}
$originalTemp=$env:TEMP
$originalTmp=$env:TMP
$originalOptions=$env:JAVA_TOOL_OPTIONS
Push-Location $PSScriptRoot
try {
    $work = 'build\' + [guid]::NewGuid().ToString('N')
    New-Item -ItemType Directory -Path "$work\obj","$work\dex","$work\res\drawable-xxhdpi" | Out-Null
    $env:TEMP = (Resolve-Path $work).Path
    $env:TMP = $env:TEMP
    $env:JAVA_TOOL_OPTIONS = '-Xmx160m -XX:ActiveProcessorCount=2 -XX:+UseSerialGC'
    Copy-Item -Recurse -LiteralPath res\values -Destination "$work\res\values"
    Invoke-AndroidTool "$bin\javac.exe" -encoding UTF-8 -d $work tests\Checks.java tests\TaskChecks.java tests\JunkChecks.java tests\RemoteChecks.java tools\Icon.java src\cn\hoax\care\AppVersion.java src\cn\hoax\care\Policy.java src\cn\hoax\care\Dashboard.java src\cn\hoax\care\Junk.java src\cn\hoax\care\TaskSwipe.java src\cn\hoax\care\FocusRoute.java
    Invoke-AndroidTool "$bin\java.exe" -cp $work cn.hoax.care.Checks
    Invoke-AndroidTool "$bin\java.exe" -cp $work cn.hoax.care.TaskChecks
    Invoke-AndroidTool "$bin\java.exe" -cp $work cn.hoax.care.JunkChecks
    Invoke-AndroidTool "$bin\java.exe" -cp $work cn.hoax.care.RemoteChecks
    Invoke-AndroidTool "$bin\java.exe" "-Djava.awt.headless=true" -cp $work Icon "$work\res\drawable-xxhdpi\ic_care.png"
    Invoke-AndroidTool "$bt\aapt2.exe" compile --dir "$work\res" -o "$work\res.zip"
    Invoke-AndroidTool "$bt\aapt2.exe" link -I $android --manifest AndroidManifest.xml -o "$work\base.apk" --java $work "$work\res.zip"
    $files = @(Get-ChildItem -Path src\cn\hoax\care -Filter *.java | ForEach-Object { $_.FullName })
    if (Test-Path -LiteralPath $android18) {
        New-Item -ItemType Directory -Path "$work\api18" | Out-Null
        Invoke-AndroidTool "$bt\aapt2.exe" link -I $android18 --manifest AndroidManifest.xml -o "$work\api18\base.apk" "$work\res.zip"
        Invoke-AndroidTool "$bin\javac.exe" -encoding UTF-8 -source 7 -target 7 "-Xlint:-options" -bootclasspath $android18 -d "$work\api18" @files "$work\cn\hoax\care\R.java"
        Write-Host 'API 18 compilation check passed'
    }
    Invoke-AndroidTool "$bin\javac.exe" -encoding UTF-8 -source 7 -target 7 "-Xlint:-options" -bootclasspath $android -d "$work\obj" @files "$work\cn\hoax\care\R.java"
    $classes = @(Get-ChildItem "$work\obj" -Recurse -Filter *.class | ForEach-Object { $_.FullName })
    Invoke-AndroidTool "$bin\java.exe" -cp "$bt\lib\d8.jar" com.android.tools.r8.D8 --min-api 18 --lib $android --output "$work\dex" @classes
    Invoke-AndroidTool "$bin\jar.exe" uf "$work\base.apk" -C "$work\dex" classes.dex
    Invoke-AndroidTool "$bt\zipalign.exe" -f 4 "$work\base.apk" "$work\aligned.apk"
    if (-not (Test-Path -LiteralPath debug.keystore)) {
        Invoke-AndroidTool "$bin\keytool.exe" -genkeypair -keystore debug.keystore -alias androiddebugkey -storepass android -keypass android -keyalg RSA -validity 10000 -dname "CN=Android Debug,O=Android,C=US"
    }
    [xml]$manifest = Get-Content -LiteralPath AndroidManifest.xml -Encoding UTF8 -Raw
    $version = $manifest.manifest.versionName
    if ($version -notmatch '^\d+\.\d+\.\d+$') { throw 'Invalid versionName' }
    $variant = if ($Release) { '' } else { '-debug' }
    $apk = "build\Hoax-Care-v$version$variant.apk"
    Invoke-AndroidTool "$bin\java.exe" -jar "$bt\lib\apksigner.jar" sign --ks debug.keystore --ks-key-alias androiddebugkey --ks-pass pass:android --key-pass pass:android --v1-signing-enabled true --out $apk "$work\aligned.apk"
    Invoke-AndroidTool "$bin\java.exe" -jar "$bt\lib\apksigner.jar" verify --min-sdk-version 18 --verbose $apk
    Invoke-AndroidTool "$bt\zipalign.exe" -c 4 $apk
    Invoke-AndroidTool "$bt\aapt2.exe" dump badging $apk
    $dex = & "$bt\dexdump.exe" -d $apk
    if ($LASTEXITCODE -ne 0 -or ($dex -match 'Ljava/lang/(Integer|Long);\.compare:')) {
        throw 'DEX check failed. Avoid methods introduced after API 18.'
    }
    Write-Host $dex[0]
    Get-Item -LiteralPath $apk | Select-Object FullName,Length
} finally {
    $env:TEMP=$originalTemp
    $env:TMP=$originalTmp
    $env:JAVA_TOOL_OPTIONS=$originalOptions
    Pop-Location
}
