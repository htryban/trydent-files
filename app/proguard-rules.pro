
# Network shares: smbj, sshj, dcerpc and BouncyCastle find classes by name (providers, factories).
-keep class com.hierynomus.** { *; }
-keep class com.rapid7.** { *; }
-keep class net.schmizz.** { *; }
-keep class org.bouncycastle.** { *; }
# smbj's event bus (mbassador) builds handler invocations by reflection: new X(SubscriptionContext).
-keep class net.engio.mbassy.** { *; }
-dontwarn net.engio.mbassy.**
-dontwarn org.bouncycastle.**
-dontwarn com.hierynomus.**
-dontwarn net.schmizz.**
-dontwarn com.rapid7.**
-dontwarn javax.el.**
-dontwarn javax.naming.**
-dontwarn javax.security.auth.kerberos.**
-dontwarn org.ietf.jgss.**
-dontwarn org.slf4j.**
-dontwarn org.apache.**
-dontwarn sun.security.**
-dontwarn net.i2p.crypto.eddsa.**
-dontwarn com.jcraft.jzlib.**
-dontwarn com.sun.jna.**
-dontwarn waffle.**
-dontwarn org.slf4j.impl.**
-dontwarn org.jetbrains.annotations.**

# WebDAV (OkHttp ships its own rules) and FTP (commons-net picks list parsers by class name).
-dontwarn okhttp3.internal.platform.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**
-keep class org.apache.commons.net.** { *; }
-dontwarn org.apache.commons.net.**

# LSPosed entry point (META-INF/xposed/java_init.list names it).
-keep class com.trydent.files.xposed.** { *; }
-dontwarn io.github.libxposed.**
