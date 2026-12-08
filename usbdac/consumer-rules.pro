# Called from native code and through reflection-free JNI names: keep it whole.
-keep class dev.stz.usbdac.** { *; }
-keepclasseswithmembernames class * {
    native <methods>;
}
