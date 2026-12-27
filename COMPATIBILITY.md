# A14 兼容矩阵

## 支持范围

| 项目 | 契约 |
| --- | --- |
| 系统 | HyperOS 1 / Android 14；运行入口要求 SDK 34 |
| APK | `tv.withaibuild.customiuizer.r14`，minSdk / targetSdk 34，`arm64-v8a` |
| Xposed | libxposed API 102 最低基线；API 101 不支持 |
| 其他平台 | Android 13 / 15 / 16、其他 MIUI / HyperOS 大版本不支持 |

较新的 compileSdk 或构建工具不会扩展运行支持范围。跨版本移植需要独立任务和 API、ROM、生命周期、资源差异证据，不维护逐文件上游 parity。

`staticScope=true`。框架需启用模块并授予目标包作用域；四类普通应用选择（状态栏颜色、去除滚动边缘效果、媒体按键、闹钟兼容）通过原生 Service 请求动态作用域，仍需框架授权。PermissionController 同时识别 AOSP 与 Google 包名，模块不能安全识别应用自绘授权说明页。

r14.23.3 起最低要求 API 102，直接使用原生 Hook 安装和 Service 能力；不维护 API 101 兼容路径。固定 ID、回调语义、类加载与生命周期边界见 [架构说明](ARCHITECTURE.md#api-102-安装与-service)。

## 证据与限制

| 证据 | 能证明的范围 |
| --- | --- |
| STATIC / SOURCE | 当前代码、配置与契约符合检查 |
| BUILD | 指定提交编译、测试、lint 或 APK 检查通过 |
| ARTIFACT | 指定哈希 ROM 样本中存在类、字段或方法签名 |
| LOG / DEVICE / RUNTIME | 指定 APK、设备、ROM 与操作下的实际路径或行为 |
| CANDIDATE | 待取证猜测，不能作为生产兼容合同 |

已有样本来自 Xiaomi 13 / fuxi、`V816.0.7.0.UMCTWXM`、Android 14。样本哈希和插件 ClassLoader 边界保存在 [ROM 资料](docs/rom-intelligence/README.md)。这些历史资料不证明当前安装 APK、其他机型或全部功能已经验收。其他框架实现仍需专项验收。

2026-10-18 新增两份 fuxi / SDK 34 离线样本：国行 `V816.0.19.0.UMCCNXM` 和台湾版
`V816.0.8.0.UMCTWXM`。SystemUI 初始化、插件创建、音量按钮、截图保存及截图相关视图生命周期的
14 个已选目标签名一致；插件 APK 与 `miui-services.jar` 的文件哈希相同。截图 APK 版本分别为
`RELEASE-1.4.113-06271450` 和 `RELEASE-1.4.122-10151355`，两者均使用
`miui.intent.TAKE_SCREENSHOT` / `IsFinished` 开始与结束广播。GuardProvider 的生产双字符串条件
在国行命中唯一 `List` 返回方法，在台湾版零命中，保留国际版禁用策略。两包同时存在地区与版本差异，
这些结果仅约束指定样本和已查目标，不代表整包或实机功能验收；原件、哈希、查询及 Smali 留在本地证据中。

## 当前功能边界

### A14 样本与能力准入

| 既有离线样本 | Launcher 分支 | 控制中心插件 |
| --- | --- | --- |
| duchamp CN、fuxi CN / TW、nuwa IN | Xiaomi WindowElement，四份 Launcher 内容相同 | 四份插件内容相同 |
| munch ID | POCO Legacy，仅路由已接入的独立功能 | 与 aurora CN 相同 |
| aurora CN | Xiaomi Legacy，4.39.14.8219 无 WindowElement | 与 munch ID 相同 |

2026-11-08 复用原 ROM Catalog / DexSQL 核对 duchamp CN、fuxi CN / TW 和 munch ID 四份 A14 样本，电池绘制与控制中心手势的所需声明逐样本匹配。已选 Launcher 定义确认 POCO 缺少 WindowElement 链，继续按实际能力分流，不增加桌面版本门禁。当时的 Feature 生成目录和安装路由一致，完整兼容性仍按各功能的私有 ABI 和设备行为核定。

小米 14 Ultra 国行 aurora CN `V816.0.15.0.UNACNXM` 的系统更新程序 8.4.7 面向 SDK 33。与另五份样本一样，清单默认启用三个[已核实的更新服务](docs/maintenance/A14_REFINEMENT_ROADMAP.md#当前维护边界)。恢复仅按当前用户和本机声明执行。

nuwa IN `V816.0.12.0.UMBINXM` 的 SystemUI、截图程序和系统服务与 fuxi TW 同包同哈希。两份 `miui-framework.jar` 的方法和字段描述符一致，但 `MiuiResolverActivity` 选定目标后的启动调用不同。区域仅用于检索，运行时仍按宿主能力判断。

控制中心手势先核对宿主 View、三处实例方法的参数 / 返回类型及状态读取合同，再统一安装；任一安装失败回滚，残留回调保持被动。手势与音量 / 外观安装的普通失败互相隔离，失败加载器不重复叠加 Hook，替换加载器重新准备。插件发现入口也要求准确的无参 `createPlugin(): Plugin`，不再把无目标安装当作成功。状态栏与控制中心的依赖准备统一解包致命异常，普通依赖不可用继续保留原生行为。

这些是选定声明与 Host 回归证据，不证明资源布局、窗口时序、主题或实机矩阵通过。资源继续按当前宿主名称和实际控件类型解析，不复用样本整数 ID。六份离线 ROM 尚缺对应候选的完整实机验收。HyperOS 3 / Android 16 仅为隔离研究参考，不参与 A14 运行准入。

- iOS Home Indicator 默认关闭。普通 SystemUI 手势条、SystemUI 横屏副手势条和 Launcher 手势条按各自的主进程与绘制合同接入。普通 SystemUI 样本包括 fuxi CN / TW、munch ID、duchamp CN、fuxi TW .7 与 xaga IN V816.0.9.0.ULOINXM。原生尺寸未就绪或 ABI 缺失时保留原生绘制。[手势指示条专项说明](docs/features/ios18-home-indicator.md)

- 动态岛在主屏横屏和竖屏均可呈现，持续系统活动统一短岛；横屏的宽度、侧边挖孔与余量合同见[动态岛说明](docs/features/island/README.md#形态位置与输入)。现有原生窗口返回 / 吸入只在已核实的正向竖屏路径生效，横屏使用普通上岛过渡。新横屏场景尚待最终同 APK 录屏与设备验收。

- Dock 的宿主安装点、两区相同 Launcher 样本与材质限制统一见 [Dock 说明](docs/features/dock/README.md)。这些静态结果不等于动画、编辑或动态壁纸已通过设备验收。
- iOS 堆叠式最近任务按完整原生 ABI 接入。Legacy 与 WindowElement 分别对接原生窗口，POCO 7603 使用属性式弹簧和原生取消、结束链。可选动画接口缺失时使用原生窗口时序，必需卡片、输入或窗口接口缺失时整项回退。7603 的调用链已有静态证据，实机矩阵待验。POCO 的独立功能范围见[进程路由](ARCHITECTURE.md#入口与进程路由)。[任务堆叠参考](docs/features/ios18-recents-reference.md)
- 音量与 Duo 已核对 fuxi CN / TW、munch ID 和 duchamp CN 的插件或 SystemUI 目标签名。场景限制见[音量参考](docs/features/ios18-motion-reference.md)与[Duo 说明](docs/features/duo-status-bar.md#图形与兼容边界2026-11-06)。
- 文件夹图标模糊在 MIUI 与 POCO 主进程分别接入。两种已核实 ABI 都沿用硬件、系统模糊和默认图标条件。文件夹展开背景有独立开关。深浅色、壁纸、主题、省电和动态切换仍见[待验项](docs/maintenance/A14_REFINEMENT_ROADMAP.md#待实机验收)。
- 2026-11-08 原件直查补核 Dock、Duo、Home Indicator 与动态岛，未复用 ROM 索引。四份 A14 原件的相关 ABI 与调用顺序可覆盖现有入口；POCO Dock 与 Launcher 原生返回上岛仍未被功能路由启用，不能因同名接口存在认定已支持。SystemUI 中的普通动态岛、Duo 和手势指示条独立判断，不受此 Launcher 边界影响。结论及实机限制见[静态复核与证据](docs/maintenance/A14_REFINEMENT_ROADMAP.md#验证与证据)。
- 隐藏输入法收回键只处理 SystemUI 当前 NavigationBarView 的返回按钮：原生图标更新成功、手势导航模式 2、IME BACK_ALT 位 1 且原生按钮可见时设为 INVISIBLE。保留原生隐藏、三键 / 两键、主页 / 最近任务、导航区域及输入法窗口布局。上述 CN / TW 样本的两字段、四方法及图标更新 Smali 一致，原生 QuickStepContract 也确认模式 2；安装前完整核对实例签名，允许同一所有者的基类实现，缺失则仅跳过本功能。该证据不覆盖所有地区 / 机型或输入法自行绘制导航按钮的实现；设备边界见[待验项](docs/maintenance/A14_REFINEMENT_ROADMAP.md#待实机验收)。
- 隐藏导航栏只覆盖主屏，原生窗口状态准备仅处理主屏导航窗口；CN / TW 样本确认 `OverviewProxyService$6.setWindowState(III)` 和唯一三参数创建方法，缺少完整合同则保留原生。光标控制沿用已授权且被框架识别的输入法进程，判断当前编辑器，不依赖 SystemUI 前台监控；应用状态自定义菜单必须与当前包 / UID / Context 用户匹配，未知或跨用户不猜测写入。待实机范围见[待验项](docs/maintenance/A14_REFINEMENT_ROADMAP.md#待实机验收)。

- 已批准的功能减法、旧偏好清理及升级兼容统一见[退役说明](docs/maintenance/A14_FEATURE_RETIREMENTS.md)；不能从单样本目标缺失外推全部 ROM 的系统能力。
- “修复动画”仅保留有证据的 SpringAnimator 路径，具体取舍见[遗留语义合同](docs/maintenance/LEGACY_SEMANTIC_CALIBRATION.md#需保留的行为)。
- 详细网速样式与原生样式的可编辑范围、存储保留及重启语义见[遗留语义合同](docs/maintenance/LEGACY_SEMANTIC_CALIBRATION.md#需保留的行为)。
- 双排状态栏的挖孔通知区域已有 Android 14 布局测量证据，电池信息重挂载已有回归覆盖。Redmi K50 Ultra 定制 ROM 的最终显示仍待该 ROM 的直接证据。[当前维护边界](docs/maintenance/A14_REFINEMENT_ROADMAP.md#当前维护边界)
- 国际版隐藏远程检测拦截且不安装该 Feature；国内版保留。旧 Global GuardProvider 查询与样本哈希见[退役说明](docs/maintenance/A14_FEATURE_RETIREMENTS.md#局部裁剪与-rom-条件)，CN / TW 新样本边界见上文；零命中不能证明其他地区目标不存在。

## 仍需专项取证

- 动态岛前台观察依赖原生 observer 的字段与事件合同；单例查询仅用于绑定时追平，查询接口缺失不会阻断后续原生事件，也不会清空已观察到的前台状态。不代表新增 ROM 已完成实机认证。

- 锁屏超时当前改资源 `config_lockScreenDisplayTimeout`，是否还需要运行期方法取决于目标 ROM；不猜测上游方法。
- 单个 fuxi 样本的缺失目标不代表全部 HyperOS 1 机型均移除同一系统能力；当前下线属于 A14 产品范围取舍，恢复需要新的完整安装链和实机证据。

涉及通知的实机验收应检查实际频道路由、重要性持久化（`mImportance` / `mUserLockedFields`）、六项扩展菜单完整可点，以及默认频道 / Hybrid 回退。状态栏和设置页改动应覆盖重附着、锁屏、配置切换、搜索导航、列表滚动与返回重进。报告具体 APK revision、开关、ROM、操作和日志；缺失项保持未验证。
