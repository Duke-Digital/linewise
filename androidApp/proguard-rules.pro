# PdfBox-Android references an optional JPEG 2000 decoder that is not bundled.
-dontwarn com.gemalto.jp2.JP2Decoder

# sherpa-onnx (speech recognition and the natural voices) reads its config objects from native code by class and
# field name (JNI GetFieldID with full signatures), so none of its classes or members may be renamed or removed.
-keep class com.k2fsa.sherpa.onnx.** { *; }

# ML Kit (OCR of scanned pages) finds its parts through ComponentRegistrar classes named only in manifest
# meta-data, which R8 does not follow: without this it removes them and TextRecognition.getClient fails.
-keep class * implements com.google.firebase.components.ComponentRegistrar { <init>(); }
