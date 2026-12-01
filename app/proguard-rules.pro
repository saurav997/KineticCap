# Keep ONNX Runtime JNI classes
-keep class ai.onnxruntime.** { *; }
# Keep optional dynamic MediaPipe Pose Landmarker bridge if added by downstream builds
-dontwarn com.google.mediapipe.**
