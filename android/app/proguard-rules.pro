# JNI entry points are resolved by name at runtime, so they must never be renamed
# or removed by R8.
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}

-keep class com.stlyz.jaenal.NativeTerminal { *; }
