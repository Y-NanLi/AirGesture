# 隔空手势 AirGesture

用**前置摄像头**识别手部动作，把「滑动 / 返回 / 音量」等操作注入系统，手机立在支架上就能隔空操作。

识别全部在本地完成（MediaPipe HandLandmarker，21 个手部关键点），画面不落盘、不上传。注入通道有三条，会自动按可用性降级：

| 通道 | 前提 | 延迟 | 说明 |
|---|---|---|---|
| LSPosed（system_server 注入） | 已 root + LSPosed，作用域勾「系统框架」 | 最低 | 通过 `injectInputEvent` 直接进系统输入管线 |
| Root 直连 | 已 root，授权 su | 中（每次启一个 shell） | `su -c input swipe/keyevent`，不配 LSPosed 也能用 |
| 无障碍服务 | 无需 root | 中 | `dispatchGesture` + `performGlobalAction`，部分银行 App 会检测无障碍 |

## 三种识别方式

在 App 顶部「识别方式」里切换，手势绑定列表会跟着只显示当前方式用得上的那几条。

### 1. 位移滑动

张开手掌在镜头前平移，按位移方向判定。触发距离可调（默认 0.12，越小越灵敏）。

- 张开手掌 · 上滑 / 下滑 / 左滑 / 右滑
- 握拳 · 保持约 0.7 秒

### 2. 手掌翻转

手可以原地翻，不用平移。用「食指根到小指根」与「手腕到中指根」两个向量的叉积判断手心 / 手背朝向，与手掌在画面里的旋转、位置无关；左右手符号不同，所以第一次稳定识别到的姿态直接作为基准。

- 手背翻成手心（掌心朝上翻）
- 手心翻成手背（掌心朝下翻）

判反了勾「翻转方向相反」即可。

### 3. 数字手势

先张开手掌进入待命（提示「就绪」），再比数字。待命 7 秒无操作、或手离开画面 1.2 秒自动退出，需要重新张掌。

| 手势 | 判定 | 默认动作 |
|---|---|---|
| 1 | 只伸食指 | 下滑 |
| 2 | 食指 + 中指 | 上滑 |
| 3 | 食指 + 中指 + 无名指 | 音量 - |
| 4 | 四指伸直、拇指扣进掌心 | 音量 + |

> 「张开手掌」与「4」只靠拇指区分：拇指外张算张掌待命，拇指扣住算 4。举掌待命时记得把拇指张开。

## 可绑定的动作

每个手势都能单独绑定，绑成「关闭」就不响应：

上滑、下滑、左滑、右滑、返回、回主页、最近任务、音量 +、音量 -、播放 / 暂停。

触发时可在左下角显示动作名（悬浮窗权限，可关）。

## 工程结构

```
app/src/main/java/com/anc/airgesture/
├── Cmd.kt                        # App ↔ system_server 的广播协议与动作表
├── Prefs.kt                      # 识别方式 / 阈值 / 绑定 / 提示开关
├── Controller.kt                 # 启动、停止前台服务
├── MainActivity.kt               # 权限、识别方式、绑定、灵敏度、提示设置
├── OverlayHint.kt                # 动作名悬浮提示
├── GestureTileService.kt         # 控制中心快捷开关
├── service/GestureService.kt     # 前台服务 + CameraX 取流
├── gesture/HandGestureEngine.kt  # MediaPipe + 手型判定 + 动作派发
├── gesture/SwipeTracker.kt       # 位移方向判定（纯逻辑）
├── gesture/FlipDetector.kt       # 手心 / 手背朝向与翻转事件
├── gesture/DigitGestureDetector.kt # 数字手势状态机（张掌待命 → 比数字）
├── inject/InjectRouter.kt        # 三通道路由与降级
├── inject/RemoteInjector.kt      # 仅广播通道的封装
├── a11y/InjectAccessibilityService.kt # 免 root 注入（无障碍）
└── xposed/
    ├── HookEntry.kt              # 模块入口（三个入口点，按方法名扫描重载）
    └── SystemInjector.kt         # system_server 内注入 MotionEvent / KeyEvent
```

数据流：`CameraX → MediaPipe HandLandmarker → 手势判定 → InjectRouter → (LSPosed | su | 无障碍)`。

## 构建

- JDK 17，Android SDK 34（compileSdk 34 / minSdk 29 / targetSdk 34）
- AGP 8.5.2 / Gradle 8.7 / Kotlin 1.9.24
- 在工程根目录建 `local.properties`，写 `sdk.dir=你的 Android SDK 路径`

```bash
./gradlew :app:assembleDebug
# 产物：app/build/outputs/apk/debug/app-debug.apk
```

release 版配置成用 debug 签名（自用足够）：`./gradlew :app:assembleRelease`。

## 发版（自动出 Release）

推一个 `v*` 标签，GitHub Actions 会自动编译 release APK 并生成 Release（`.github/workflows/release.yml`）。也可以在 Actions 页面手动 `Run workflow`。

本地一键发版：

```powershell
.\scripts\release.ps1              # 用当前版本号发版
.\scripts\release.ps1 -Bump patch  # 版本号自增后发版：patch / minor / major
```

脚本做的事：改 `versionCode`/`versionName` → 提交 → 打 `vX.Y.Z` → 推送；剩下交给 Actions。

## 安装与配置

1. 安装 APK，授予「相机」「通知」权限。
2. 选一条注入通道：
   - **LSPosed**：模块里启用「隔空手势」，作用域只勾「系统框架」，重启手机。
   - **Root**：首次触发手势时在 Magisk / KernelSU 里授权 su。
   - **无障碍**：点 App 里「开启无障碍」，打开「隔空手势 · 事件注入」。
3. 打开 App 点「检测」，确认当前走哪条通道。
4. 下拉控制中心 → 编辑 → 把「隔空手势」拖进开关面板，之后一键开关。
5. 小米 / HyperOS：给 App 允许自启动、设成「无省电限制」，否则服务被杀后手势会失效。

## 调试

```bash
adb logcat -s AirGesture
```

| 现象 | 排查 |
|---|---|
| 检测显示都不可用 | LSPosed 没勾「系统框架」或改完没重启；su 拿不到 uid=0；无障碍没开 |
| 已连接但屏幕没反应 | 看 logcat 里 `inject failed`；不同 ROM 注入入口不同，可对调 `InputManagerGlobal` / `InputManager` 顺序，或补 `deviceId = -1` |
| 左右方向反了 | 前置分析帧没镜像，改 `Prefs.mirrorX` 默认值 |
| 太容易误触 | 调大触发阈值，或加大 `cooldownMs` |
| 完全识别不到 | 光线太暗，或手离镜头太近；手要完整在画面内，距离 30–60cm |
| 翻转 / 数字误判 | 手指伸直度判定放宽会更容易触发；数字手势注意拇指状态 |

**安全模式**：改模块导致开机循环时，长按音量下 + 电源进 recovery 删模块，或在 LSPosed 安全模式下禁用。

## 低功耗

摄像头常开是这类应用最大的耗电项，这版按「有没有手」自动调档（参考 [7wiligh7/Air-gesture](https://github.com/7wiligh7/Air-gesture) 的思路）：

| 状态 | 相机 | 推理 | 说明 |
|---|---|---|---|
| 闲置（画面里没手） | AE 锁 5fps | 每秒 5 次 | 传感器和 CPU 都降到 1/6 |
| 活跃（看到手） | 升到全速 | 全帧率 | 手离开 2 秒退回闲置 |
| 熄屏 | 解绑相机 | 停止 | 亮屏立刻恢复 |

其他几项：

- **分析流固定 320×240**（原来跟默认分辨率走，1080p 时每帧要转一次 RGBA 大图）；MediaPipe 内部本来就缩到 224×224，给大图纯属浪费。
- **旋转交给 MediaPipe**（`ImageProcessingOptions.setRotationDegrees`），省掉每帧一次整幅 Bitmap 的旋转拷贝。
- **优先 GPU 推理**，不支持时自动回退 CPU。
- **APK 只打 arm64-v8a**，39MB → 24MB。

设置页有「低功耗」开关，默认开；关掉就全程全速（只在调试对比时用）。

## 已知限制

- 手机必须固定（支架 / 靠墙），手持时手机跟着手动，识别会废。
- 一次触发后有 650–800ms 冷却，连续操作略迟滞。
- 前台服务常占摄像头，开着就是耗电；闲置 5fps 约 1W 上下，看到手会升到全速。
- 相机重新绑定时（闲置↔活跃、熄屏↔亮屏）有约 0.3 秒空档，正好在切换瞬间做手势会漏。
- 小米系会定期自动关闭第三方无障碍服务，手势失灵时先检查无障碍开关。
- 系统 OTA 大版本升级后建议复测，反射路径可能变化。
- 指令通道是导出广播，本机其他 App 理论上也能发（个人自用可接受；严谨场景可换 AIDL + 签名校验）。

## 许可

- 手势判定思路参考 [di-dk/NoTouch](https://github.com/di-dk/NoTouch)（MIT），本工程为独立实现。
- `hand_landmarker.task` 来自 MediaPipe 官方模型（Apache-2.0）。
- 本项目代码按 MIT 使用，见 [LICENSE](LICENSE)。
