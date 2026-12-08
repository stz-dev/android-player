# The native driver finds these methods by name.
-keep class dev.stz.usbaudio.NativeDac { *; }
-keepclasseswithmembernames class * {
    native <methods>;
}
