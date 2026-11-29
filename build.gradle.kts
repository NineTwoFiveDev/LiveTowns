plugins {
    java
    id("com.gradleup.shadow") version "9.6.1"
}

/** Root package that every shaded third-party library is relocated under. */
val libsPackage = "dev.ninetwofive.livetowns.libs"

java {
    toolchain.languageVersion.set(JavaLanguageVersion.of(21))
    withSourcesJar()
}

dependencies {
    // Server API. Paper exposes the Folia RegionScheduler / GlobalRegionScheduler /
    // AsyncScheduler / EntityScheduler API, so a single API dependency covers both platforms.
    compileOnly("io.papermc.paper:paper-api:1.21.11-R0.1-SNAPSHOT")

    // Packet-based NPCs and visuals (loaded as a separate server plugin).
    compileOnly("com.github.retrooper:packetevents-spigot:2.14.0")

    // Soft dependencies.
    compileOnly("com.github.MilkBowl:VaultAPI:1.7.1") {
        exclude(group = "org.bukkit")
    }
    compileOnly("me.clip:placeholderapi:2.12.3")

    // SQLite JDBC driver is bundled with Paper; compile against it without shading
    // (relocating sqlite-jdbc breaks its native library loading).
    compileOnly("org.xerial:sqlite-jdbc:3.54.1.0")

    // Shaded and relocated into the plugin jar.
    implementation("dev.dejvokep:boosted-yaml:1.3.8")
    implementation("com.zaxxer:HikariCP:7.1.0") {
        // Paper already provides SLF4J on the server classpath.
        exclude(group = "org.slf4j")
    }
    testImplementation(platform("org.junit:junit-bom:5.14.5"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    testImplementation("io.papermc.paper:paper-api:1.21.11-R0.1-SNAPSHOT")
    testImplementation("org.xerial:sqlite-jdbc:3.54.1.0")

    implementation("org.mariadb.jdbc:mariadb-java-client:3.5.11") {
        exclude(group = "com.github.waffle")
        exclude(group = "org.slf4j")
    }
}

tasks {
    withType<JavaCompile>().configureEach {
        options.encoding = "UTF-8"
        options.release.set(21)
        options.compilerArgs.addAll(listOf("-Xlint:all", "-Xlint:-processing", "-Xlint:-serial", "-parameters"))
    }

    test {
        useJUnitPlatform()
        // Optional real-server database tests: host:port/database/user/password.
        for (name in listOf("LIVETOWNS_TEST_MYSQL", "LIVETOWNS_TEST_MARIADB")) {
            providers.environmentVariable(name).orNull?.let { environment(name, it) }
            inputs.property(name, providers.environmentVariable(name).orElse(""))
        }
    }

    withType<Javadoc>().configureEach {
        options.encoding = "UTF-8"
    }

    processResources {
        val props = mapOf("version" to project.version.toString())
        inputs.properties(props)
        filteringCharset = "UTF-8"
        // Only plugin.yml is templated; config/messages contain MiniMessage tags that must stay verbatim.
        filesMatching("plugin.yml") {
            expand(props)
        }
    }

    jar {
        // The shaded jar is the only distributable artifact.
        archiveClassifier.set("plain")
    }

    shadowJar {
        archiveClassifier.set("")
        archiveFileName.set("LiveTowns-${project.version}.jar")

        relocate("dev.dejvokep.boostedyaml", "$libsPackage.boostedyaml")
        relocate("com.zaxxer.hikari", "$libsPackage.hikari")
        relocate("org.mariadb.jdbc", "$libsPackage.mariadb")

        // Service files (JDBC driver, MariaDB plugins) must be merged, not de-duplicated.
        filesMatching("META-INF/services/**") {
            duplicatesStrategy = DuplicatesStrategy.INCLUDE
        }
        mergeServiceFiles()
        exclude("META-INF/maven/**", "META-INF/versions/*/module-info.class", "module-info.class")
    }

    assemble {
        dependsOn(shadowJar)
    }
}
