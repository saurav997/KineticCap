buildscript {
    dependencies {
        // Explicit JAXB & HTTP transitive runtime dependencies for offline local-m2 builds
        classpath("jakarta.xml.bind:jakarta.xml.bind-api:2.3.2")
        classpath("org.glassfish.jaxb:jaxb-runtime:2.3.2")
        classpath("org.glassfish.jaxb:txw2:2.3.2")
        classpath("jakarta.activation:jakarta.activation-api:1.2.1")
        classpath("com.sun.activation:javax.activation:1.2.0")
        classpath("com.sun.istack:istack-commons-runtime:3.0.8")
        classpath("com.sun.xml.fastinfoset:FastInfoset:1.2.16")
        classpath("org.jvnet.staxex:stax-ex:1.8.1")
        classpath("org.apache.httpcomponents:httpclient:4.5.14")
        classpath("org.apache.httpcomponents:httpcore:4.4.16")
        classpath("commons-logging:commons-logging:1.2")
        classpath("commons-codec:commons-codec:1.17.1")
        classpath("commons-io:commons-io:2.16.1")
        classpath("org.apache.commons:commons-compress:1.27.1")
        classpath("org.jdom:jdom2:2.0.6")
    }
}

plugins {
    id("com.android.application") version "9.5.1" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.21" apply false
    id("org.jetbrains.kotlin.plugin.serialization") version "2.4.21" apply false
    id("com.google.devtools.ksp") version "2.3.14" apply false
    id("com.google.gms.google-services") version "4.4.3" apply false
}
