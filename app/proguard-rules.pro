# R8 rules. Compose, DataStore, WorkManager and Health Connect ship their own.

# JNA finds these classes, their fields and their methods by name.
-keep class com.sun.jna.** { *; }
-keep class com.gabrieli2806.gring.core.** { *; }
-dontwarn java.awt.**
