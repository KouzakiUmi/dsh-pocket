# R8 rules for the release build.

# Conscrypt's pre-Lollipop socket adapters reference platform classes that
# don't exist on minSdk 26; those paths are never reached.
-dontwarn com.android.org.conscrypt.SSLParametersImpl
-dontwarn org.apache.harmony.xnet.provider.jsse.SSLParametersImpl

# 不打扰模式: the privileged process is started by class name, outside R8's
# view (Shizuku UserService, `app_process … PrivilegedDisplayMain` over self-ADB),
# and talks to the app through a hand-written Binder and Parcel/Bundle protocol.
-keep class io.github.kouzakiumi.dsh_pocket.phone.background.** { *; }

# Independent Shizuku service and self-ADB/app_process command entry points.
-keep class io.github.kouzakiumi.dsh_pocket.phone.shell.** { *; }

# The one-attempt self-update UserService is loaded by Shizuku outside R8 references.
-keep class io.github.kouzakiumi.dsh_pocket.update.privileged.** { *; }

# ONNX JNI looks up exception/value classes and constructors by their original names.
# Without these, an inference error aborts the process instead of throwing OrtException.
-keep class ai.onnxruntime.** { *; }
# Sherpa's JNI looks up the nested recognizer configuration and result members by name.
-keep class com.k2fsa.sherpa.onnx.** { *; }

# Bouncy Castle is only called directly (the ADB certificate in phone.background,
# libadb's pairing cipher) and no BC provider is registered, so R8 keeps what those
# reach. libadb-android looks Conscrypt up by name for TLS and pairing key export.
-dontwarn org.bouncycastle.**
-keep class org.conscrypt.** { *; }
-keep class io.github.muntashirakon.adb.** { *; }
