# PhoneUse V2

PhoneUse V2 是一个运行在 **Android 15+（API 35）** 端侧的通用手机 Agent。它通过**可信独立副屏**在不抢占主屏焦点和输入法的前提下执行多应用、多阶段任务，并将实时画面投射到可拖拽悬浮窗中供用户监督、暂停或接管。（api密钥已废弃，可直接替换为你自己的进行测试）

用 Android Studio 打开包含 `settings.gradle` 和 `gradlew.bat` 的项目根目录即可，默认构建 V2（当前版本 `2.0.16`）。本机工作区保留 V1（`prototype/`）及历史研究资料，独立源码包仅包含 V2 工程和配套脚本。

<p align="center">
  <img src="docs/demo.gif" width="320" alt="PhoneUse V2 副屏并行演示（前 1 分钟 3.5x 加速预览）" />
</p>
<p align="center">
  <sub>主屏正常刷微信、打拼音，悬浮窗内可见独立副屏同步操作 B 站（前 1 分钟 3.5x 加速预览）</sub>
</p>

---

## Agent 整体架构

整个任务循环运行在 Android 端 Kotlin 协程内（不依赖 PC 常驻推理服务），仅在需要推理时请求云端模型（DeepSeek）。

```text
+-------------------------------------------------------------------+
|  用户控制台 (Console) / 悬浮监测窗 (Monitor) / 通知栏控制          |
|  · 自然语言指令输入 · 自动授权开关 · 暂停/继续/停止/移到主屏并停止  |
+---------------------------------+---------------------------------+
                                  |
                                  v
+-------------------------------------------------------------------+
|  会话与生命周期层 (Session.kt / TaskStore.kt / ModelVault.kt)      |
|  · Instrumentation + UiAutomation 托管会话                         |
|  · Android Keystore AES-GCM 加密保存模型凭据、对话与 24h 检查点    |
|  · 锁屏/主屏同包冲突接管 · 异常捕获 (Exception + LinkageError)     |
|  · 停止时中断在途 HTTP socket 并异步清理副屏残留任务               |
+---------------------------------+---------------------------------+
                                  |
                                  v
+-------------------------------------------------------------------+
|  意图规划与阶段绑定层                                               |
|  (Registry.kt / IntentPlanner.kt / PlanBinding.kt)                |
|  · 扫描可见桌面入口，短引号内容本地替换为 REF 占位符                |
|  · DeepSeek Pro 拆解多阶段目标、策略假设与 criteria 验收清单        |
|  · 独立审查 (READY / REPLAN / ASK / BLOCK)，最多 3 轮              |
|  · 优先绑定本机专用适配 (LOOKUP)，其余统一走通用视觉执行器 (TASK)  |
+---------------------------------+---------------------------------+
                                  |
                                  v
+-------------------------------------------------------------------+
|  多模态执行闭环 (ScreenLoop.kt / Navigator.kt)                     |
|                                                                   |
|   [观察] 副屏实时帧 (480x800) + UiAutomation 无障碍控件树          |
|     |                                                             |
|   [决策] VisualDecision (截图直决, Flash)                          |
|          + 按需回退 Perception / ScreenDecisions (Pro) /           |
|            ControlMenu 本地唯一匹配                                |
|     |                                                             |
|   [派发] 执行前稳定性/权限/只读/输入来源双重校验                   |
|          -> 原生节点 ACTION_CLICK/SET_TEXT 或副屏坐标/返回注入      |
|     |                                                             |
|   [核验] OutcomeReview + ButtonVision (图标高亮/前后帧对照)        |
|          + PageEvidence (时间选择器/闹钟行) + CollectionProof       |
|          -> 唯一写入 ProgressBoard (按 G 编号记录成果与待核实名额)  |
|     |                                                             |
|   [恢复] ObservationPolicy 分类恢复 (定位/变化/边界/无效果/格式)   |
+-------------------------------------------------------------------+
```

### 核心模块职责

- **规划与意图审查**：`Registry` 读取当前用户可见桌面入口，`IntentPlanner` 由 `deepseek-v4-pro` 产出阶段计划与可独立核实的 `criteria`（支持 `count`、`newOnly`、`all`），再经独立审查避免拆错或遗漏；`PlanBinding` 根据本机组件元数据决定走专用检索（`MobileTools` / `InspectTools` / `ToolLoop`）还是通用视觉页面（`ScreenLoop`）。
- **视觉优先的多模态执行环**：`ScreenLoop` 将每轮执行拆分为 `observeRound` → `prepareMenu` → `planRound` → `resolveAction` → `dispatchPoint` / `dispatchStandard` / `performStandard`（保持每个 DEX 方法寄存器远低于 ART/D8 易出错阈值，当前最大 `ScreenLoop*` 方法为 85 个寄存器）。默认由 `deepseek-flash` 看截图直接给出动作和千分坐标；遇到复杂歧义、连续失败或格式异常时，再调用 `Perception`（整屏/局部控件解析）与 `ScreenDecisions`（`deepseek-v4-pro` 全局规划与重评）。
- **原生与视觉协同校验**：
  - 普通工具栏与按钮（如 B 站点赞/收藏）通过 `Projection.conflicting` / `view.buttons` 防止视觉落点漂移到相邻按钮。
  - 时间/日期选择器（`pickerUi`）直接走视觉 `POINT` 点击表盘数字、日期与时分字段，同时按分句与阶段作用域提取目标闹钟时间（`AlarmTime.choices` + `Navigator.chain`），避免多阶段长任务跨阶段关键词误杀，并保留保存前的 `picker.fuse` + `allowCommit` / `permit` 时间核对。
  - 文本输入通过 `Projection.input(allowedInput, value)` 限制在已核准的 `goal` / `objective` / `success` / `criteria.description` 子串内，既支持间接引语（如规划出的短信正文），也拒绝来自屏幕的未受信任文本注入。
- **证据驱动验收与进度账本**：`ProgressBoard` 维护带 `G` 编号的目标进度、已核实对象和未核实动作名额。`ButtonVision` 结合图标区域像素采样与前后帧局部放大图区分“原本已选”与“本次新增”；`CollectionProof` 校验多屏列表的首尾边界、连续重叠与总数，防止读半截就宣称完成；`PageEvidence` 负责时间选择器表头与闹钟开关的同一条目关联。
- **安全边界与自动授权**：「自动授权」默认关闭；开启后自动放行 V2 现有能力的内部确认与追加预算请求，但**禁止操作列表（支付/登录/密码/验证码/转账等）、当前应用归属检查、系统权限以及主屏冲突接管检查**仍强制生效。关闭开关会立即暂停当前任务。
- **快速中止与清理**：`DeepSeek.send` 在协程取消时立即 `conn.disconnect()` 中断阻塞请求；点击「停止」后立即重置界面状态，并由后台 `cleanupJob` 调用 `Navigator.abandon()` 清理副屏残留任务并释放副屏；下一次启动任务时会先等待清理收尾，避免旧循环或残留窗口阻塞后续任务。

更详细的演进记录与设计说明见 [prototype-v2/README.md](prototype-v2/README.md) 和 [prototype-v2/LONG_TASKS.md](prototype-v2/LONG_TASKS.md)。

---

## 可见副屏技术路线

PhoneUse V2 不直接在主屏抢占用户输入，而是采用**“后台隔离执行 + 前台悬浮可见”**的可信虚拟副屏方案（`Session.kt` / `Monitor.kt` / `Navigator.kt`）：

1. **创建可信独立副屏**
   - 在 `Instrumentation` 会话中通过 `UiAutomation.adoptShellPermissionIdentity("android.permission.ADD_TRUSTED_DISPLAY")` 临时借用权限，调用 `DisplayManager.createVirtualDisplay("PhoneUse V2", 480, 800, 240, output.surface, 82955)` 创建副屏，并在 `finally` 中立即释放 shell 身份。
   - 创建后强制校验 `displayId > 0` 且标志位满足 `screen.flags and 6272 == 6272`（可信、独立焦点、禁止抢占主屏顶层焦点、自有内容/呈现等隔离属性），确保副屏应用与输入法不会抢走主屏焦点。
   - 空闲或任务结束后释放副屏并写入 `session.idle`；下次执行时自动重建。

2. **实时画面采集与悬浮监测窗**
   - 使用 `ImageReader(480, 800, RGBA_8888, 3)` 作为 `VirtualDisplay` 的输出 `Surface`，在主线程 `Handler` 回调中通过 `acquireLatestImage()` 更新最新帧 `last: Bitmap?`。
   - `Monitor` 使用 `TYPE_APPLICATION_OVERLAY` + `FLAG_NOT_FOCUSABLE` + `FLAG_SECURE` 创建可拖拽悬浮窗，实时显示副屏缩略画面与当前步骤状态，并提供**收起 / 返回 / 暂停 / 停止 / 移到主屏并停止**等按钮；同时注册 `ACTION_SCREEN_OFF` 监听锁屏立即暂停并隐藏画面。

3. **按 `displayId` 隔离的观察与输入**
   - **任务启动**：通过 `am start -W --display <id> ...` 将目标应用直接启动到副屏，并以 `dumpsys activity activities` 持续校验任务归属。
   - **窗口观察**：通过 `ui.windowsOnAllDisplays[id]` 仅遍历副屏最上层 `TYPE_APPLICATION` 窗口（排除输入法窗口），并在派发前校验 `windowId`、`taskId`、`packageName`、`layered` 和 `keyboard` 未发生变化。
   - **动作注入**：优先使用绑定到具体 `AccessibilityNodeInfo` 的 `ACTION_CLICK` / `ACTION_SET_TEXT`；需要坐标或返回键时，通过 `input -d <id> tap / swipe / keyevent BACK` 精准投递到副屏，不会影响主屏。

4. **主副屏冲突检测与窗口移交**
   - 每次检查和派发前都会通过 `Navigator.onMain(pkg)` 检测用户是否正在主屏使用同一应用；若发生冲突则抛出 `SameApp`，由 `Session` 暂停并让行，避免双端同时操作同一账号数据。
   - 若目标应用已在主屏后台（不可见且栈内纯净），经确认后可通过 `am display move-stack <tid> <id>` 移入副屏复用；用户点击「移到主屏并停止」时则反向移回 `Display #0` 并等待副屏清空后释放。

5. **任务结束与残留清理**
   - 区分“本次新建任务”（`created`）与“借用的已有任务”（`owned`）：正常结束只关闭新建任务；用户主动停止时，`Navigator.abandon()` 会先将借用任务移回主屏，再移除副屏上的自建及残留任务并轮询确认清空，绝不误操作 `Display #0`。

6. **权限前提**
   - `ADD_TRUSTED_DISPLAY` 与 `UiAutomation` 依赖 ADB 拉起 `Instrumentation` 会话，具体权限清单和真机落地方式见下文。

---

## 设备权限

V2 的能力拆成两块：APK 自己声明的权限，以及开发阶段通过 ADB 会话临时借用的 Shell 能力。

**APK 清单权限**（[app/src/main/AndroidManifest.xml](app/src/main/AndroidManifest.xml)、[prototype-v2/agent.xml](prototype-v2/agent.xml)）：

| 权限 / 声明 | 实际用途 |
| --- | --- |
| `INTERNET` | 端侧直连 DeepSeek API。 |
| `SYSTEM_ALERT_WINDOW` | 悬浮监测窗（`TYPE_APPLICATION_OVERLAY` + `FLAG_NOT_FOCUSABLE` + `FLAG_SECURE`）和单步授权卡片。 |
| `POST_NOTIFICATIONS` | 常驻任务通知；系统设置等受保护页面可能隐藏浮窗，通知栏承担兜底的「停止任务」入口。 |
| `<queries>`（`MAIN` / `LAUNCHER`） | 只扫描当前用户可见的桌面入口，不申请 `QUERY_ALL_PACKAGES`。 |
| `AndroidKeyStore` + `allowBackup="false"` | AES-GCM 加密存放 API 密钥、对话和 24h 检查点，不碰外部存储，不参与系统备份。 |

**当前开发版借用的调试能力（普通 APK 拿不到）**：

- `am instrument -w dev.phoneuse.v2.agent/demo.Session` 拉起 `Instrumentation` + `UiAutomation`，用于按 `displayId` 枚举副屏窗口树（`windowsOnAllDisplays`）及执行节点级 `ACTION_CLICK` / `ACTION_SET_TEXT`。
- 建屏瞬间通过 `adoptShellPermissionIdentity` 借用 `ADD_TRUSTED_DISPLAY`，`createVirtualDisplay` 返回后在 `finally` 里立刻释放。
- `UiAutomation.executeShellCommand` 实际只调用 5 类命令：`dumpsys activity activities`（核对主副屏任务归属）、`am start -W --display <id>`（副屏拉起应用）、`am display move-stack <tid> <id|0>`（移入后台任务或交回主屏）、`am stack remove <tid>`（清理副屏自建/残留任务）、`input -d <id>`（副屏定向点击、滑动和返回）。

即便开启「自动授权」，支付、转账、登录、密码、验证码等敏感动作仍会在本地硬拦截；主屏打开同一应用时副屏立刻暂停让行（`SameApp`）；锁屏（`ACTION_SCREEN_OFF`）立即暂停并清屏；点击停止会直接中断在途 HTTP socket 并作废迟到响应。

---

## 在普通用户手机上怎么落地

先把硬限制说透：Android 15+ 在 `DisplayManagerService` 和 `ActivityTaskSupervisor` 里分别校验了 `ADD_TRUSTED_DISPLAY` 与非可信屏启动第三方 Activity。**普通安装版即便给了悬浮窗和无障碍权限，也拿不到可信副屏和顶层焦点隔离**；用户直接点桌面图标只能打开控制台。

要在真实用户手机上落地，工程上实际就三条路：

1. **进阶用户 / 极客版（现在就能脱离电脑）**：用 Android 11+ 原生**无线调试**做本机 Shell 授权（Shizuku 路线）。用户在手机上配对一次就能复用 V2 现有的可信副屏和定向注入，不需要一直连着 PC。代价是必须开开发者选项，手机重启后需要重新激活，国内厂商 ROM 的后台查杀也要单独兜底。
2. **大众普通安装版（放弃同机后台并行）**：不碰调试权限就不要强行做虚拟副屏。目标应用如果开放了 [Android AppFunctions](https://developer.android.com/ai/appfunctions) 或公开接口，直接走接口；没有接口的第三方应用，老老实实走主屏前台执行，用户一碰屏幕或切到同应用立刻让行，靠浮窗和通知栏随时止停。另外，Google Play 对用无障碍 API 自主规划和执行的通用 Agent 管得很严，上架前必须按目标分发渠道单独过审。
3. **OEM / 厂商预装合作（唯一能把“无感副屏并行”做到消费级的路）**：走系统签名或平台特权角色（类似 Android Companion App Streaming 的权限模型），把 `ADD_TRUSTED_DISPLAY`、跨屏启动和焦点隔离合法化。

另外有三个真机上还没跨过的工程坑：一是绝大多数第三方应用（如微信）没有同账号并发保证，默认只能用户优先让行；二是系统设置等页面会隐藏浮窗，必须保证常驻通知止停可用；三是当前 `ImageReader` 转 `Bitmap` 只是原型写法，真机长跑需要换 GPU 共享纹理/零拷贝来压功耗和发热。

---

## 技术选型

以下关键设计基于对 `scrcpy`（v5.2）、`uiautomator2`、`Mika`、`Open-AutoGLM` 源码的拆解，以及在 Android 15（API 35）和 Android 17（API 37）镜像上的多轮对照实测：

- **独立 `VirtualDisplay`（480×800, 240 dpi），不用 Android 17 App Bubbles 或分屏**
  在 Android 17 同镜像实测中，App Bubble 和主屏都在 `Display 0`，展开就抢主屏焦点并收起软键盘，收起后同样坐标直接点穿到底层应用。换成独立副屏后，API 35/37 共 24 轮双屏交叠手势里主副屏事件全部完整，没有 `CANCEL` 也没有失焦。分辨率和密度固定在 `480×800 / 240 dpi`（逻辑宽 320 dp），不采用 `uiautomator2` 默认 `dpi=0` 的自动缩放，避免不同主屏比例把应用布局缩变形。

- **建屏掩码用 `82955`（公开 B），读回必查 `flags & 6272 == 6272`**
  - 私有屏 `82954` 在 Android 15 上会被 `AccessibilityManagerService.isValidDisplay` 过滤掉，UiAutomation 枚举结果是 `0` 个窗口，没法做控件级读写。
  - 去掉 `STEAL_TOP_FOCUS_DISABLED`（`17419`）后，副屏刚启动应用就会把主屏焦点抢走、Gboard 直接收起。
  - 公开 B（`PUBLIC | OWN_CONTENT_ONLY | PRESENTATION | TRUSTED | OWN_FOCUS | STEAL_TOP_FOCUS_DISABLED`）在 4 轮中文拼音候选实测中，主屏候选区像素零变化，同时副屏完成了中文写入、读回和清空。退出时没有默认加 `DESTROY_CONTENT_ON_REMOVAL`，而是由 `Navigator` 区分自建任务和借用任务分别清理，避免误毁用户原有任务。

- **输入走绑定节点的 `ACTION_SET_TEXT` + 逐字读回，禁切输入法、禁碰剪贴板**
  `Open-AutoGLM` 切换默认 IME 会直接打断主屏打字，碰剪贴板会覆盖用户复制的内容；`Mika` 读回时做 NFKC 并忽略空格容易把“甲 乙”和“甲乙”当成一致。V2 绑定目标窗口和唯一编辑框直接 `ACTION_SET_TEXT`（支持不预点击写入），再按原字符串核对。

- **视觉直决 + 原生控件防呆 + 独立验收，不做纯视觉也不做纯控件树**
  - 纯控件树在时钟表盘、日期选择器、自绘图标上经常错位或丢节点；纯视觉在密集工具栏容易点偏到相邻按钮。所以普通页面保留 `Projection.conflicting` 拦截落点漂移，时间/日期选择器（`pickerUi`）直接走视觉坐标并核对表头证据。
  - 拆解 `scrcpy`、`Open-AutoGLM`、`uiautomator2`、`Mika` 源码时踩到的典型坑也全部做了硬约束：派发前重查窗口/包/坐标尺寸防止同尺寸换页误点；写操作不做传输层自动重放，结果未知时只读回不盲重试；模型输出残缺或非法时按协议错误处理，绝不包装成 `finish`；状态变更必须过独立的 `OutcomeReview` / `ButtonVision` / `CollectionProof` 验收。

- **端侧 Kotlin 协程 + 双档模型分工**
  执行闭环和加密检查点全部留在 Android 端，不依赖 PC 常驻脚本。`deepseek-flash` 跑高频截图决策和视觉验收，`deepseek-v4-pro` 只在意图拆解、独立审查和异常重评时介入，控制延迟和开销；同时把 `ScreenLoop` 拆成低寄存器子方法（最大 85 寄存器），避开 ART/D8 高寄存器方法触发 `VerifyError` 的问题。

- **预览与执行生命周期解耦**
  移除 `VirtualDisplay` 的输出 `Surface` 等同于关屏，所以浮窗收起时只停 UI 渲染，`ImageReader` 保持消费并只留最新一帧，恢复展开不会黑屏也不会卡旧图。

---

## 目录

| 模块 | 说明 |
| --- | --- |
| `app` | Agent 应用与会话清单，包名 `dev.phoneuse.v2.agent`。Gradle 的 `main` 源集直接复用 `prototype-v2/src` 与 `prototype-v2/res`，避免维护两份执行逻辑。 |
| `pad` | 本地便签，包名 `dev.phoneuse.v2.pad`。用于验证跨应用操作与本机数据读写，另保留原有会话测试入口。 |
| `prototype-v2` | [V2 设计与原型入口](prototype-v2/README.md)，含 Kotlin 核心源码与离线回归测试（`tests/run.ps1`）。 |
| `prototype` | 未修改的 V1，不参与 Gradle 构建。 |
| `tools` | Windows 安装入口及支持设备选择的 PowerShell 部署脚本。 |

### `prototype-v2/src/` 关键文件

| 文件 | 作用 |
| --- | --- |
| `Session.kt` / `Monitor.kt` / `Views.kt` | 调试会话生命周期、可信副屏管理、悬浮窗与控制台 UI |
| `Navigator.kt` | 副屏任务归属校验、启动、移屏、输入注入与清理 (`abandon` / `cleanup`) |
| `Registry.kt` / `IntentPlanner.kt` / `PlanBinding.kt` | 桌面入口目录、意图拆解、独立审查与执行路径绑定 |
| `ScreenLoop.kt` | 通用页面多模态执行闭环（已按阶段拆分为低寄存器方法） |
| `VisualDecision.kt` / `Perception.kt` / `ScreenDecisions.kt` / `ControlMenu.kt` | 截图直决、控件解析、路线规划与本机候选绑定 |
| `Projection.kt` / `PageEvidence.kt` / `StateEvidence.kt` / `CollectionProof.kt` / `OutcomeReview.kt` | 坐标/按钮冲突校验、输入白名单、状态采样、列表边界与独立验收 |
| `ProgressBoard.kt` / `BoardCodec.kt` / `ObservationPolicy.kt` / `ExecutionPolicy.kt` | 目标进度账本、检查点序列化、分类恢复与审批深度策略 |
| `DeepSeek.kt` / `ModelVault.kt` / `TaskStore.kt` / `Approval.kt` | 模型请求与取消中断、Keystore 加密存储、历史裁剪与安全护栏 |

---

## 构建与测试

使用 Android Studio 自带 JDK 或兼容的 JDK 17–25，安装 SDK Platform 36、Build Tools 36.0.0 和 Platform-Tools。Gradle Wrapper 9.1.0、Android Gradle Plugin 9.0.1 和内置 Kotlin 已在工程内配置。`local.properties` 仅记录本机 SDK 路径，换电脑由 Android Studio 重新生成。

**离线回归测试**（覆盖状态判断、新增计数、列表边界、自动授权、输入校验等 55 组检查）：

```powershell
.\prototype-v2\tests\run.ps1
```

**打包构建**：

```powershell
.\gradlew.bat emulatorZip
```

macOS / Linux 可用 `sh gradlew emulatorZip`。输出如下：

- `build/distributions/PhoneUse-V2-Emulator.zip`：可分发到其他电脑的模拟器安装包（不含私钥和个人凭据）。
- `build/phoneuse/`：本机部署目录（`agent.apk`、`pad.apk`、安装脚本与说明）。
- 仅构建 APK 可执行 `.\gradlew.bat :app:assembleDebug :pad:assembleDebug`，产物位于各模块 `build/outputs/apk/debug/`。

---

## 部署与启动

完整步骤见 [模拟器安装说明](tools/INSTALL.md)。

- **首次安装或代码更新后覆盖安装**：先在 Device Manager 启动 Android 15+ 模拟器（确保无运行中的 V2 会话），再双击 `build/phoneuse/Install-PhoneUse.cmd` 或运行：
  ```powershell
  adb devices
  .\tools\Install-PhoneUse.ps1 -Serial emulator-5554
  ```
  只安装加 `-InstallOnly`，仅启动加 `-StartOnly`，重配模型密钥加 `-Configure`。首次启动时通过终端安全提示注入 DeepSeek API 密钥（由模拟器 Android Keystore 加密保存）。
- **本机日常启动**：安装完成后可直接双击 `Start-PhoneUse-V2.cmd` 启动原开发机并拉起会话（注意：该脚本在应用已存在时会跳过安装，升级新 APK 请使用 `Install-PhoneUse.cmd`）。

---

## 签名与密钥

本机存在 `prototype-v2/build-local/debug.p12` 时，Gradle 调试构建会自动复用它，以便同签名覆盖升级。其他电脑首次构建会使用各自的 Android 调试证书；跨电脑升级同一台模拟器时必须保持签名一致。

不要分发私钥、`build-local/`、`local.properties`、API 凭据或运行日志。默认仅打包调试版本，未配置商店发布签名。
