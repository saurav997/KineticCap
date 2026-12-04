# ONNX Runtime's native code calls back into these Java classes by name.
-keep class ai.onnxruntime.** { *; }
# MediaPipe Tasks references optional classes (annotations, AutoValue) that are absent at runtime.
-dontwarn com.google.mediapipe.**
