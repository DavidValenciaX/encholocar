<#
  Ayudante de desarrollo local para Encholocar (sin Android Studio).

  Uso:  .\dev.ps1 <comando>

    setup   Instala la imagen del emulador y crea el AVD (una sola vez)
    emu     Arranca el emulador (en otra ventana)
    run     Compila, instala y abre la app en el emulador/dispositivo conectado
    build   Solo compila el APK debug
    test    Ejecuta los tests unitarios (Robolectric, sin emulador)
    shots   Genera capturas de las pantallas con Roborazzi (sin emulador)
    logs    Muestra el logcat filtrado por la app
#>
param([Parameter(Position = 0)][string]$Cmd = "help")

$ErrorActionPreference = "Stop"
$Sdk     = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { Join-Path $env:LOCALAPPDATA "Android\Sdk" }
$Adb     = Join-Path $Sdk "platform-tools\adb.exe"
$Emu     = Join-Path $Sdk "emulator\emulator.exe"
$SdkMgr  = Join-Path $Sdk "cmdline-tools\latest\bin\sdkmanager.bat"
$AvdMgr  = Join-Path $Sdk "cmdline-tools\latest\bin\avdmanager.bat"
$Avd     = "Encholocar_API36"
$Image   = "system-images;android-36;google_apis_playstore;x86_64"
$Package = "com.example"

switch ($Cmd) {
  "setup" {
    & $SdkMgr --licenses
    & $SdkMgr $Image "platform-tools" "emulator"
    $existing = & $Emu -list-avds
    if ($existing -notcontains $Avd) {
      "no" | & $AvdMgr create avd -n $Avd -k $Image -d pixel_7
    }
    Write-Host "AVD '$Avd' listo. Arráncalo con: .\dev.ps1 emu"
  }
  "emu" {
    Start-Process -FilePath $Emu -ArgumentList "-avd", $Avd, "-netdelay", "none", "-netspeed", "full"
    & $Adb wait-for-device
    Write-Host "Emulador conectado."
  }
  "run" {
    .\gradlew.bat installDebug
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
    & $Adb shell monkey -p $Package -c android.intent.category.LAUNCHER 1 | Out-Null
  }
  "build" { .\gradlew.bat assembleDebug }
  "test"  { .\gradlew.bat testDebugUnitTest }
  "shots" { .\gradlew.bat recordRoborazziDebug }
  "logs"  {
    $appPid = (& $Adb shell pidof $Package).Trim()
    if (-not $appPid) { throw "La app no está en ejecución." }
    & $Adb logcat --pid=$appPid
  }
  default { Get-Content $PSCommandPath -TotalCount 13 | Select-Object -Skip 1 }
}
