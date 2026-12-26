# 声明式工具注解在部分构建路径下由反射读取，必须保留。
-keep @interface io.github.devicebridge.core.DeviceTool
-keep @interface io.github.devicebridge.core.DeviceParam
-keep @interface io.github.devicebridge.core.InjectDeviceContext
-keep @interface io.github.devicebridge.core.DeviceToolSet
-keepclassmembers class * {
    @io.github.devicebridge.core.DeviceTool <methods>;
    @io.github.devicebridge.core.DeviceParam <fields>;
}

# KSP 生成的静态注册表由 DeviceTools 按类名查找。
-keep class io.github.devicebridge.generated.GeneratedDeviceTools { public *; }

# 可选的通知监听服务：宿主若声明了它，必须保留构造入口。
-keep class io.github.devicebridge.android.providers.NotificationCaptureService { public <init>(); }
