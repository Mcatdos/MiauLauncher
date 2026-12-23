# Métodos nativos del puente con Rust
-keep class dev.obed.miaulauncher.Core { *; }
-keepclasseswithmembernames class * { native <methods>; }
# Google Home APIs (si se compila con el SDK)
-dontwarn com.google.home.**
-keep class com.google.home.** { *; }
