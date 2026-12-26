# JSch's algorithm and authentication implementations are looked up by class name.
-keep class com.jcraft.jsch.** { public <init>(); }
# GSSAPI and JSch's optional BC 1.84+ ML-KEM adapter are not negotiated on Android.
-dontwarn org.ietf.jgss.**
-dontwarn org.bouncycastle.crypto.**.MLKEM*
