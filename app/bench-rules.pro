# The bench build asks Ink how long each pen sample took, through a method Ink never calls itself.
-keepnames class androidx.ink.authoring.InProgressShapesView
-keepclassmembers class androidx.ink.authoring.InProgressShapesView {
    public void setLatencyDataCallback(androidx.ink.authoring.latency.LatencyDataCallback);
}
-keep class androidx.ink.authoring.latency.LatencyDataCallback { *; }
