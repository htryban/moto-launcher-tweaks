// Compile-only: LSPosed provides these classes at runtime.
plugins { `java-library` }
java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
sourceSets { main { java.setSrcDirs(listOf("../app/libxposed-api", "../app/stubs")) } }
val sdk = providers.environmentVariable("ANDROID_HOME").orElse("/opt/android-sdk").get()
dependencies { compileOnly(files("$sdk/platforms/android-37.0/android.jar")) }
