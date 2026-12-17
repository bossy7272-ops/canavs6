# Keep JavascriptInterface bridge methods intact
-keepattributes *Annotation*
-keepclassmembers class com.ledgerlink.canvasfield.bzwdlxosve2pgpeoc4wq.MainActivity$CanvasAndroidBridge {
    @android.webkit.JavascriptInterface <methods>;
}
