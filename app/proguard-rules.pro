# The USB driver calls into native code and caches descriptors with Room; keep it whole.
-keep class org.ostrichbat2k.usbdac.** { *; }
-keepclasseswithmembernames class * {
    native <methods>;
}
