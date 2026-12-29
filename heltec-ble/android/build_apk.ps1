# Builds fieldhub.apk with the SDK tools directly (no Gradle downloads).
$ErrorActionPreference = 'Stop'
$root = $PSScriptRoot
$sdk = "$env:LOCALAPPDATA\Android\Sdk"
$bt = "$sdk\build-tools\36.0.0"
$jar = "$sdk\platforms\android-37.0\android.jar"
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
$env:PATH = "$env:JAVA_HOME\bin;$env:PATH"
$out = "$env:TEMP\fh_apk"
if (Test-Path $out) { Remove-Item $out -Recurse -Force }
New-Item -ItemType Directory "$out\classes", "$out\dex" | Out-Null
function Check($what) { if ($LASTEXITCODE -ne 0) { throw "$what failed" } }

& "$bt\aapt2.exe" link -o "$out\base.apk" -I $jar --manifest "$root\AndroidManifest.xml"; Check aapt2
& javac --release 17 -classpath $jar -d "$out\classes" "$root\src\com\fieldhub\ble\MainActivity.java"; Check javac
$classes = @(Get-ChildItem "$out\classes" -Recurse -Filter *.class | ForEach-Object FullName)
& "$bt\d8.bat" --min-api 31 --lib $jar --output "$out\dex" $classes; Check d8
& jar uf "$out\base.apk" -C "$out\dex" classes.dex; Check jar
& "$bt\zipalign.exe" -f -p 4 "$out\base.apk" "$out\aligned.apk"; Check zipalign
$key = "$root\debug.keystore"
if (-not (Test-Path $key)) {
  & keytool -genkeypair -keystore $key -storepass android -keypass android -alias fieldhub -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=FIELDHUB debug"; Check keytool
}
& "$bt\apksigner.bat" sign --ks $key --ks-pass pass:android --out "$root\..\fieldhub.apk" "$out\aligned.apk"; Check sign
& "$bt\apksigner.bat" verify "$root\..\fieldhub.apk"; Check verify
"APK OK"
