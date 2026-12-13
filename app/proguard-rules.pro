# Garmin Connect IQ Mobile SDK (the Journey watch app). Its AAR ships no keep rules; Garmin Connect binds its service
# and exchanges its parcelables and serialised messages by class name, so keep it whole.
-keep class com.garmin.** { *; }
-keep interface com.garmin.** { *; }
-dontwarn com.garmin.**
