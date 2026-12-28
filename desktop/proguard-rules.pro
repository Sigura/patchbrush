# ONNX Runtime's native library finds its Java classes, fields and methods by name.
-keep class ai.onnxruntime.** { *; }
# Fp16Conversions calls MethodHandle.invokeExact, whose signature ProGuard can't match; it is not used for MI-GAN's float32 model.
-dontwarn ai.onnxruntime.platform.Fp16Conversions
# Specialising okio's return types made JvmSystemFileSystem.source fail verification, so the settings store couldn't open.
-keep class okio.** { *; }
