buildscript {
    repositories {
        google()
        mavenCentral()
    }
    dependencies {
        if (file("app/google-services.json").exists()) {
            classpath("com.google.gms:google-services:4.4.2")
        }
    }
}

plugins {
    id("com.android.application") version "9.0.1" apply false
}
