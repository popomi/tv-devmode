# TV DevMode（TV 开发者模式 & 长虹电视调试工具箱）

面向 Android TV 及老旧/深度封锁定制电视（结合长虹实战经验 [V2EX #1251745](https://www.v2ex.com/t/1251745)）的一体化轻量工具，单包体积约 60 KB，零第三方依赖。

## 核心功能

1. **局域网 Web 调试台 & 系统样本一键提取**（对应 #30/#66/#92）
   - 电视端按「1. 开启局域网调试台」，屏幕显示局域网 IP 与端口（默认 `8899`），无需 PIN，电脑浏览器直接打开即可进入。
   - 电脑浏览器打开即可使用：
     - **交互式 Web Shell 终端**（无需电视遥控器敲字）
     - **一键全量环境体检 & 导出 `.txt` 报告**（芯片方案、Android/API/补丁、SystemUI 状态、`adbb`/5555、`ChSystemService`、`init*.rc` 线索、`pm list packages -f`、`getprop`）
     - **一键流式打包下载 `tv_system_dump.zip`** 或单文件提取 `/system/framework/services.jar`、`odex/vdex`、`framework-res.apk`、`init*.rc`、`updater` 与长虹内置 APK，直接交给 AI 反编译审计
2. **一键拉起长虹隐藏 ADB（`setprop ctl.start adbb`）与 SystemUI 诊断**（对应 #60/#63/#70/#92/#102）
   - 自动尝试 `setprop ctl.start adbb`（并在失败时回退 `service.adb.tcp.port 5555` + `ctl.start adbd`）。
   - 自动检测 `5555` 端口与 `com.android.systemui` 是否存在；若检测到 SystemUI 已被删（2025 款长虹无线 ADB 永久 `unauthorized` 特征），会直接提示改走 `services.jar` / `ChSystemService` 或固件服务审计路线。
3. **长虹免 Root / 免 ADB 换桌面辅助（`ChSystemService`）**（对应 #92）
   - 自动探测 `ChSystemService`、`persist.sys.default_launcher`、`persist.sys.hotel.HomePackageName` 以及已安装的第三方桌面（如 Emotn UI `com.oversea.aslauncher`）。
   - 提供命令生成与恢复原值模板（默认先填入终端审核，提醒先通过本机 `services.jar` 核对 `IChSystemService` 方法号与参数签名）。
4. **传统无障碍自动连点版本号 & 原生设置直达**
   - 保留无障碍自动查找并连点 7 次「版本号 / Build number / 版本號碼 / OS build」，并支持直接跳转无障碍、关于设备、开发者选项、原生系统设置。

## 重要避坑提醒

- **严禁强行禁用或卸载长虹自带桌面 `CHLauncher`**：HDMI 信源切换和音画设置绑定在自带桌面上，强禁极易卡标变砖。
- **不同年份/芯片方案差异巨大**：执行 `service call` 或本地提权前，务必先用本工具拖出本机 `services.jar` 与 `tv_audit_report.txt` 核对接口。

## 低版本 Android TV 兼容性

- `minSdk 16`（Android 4.1）至 `targetSdk 34`（Android 14+），全程仅使用 API 16 兼容系统接口（规避 `StandardCharsets`、`java.nio.file`、`Process.waitFor(timeout)`、`Settings.Global` 等高版本 API 崩溃风险）。
- RSA-2048 **v1 (JAR) + v2 双签名**，兼容 Android 4.1–6.x 老盒子与 Android 7–14+ 新电视。
- 声明 `leanback`、`touchscreen`、`faketouch` 为 `required="false"`，同时注册 `LAUNCHER` 与 `LEANBACK_LAUNCHER`。
