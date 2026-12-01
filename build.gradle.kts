buildscript {
    dependencies {
        // AGP also loads network, archive and signing libraries on the build JVM.
        classpath(platform("io.netty:netty-bom:4.1.141.Final"))
        constraints {
            classpath("com.google.guava:guava:33.8.0-jre")
            classpath("org.apache.commons:commons-compress:1.28.0")
            classpath("org.bitbucket.b_c:jose4j:0.9.7")
            classpath("org.bouncycastle:bcpkix-jdk18on:1.87")
            classpath("org.jdom:jdom2:2.0.6.1")
        }
    }
}
plugins {
    id("com.android.application") version "9.5.3" apply false
    id("com.android.test") version "9.5.3" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.21" apply false
    id("org.jetbrains.kotlin.plugin.serialization") version "2.4.21" apply false
    id("com.google.devtools.ksp") version "2.3.14" apply false
}

subprojects {
    // AGP runs each Unified Test Platform tool on an isolated JVM classpath.
    val deviceTestToolVersions = configurations.create("deviceTestToolVersions") {
        isCanBeResolved = false
        isCanBeConsumed = false
    }
    dependencies {
        add(deviceTestToolVersions.name, platform("io.netty:netty-bom:4.1.141.Final"))
        constraints {
            add(deviceTestToolVersions.name, "com.google.guava:guava:33.8.0-jre")
            add(deviceTestToolVersions.name, "com.google.protobuf:protobuf-kotlin:3.25.9")
            add(deviceTestToolVersions.name, "com.google.protobuf:protobuf-java:3.25.9")
        }
    }
    configurations.matching { it.name.startsWith("_internal-unified-test-platform-") }.configureEach {
        extendsFrom(deviceTestToolVersions)
    }
}
