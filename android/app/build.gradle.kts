import java.time.Duration
import java.util.Properties

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.google.devtools.ksp)
  alias(libs.plugins.roborazzi)
  alias(libs.plugins.secrets)
  jacoco
}

android {
  namespace = "io.github.davidvalenciax.encholocar"
  compileSdk { version = release(36) { minorApiLevel = 1 } }

  defaultConfig {
    applicationId = "io.github.davidvalenciax.encholocar"
    minSdk = 24
    targetSdk = 36
    versionCode = 1
    versionName = "1.0"

    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
  }

  signingConfigs {
    create("release") {
      val keystorePath = System.getenv("KEYSTORE_PATH") ?: "${rootDir}/my-upload-key.jks"
      storeFile = file(keystorePath)
      storePassword = System.getenv("STORE_PASSWORD")
      keyAlias = "upload"
      keyPassword = System.getenv("KEY_PASSWORD")
    }
  }

  buildTypes {
    release {
      isCrunchPngs = false
      isMinifyEnabled = false
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      signingConfig = signingConfigs.getByName("release")
    }
    // debug: usa la debug.keystore estándar del SDK (~/.android/debug.keystore)
    // Cobertura de los tests de JVM: .\gradlew.bat createDebugUnitTestCoverageReport deja el
    // informe en app/build/reports/coverage/test/debug/.
    debug { enableUnitTestCoverage = true }
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
  }
  buildFeatures {
    compose = true
    buildConfig = true
  }
  testOptions { unitTests { isIncludeAndroidResources = true } }
}

// Un test colgado (por ejemplo, con el hilo principal de Robolectric bloqueado) no tiene ninguna
// espera propia que salte: sin este límite, Gradle se queda parado para siempre.
tasks.withType<Test>().configureEach {
  timeout.set(Duration.ofMinutes(20))
  // -Pgolden.record=true vuelve a grabar las fotos fijas de GoldenMasterTest
  systemProperty("golden.record", providers.gradleProperty("golden.record").getOrElse("false"))
  // -PthreadTrap.sample=true vigila durante cada test con Compose qué hilos miden la pantalla
  // fuera del principal (ver ThreadTrap en los tests)
  systemProperty("threadTrap.sample", providers.gradleProperty("threadTrap.sample").getOrElse("false"))
  // Robolectric carga las clases con su propio cargador: sin esto JaCoCo no ve lo que ejecutan
  // los tests de interfaz.
  extensions.configure<JacocoTaskExtension> {
    isIncludeNoLocationClasses = true
    excludes = listOf("jdk.internal.*")
  }
}

// Configure the Secrets Gradle Plugin to use .env and .env.example files
// to match the convention used in Web projects.
secrets {
  propertiesFileName = ".env"
  defaultPropertiesFileName = ".env.example"
  // ADMIN_TOKEN va aparte (solo debug, ver abajo). Las claves de los modelos ya no las usa la app
  // (las tiene el backend): se ignoran aunque sigan en un .env antiguo, para que nunca entren al APK.
  ignoreList.addAll(listOf("ADMIN_TOKEN", "CLOUDFLARE_.*", "BFL_API_KEY"))
}

/**
 * ADMIN_TOKEN (regenerar imágenes desde la pantalla de administración) solo existe en los builds
 * debug; en release es "" y las rutas de administración no se pueden usar.
 */
val adminToken: String = run {
  val props = Properties()
  listOf(".env.example", ".env").map { rootProject.file(it) }.filter { it.exists() }
    .forEach { file -> file.reader().use { props.load(it) } } // .env pisa a .env.example
  props.getProperty("ADMIN_TOKEN", "")
}

/**
 * App ID de AdMob, que va en el manifiesto (sin él, el SDK de anuncios cierra la app al arrancar).
 * Los builds debug llevan siempre el de prueba de Google, igual que sus bloques de anuncios
 * ([Ads.unitsFor]): así nadie pulsa por error anuncios reales propios, que AdMob sanciona. En
 * release va ADMOB_APP_ID del .env si tiene forma de App ID; si no, el de prueba, y como sin
 * bloques válidos no se pide ningún anuncio, la app funciona sin anuncios.
 */
val ADMOB_TEST_APP_ID = "ca-app-pub-3940256099942544~3347511713"
val admobAppId: String = run {
  val props = Properties()
  listOf(".env.example", ".env").map { rootProject.file(it) }.filter { it.exists() }
    .forEach { file -> file.reader().use { props.load(it) } }
  props.getProperty("ADMOB_APP_ID", "").trim().takeIf { Regex("ca-app-pub-\\d{16}~\\d{10}").matches(it) }
    ?: ADMOB_TEST_APP_ID
}

android.buildTypes {
  getByName("debug") {
    buildConfigField("String", "ADMIN_TOKEN", "\"${adminToken.replace("\\", "\\\\").replace("\"", "\\\"")}\"")
    manifestPlaceholders["admobAppId"] = ADMOB_TEST_APP_ID
  }
  getByName("release") {
    buildConfigField("String", "ADMIN_TOKEN", "\"\"")
    manifestPlaceholders["admobAppId"] = admobAppId
  }
}

// Some unused dependencies are commented out below instead of being removed.
// This makes it easy to add them back in the future if needed.
dependencies {
  implementation(platform(libs.androidx.compose.bom))
  implementation(platform(libs.firebase.bom))
  // implementation(libs.accompanist.permissions)
  implementation(libs.androidx.activity.compose)
  // implementation(libs.androidx.camera.camera2)
  // implementation(libs.androidx.camera.core)
  // implementation(libs.androidx.camera.lifecycle)
  // implementation(libs.androidx.camera.view)
  implementation(libs.androidx.compose.material.icons.core)
  // implementation(libs.androidx.compose.material.icons.extended)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.graphics)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.core.ktx)
  // implementation(libs.androidx.datastore.preferences)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  // implementation(libs.androidx.navigation.compose)
  implementation(libs.androidx.room.ktx)
  implementation(libs.androidx.room.runtime)
  // implementation(libs.coil.compose)
  implementation(libs.converter.moshi)
  // implementation(libs.firebase.ai)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.coroutines.core)
  implementation(libs.logging.interceptor)
  implementation(libs.moshi.kotlin)
  implementation(libs.okhttp)
  implementation(libs.play.services.ads)
  // implementation(libs.play.services.location)
  implementation(libs.retrofit)
  testImplementation(libs.androidx.compose.ui.test.junit4)
  testImplementation(libs.androidx.core)
  testImplementation(libs.androidx.junit)
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.okhttp.mockwebserver)
  testImplementation(libs.robolectric)
  testImplementation(libs.roborazzi)
  testImplementation(libs.roborazzi.compose)
  testImplementation(libs.roborazzi.junit.rule)
  androidTestImplementation(platform(libs.androidx.compose.bom))
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  androidTestImplementation(libs.androidx.espresso.core)
  androidTestImplementation(libs.androidx.junit)
  androidTestImplementation(libs.androidx.runner)
  debugImplementation(libs.androidx.compose.ui.test.manifest)
  debugImplementation(libs.androidx.compose.ui.tooling)
  "ksp"(libs.androidx.room.compiler)
  "ksp"(libs.moshi.kotlin.codegen)
}
