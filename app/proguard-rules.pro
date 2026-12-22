-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keep class com.dobong.teco.MainActivity$AndroidBridge { *; }
-keep class com.dobong.teco.ServerEndpointConfig { *; }
-keep class com.dobong.teco.FacilityInfo { *; }
-keep class com.dobong.teco.PingResult { *; }
-keep class com.dobong.teco.BookingVerificationResult { *; }
-keep class com.dobong.teco.AvailableSlotsResult { *; }
-keep class com.dobong.teco.CalendarDayState { *; }
-keep class com.dobong.teco.AccountSecretStatus { *; }
-keep class com.dobong.teco.RuntimePolicySnapshot { *; }
-keep class com.dobong.teco.NetworkStateSnapshot { *; }
-keep class com.dobong.teco.AgentSwarmConfig { *; }
-keep class com.dobong.teco.AgentWorkerSnapshot { *; }
-keep class com.dobong.teco.AgentSwarmSnapshot { *; }
-keep class com.dobong.teco.PreWarmSessionOutcome { *; }
-keep class com.dobong.teco.PreWarmConflictWarning { *; }
-keep class com.dobong.teco.PreWarmSyncSummary { *; }
-keepattributes *Annotation*
