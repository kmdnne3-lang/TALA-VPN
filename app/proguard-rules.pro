# SPDX-License-Identifier: AGPL-3.0-or-later
# Copyright (C) 2026 TALA VPN contributors
#
# Release builds keep minification disabled (safe default). Rules below
# only matter if minification is ever enabled.

# kotlinx.serialization: keep serializers of engine/config models.
-keepclassmembers class com.tala.vpn.core.model.** {
    *** Companion;
}
-keepclasseswithmembers class com.tala.vpn.core.model.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Native engine cores resolve symbols by name in the extracted lib dir;
# nothing to keep, but JNI glue classes must survive.
-keep class com.tala.vpn.vpn.** { *; }
-keep class com.tala.vpn.aether.** { *; }
-keep class com.tala.vpn.xray.** { *; }
