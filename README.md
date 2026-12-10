# TV DevMode（TV 开发者模式助手）

用于在 Android TV / 老旧安卓电视盒子上辅助打开“开发者选项”：

1. 打开**无障碍设置**并启用「自动点击版本号」服务。
2. 打开**关于设备**页面，自动滚动查找“版本号 / Build number / 版本號碼 / Android TV OS build”并连续点击 7 次。
3. 开启后可通过按钮直接进入**开发者选项**（即使部分电视厂商隐藏了设置菜单入口）。

## 兼容性设计

- `minSdk 16`（Android 4.1）到 `targetSdk 34`（Android 14+），无任何第三方 / AndroidX 依赖，纯系统原生 API。
- 同时启用 **v1 (JAR)** 与 **v2** RSA-2048 签名，兼容 Android 4.1–6.x 老电视及 Android 7–14+ 新电视。
- 声明 `android.software.leanback` 与 `android.hardware.touchscreen` 为 `required="false"`，同时注册 `LAUNCHER` 与 `LEANBACK_LAUNCHER`，适配原生 Android TV 桌面及国内定制电视桌面。
- 遥控器方向键高对比焦点高亮、`ScrollView` 防裁切布局，适配低分辨率（480p/720p）与高 DPI 电视屏。
