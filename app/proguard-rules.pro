# مكتبة ONNX تصل إلى أصنافها من كود C++ بأسمائها.
-keep class ai.onnxruntime.* { *; }
# يشغّله Shizuku باسمه في عملية أخرى.
-keep class app.harf.launcher.ShellService { <init>(); }
# يناديه النظام من كود C++، وأصله في النظام لا في التطبيق.
-keep class app.harf.launcher.LightUnder { *; }
-dontwarn android.view.CompositionSamplingListener
