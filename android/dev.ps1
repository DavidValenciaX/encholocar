<#
  Ayudante de desarrollo local para Encholocar (sin Android Studio).

  Uso:  .\dev.ps1 <comando>      (desde android/; desde la raíz del repo: .\android\dev.ps1 <comando>)

    setup   Instala la imagen del emulador y crea el AVD (una sola vez)
    emu     Arranca el emulador (en otra ventana)
    run     Compila, instala y abre la app en el emulador/dispositivo conectado
    ia      Reabre la app generando los fondos con IA, aunque DEV_MODE esté activo (gasta saldo)
    boceto  Reabre la app en modo dev: bocetos de los niveles, sin generar imágenes
    build   Solo compila el APK debug
    test    Ejecuta los tests unitarios (Robolectric, sin emulador)
    cover   Ejecuta los tests y deja el informe de cobertura en app/build/reports/coverage/test/debug/
    golden  Vuelve a grabar las fotos fijas de GoldenMasterTest y los niveles precalculados del APK (solo si el cambio de comportamiento es a propósito)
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
$Package = "io.github.davidvalenciax.encholocar"

# Gradle busca el proyecto en la carpeta actual: se trabaja siempre desde la de este script
# (android/), se llame desde donde se llame.
Push-Location $PSScriptRoot
try {
switch ($Cmd) {
  "setup" {
    & $SdkMgr --licenses
    # El sdkmanager nuevo (envoltorio de la Android CLI) parte los argumentos en ';',
    # así que los paquetes se pasan con '/'.
    & $SdkMgr ($Image -replace ';', '/') "platform-tools" "emulator"
    if (-not (Test-Path (Join-Path $Sdk ($Image -replace ';', '\')))) {
      throw "No se instaló la imagen del sistema $Image. Revisa la salida de sdkmanager."
    }
    $existing = & $Emu -list-avds
    if ($existing -notcontains $Avd) {
      "no" | & $AvdMgr create avd -n $Avd -k $Image -d pixel_7
      if ($LASTEXITCODE -ne 0) { throw "avdmanager no pudo crear el AVD '$Avd'." }
    }
    Write-Host "AVD '$Avd' listo. Arráncalo con: .\dev.ps1 emu"
  }
  "emu" {
    if ((& $Emu -list-avds) -notcontains $Avd) {
      throw "No existe el AVD '$Avd'. Ejecuta primero: .\dev.ps1 setup"
    }
    Start-Process -FilePath $Emu -ArgumentList "-avd", $Avd, "-netdelay", "none", "-netspeed", "full"
    Write-Host "Esperando a que Android termine de arrancar (1-2 min la primera vez)..."
    & $Adb wait-for-device
    while ("$(& $Adb shell getprop sys.boot_completed 2>$null)".Trim() -ne "1") { Start-Sleep -Seconds 2 }
    Write-Host "Emulador listo. Ahora: .\dev.ps1 run"
  }
  "run" {
    .\gradlew.bat installDebug
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
    & $Adb shell monkey -p $Package -c android.intent.category.LAUNCHER 1 | Out-Null
  }
  # El extra "dev" manda sobre DEV_MODE del .env (solo en builds debug); -S cierra la app antes
  "ia"     { & $Adb shell am start -S -n "$Package/.MainActivity" --ez dev false | Out-Null }
  "boceto" { & $Adb shell am start -S -n "$Package/.MainActivity" --ez dev true | Out-Null }
  "build" { .\gradlew.bat assembleDebug }
  "test"  { .\gradlew.bat testDebugUnitTest }
  "cover" { .\gradlew.bat createDebugUnitTestCoverageReport }
  "golden" { .\gradlew.bat testDebugUnitTest --tests "io.github.davidvalenciax.encholocar.GoldenMasterTest" --tests "io.github.davidvalenciax.encholocar.LevelPackTest" -Pgolden.record=true }
  "shots" { .\gradlew.bat recordRoborazziDebug }
  "logs"  {
    $appPid = (& $Adb shell pidof $Package).Trim()
    if (-not $appPid) { throw "La app no está en ejecución." }
    & $Adb logcat --pid=$appPid
  }
  default { Get-Content $PSCommandPath -TotalCount 16 | Select-Object -Skip 1 }
}
} finally {
  Pop-Location
}
