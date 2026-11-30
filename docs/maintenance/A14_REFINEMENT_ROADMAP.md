# A14 当前精修状态

本页只保留当前决定、未决问题和证据入口。功能合同见[专题目录](../README.md)，支持范围见[兼容矩阵](../../COMPATIBILITY.md)，发行身份与恢复规则见 [RELEASE](../RELEASE.md)。历史候选、阶段计划和已替代结论由 Git 保存，不作为现行约束。


## r14.27.9 维护范围

本轮覆盖自动定位的偏好快照与延迟关闭任务身份、DECK 的横屏窗口交接及卡片投影、Dock 模糊重挂载、动态岛吸入和原生样式所有权。更新验证按 [发布冒烟](../TESTING.md#发布冒烟) 选择实际受影响的宿主路径。正式发行身份统一见 [RELEASE](../RELEASE.md#当前正式版本)。

[#118](https://github.com/thetvplus/customiuizer-a14/issues/118) 已关闭，DECK 首帧、持续横屏、完整窗口交接及动态岛视觉验收转到本页的[待实机验收](#待实机验收)。蜂窝实网、媒体与窗口组合、Dock 偶发闪现及可比的长期资源成本仍需对应场景。

r14.27.7 正式 APK 已通过最近任务卡片打开与返回冒烟。Launcher 8604 的 90° 系统窗口在手势进行中和松手后均有真实横屏状态，从卡片打开后回到测试任务，随后窗口恢复竖屏。该场景只覆盖任务与窗口状态，DECK 特有首帧、回填、取消后的资源归还及持续横屏应用的再次打开仍待验证。动态岛通知对照未观察到原生通知内容，接管与视觉验收继续待验。

r14.27.9 的 309 试用包经受控重建确认 SystemUI 加载 API 102。离线任务能从竖屏和以原生 90° 窗口进入的最近任务打开，宿主 PID 保持稳定，回桌面前后 Dock 节点可见。持续手势中实测窗口维持 90°，DECK 卡片入口和开卡后的持续横屏状态仍待验。通知对照缺少可见原生通知，音量窗口状态也有待确认。试用偏好、音量和旋转设置已恢复。

## Apple 界面核心接入（2026-11-08）

- 指定的 16 Pro 灵动岛、Duo 三合一、SE3 全覆盖 Dock、7 Plus iOS12 中央音量框及 iOS10 五圆点已完成静态核心提取与当前源码对照。[接入参考](../features/apple-ui-core-reference.md)维护版本、链路、数据/窗口所有权和互斥约束，原件函数与小资源私有留存。
- Duo 已补实际 SwiftUI body / 布局 witness 和同构建原始资源，SE3 已补设备枚举/尺寸匹配/跳转表，iOS12 四份旧编码图形已解码；旧辅助 C 的截断保留原标记。源码、原字节与资源校验通过，不外推原机或 A14 像素/性能验收。
- 中央 HUD 已接入既有音量开关下的样式选择，缺省仍为侧条；五圆点为独立、默认关闭的蜂窝选项，Duo 优先。首页四入口、旧键/默认值与备份格式不变。下表区分实际消费者和研究边界，不把源文件、静态 ABI 或 Host 通过当作设备通过。

### 11 条研究链与消费者差异（2026-11-09）

| 研究链 | A14 实际消费者与实现状态 | 尚未迁移或验证的边界 |
| --- | --- | --- |
| Recents / 22G100 | 部分实现：`IosRecentsDeckHooks`、Deck 几何/运动/窗口交接，原生任务与 Surface 生命周期 | 完整 UIKit 转场、横屏持续 HOLD 与首个合成帧仍待对应设备验收 |
| Home Indicator / 22G100 | 部分实现：`HomeIndicatorHooks` 消费几何、颜色和普通手势栏原生动画 | 独立教程/控制中心宿主及完整显隐/唤回/窗口归属协议保留原生 |
| Media Player / 22G100 | iOS 媒体卡片呈现已退役，通知栏采用系统原生卡片 | [功能退役记录](A14_FEATURE_RETIREMENTS.md#退役范围) |
| Volume HUD / 22G100 | 部分实现：`IosVolumeStyle` 侧边五态、原生音量/输入/退出与有限弹性时钟 | 逻辑点、材质、求解器和交互映射不等于 UIKit；全路由/安全音量/无障碍待实机覆盖 |
| Status Icons / 22G100 | 部分实现：`IosBatteryHooks` 单一电池绘制消费者 | 普通 Wi-Fi、蜂窝和必要 symbol 缺完整可核验字形，保留原生；不借 Duo 27.2 资源冒充 iOS18 普通图标 |
| Dock / 22G100 | 部分实现：`LauncherDockBackground`、几何和单一原生材质 | 系统合成和跨桌面动态效果仍有 Android 映射；重挂载与场景恢复已修复，当前设备动态表现待验 |
| Island18 / 22G100 | 部分实现：`DynamicIslandActivities`、`IslandMotion`、`IslandMotionCoordinator` 的来源仲裁、参数与退场 | 新补 register/context/mitosis 证据用于核对所有权；完整元素、六阶段协议和积分器未迁移，不以固定时长冒充 milestone |
| Duo27 / 24B91020 | 部分实现：`DuoAbi`、`DuoStatusBarHooks/View` 与独立 Path；保留真实 subId/颜色/宿主 | 最新 body/layout witness 与资源用于校准；SwiftUI 字体轴、最终布局/插值未完全迁移；四条蜂窝映射不用于五圆点 |
| SE3Dock18 / 22G100 | 已有实现：`DockFullWidthContainer` 从 HotSeats 顶部延伸到根底部，保留图标与输入 | 96 点及 4 点仅属于归档 screenType 分支，不硬改成 96 dp；实时缩放/材质待验 |
| Volume12 / 16G102 | 新增中央 HUD：同一插件 dialog/SeekBar/监听，155:414 短边比例、9 点圆角映射、16 段独立绘制 | 原生流/路由图标和退出计时；52 点图标、颜色及出入场是 Android 适配，不宣称 Apple 资源/动画等价；不猜测内部 mode==3 类别 |
| Dots10 / 14G60 | 新增 `ClassicSignalHooks`：按运行时 `TELEPHONY_SIGNAL_STRENGTH` 成员识别等级；五点独立绘制、空心未亮点、普通/锁屏比例 | 0..5 直映，0..4 量化为 0/1/3/4/5；未知/无服务/无语音资源保留原生。RF 阈值不替代 Android 网络语义；全双卡/漫游/锁屏待验 |

新消费者不复制私有图片/字体/二进制，不依赖私有库构建。中央 HUD 不创建窗口、音量控制器、退出任务或形变时钟，跳过侧条专用六个 Hook；只在原生已有帧协调居中与 Insets。半像素取整残差保持稳定，避免无效重绘。五圆点只挂两个原生更新出口，按原生 ImageView 更新图形/颜色，未知输入归还原生，不增加网络监听或轮询。这些是调用/所有权证据，不是设备帧率、CPU 或功耗收益。

定向 Host 集成 79 例通过、零跳过，覆盖经典 HUD/五圆点、旧侧条、电池、Feature 路由与真实设置生成。独立断言覆盖窄父容器下的完整触摸区、布局后图标/按钮定位、半像素稳定、16 段进度、普通/锁屏墨迹边界、原生异常/部分安装、ClassLoader、双 slot、Duo 互斥和图形/布局归还；旧用户缺省侧条与已保存窄条选择保留。实际安装、全部 ROM/路由与像素/性能仍按设备证据分别验收。

同值网络发布和 tint 更新保持幂等；独立 Host 计数将 100 次同值发布的额外 Drawable 失效请求从 100 降为 0。全局附加字段使用弱引用，绑定归原生 View 的挂载监听所有，避免引用值反向保活父视图树；不把这些结果换算为设备内存、帧率或功耗。

候选 `6f67658b` 已用原证书临时安装并确认 API 102/宿主加载，中央 HUD 横竖屏、展开原生控件、切回侧条、关闭回退及与 Duo 共存取得定向设备证据；原音量、APK、偏好、作用域、旋转和输入设置均已恢复。设备无 SIM，实际蜂窝绘制/双卡/漫游继续待验，不注入未经核对的网络演示状态。展开归还原生最新位置而非挂载快照，错误实现已被独立断言检出并修正；不把短程显示、Host 或静态 ABI 升级为完整动画/像素/跨 ROM/性能结论。 [准确代码候选 CI](https://github.com/thetvplus/customiuizer-a14/actions/runs/42507816773) 已通过：761 项 Python、现有必需独立 Mutation、完整 JVM/lint 及 Develop/R8 构建；本地定向 79 项无跳过。后续仅文档变化按 diff 复用此代码证据。

## 当前维护边界

- 从 r14.27.12 起，APK 签名、应用锁例外判定、跨应用启动确认和受保护窗口截屏均由系统负责。升级时清理已退役的开关及应用锁例外条目，恢复备份时过滤相应键。

- 以当前有效工作分支及未提交成果为准，不回退历史候选。正式发行状态只维护在 [RELEASE](../RELEASE.md#当前正式版本)，用户变化只维护在双语 CHANGELOG。
- Wi-Fi 自动化及 5G、悬浮时间磁贴在停用时移除通用注册槽。清理失败沿用有界重试，内容观察者只捕获磁贴实例。目标 ROM 的停用与重建行为继续按实机证据验收。
- 保留源码 catalog、生成地图 / 进程矩阵、偏好与备份合同、行为回归、ROM Catalog / SQL 和有效缓存。已退役的手工语义镜像、开发采样与旧玻璃实现不恢复；退役依据见[功能退役](A14_FEATURE_RETIREMENTS.md)。
- 设置、Hook、生命周期与生产隔离约束以[架构](../../ARCHITECTURE.md)为准；测量与静态预算以[优化门禁](../OPTIMIZATION_GATES.md)为准，不在路线图复制。

## 设置目录与搜索

- 应用选择器在搜索框下提供全部、系统应用和第三方应用筛选。系统应用包含已更新的预装应用。类型与关键词同时生效，筛选只影响列表显示，支持原有的选择和默认项。

- 首页保留原有系统、桌面、控制、其他四个入口及原顺序、名称和应用设置；状态栏与动态岛、通知与控制中心、屏幕与锁屏在系统目录内分组。音量、最近任务和自动化保留原控制器；截图、窗口动画、安装校验、分享权限各有明确位置。键盘留白并入导航与输入，不再单独占一层。
- 634 个有类型的配置键、原有设置项的默认值 / 范围 / 条目及继承依赖不变；只新增页内导航，备份继续使用原有更多菜单入口。原搜索路径按现有索引重定向，Gboard 旧页别名保留；常见名称复用现有冷索引，国际 ROM 不返回已隐藏的控制中心入口。
- Compose 逐页回归覆盖 36 个业务页和 36 个独立子页、原控制器绑定、返回、搜索、旧路径、备份入口、窄屏及多语言。功能地图继续由设置定义生成。目录参考 [Android 设置规范](https://source.android.com/docs/core/settings/settings-guidelines)、Telegram 分组及 [Lawnchair 任务入口](https://github.com/LawnchairLauncher/lawnchair/blob/16-dev/lawnchair/src/app/lawnchair/ui/preferences/destinations/PreferencesDashboard.kt)，继续使用现有原生组件与惰性页面。

## iOS 界面接入（18.6.2 / 22G100）

研究索引用于对照实际 A14 源码。独立 iOS 电池入口是默认关闭的实验性呈现。

设置架构 V2 保留「系统、桌面、声音与操作、应用与工具」四个入口；应用行为、Wi-Fi 自动设置与 VPN 自动开关直达原专页，连接与设备页继续保留原路由。既有偏好类型、默认值、依赖和范围不变，旧名称与页内别名在同一冷加载搜索索引合并；真实目录点击、返回、音量样式显隐及保存由 Compose 行为回归覆盖，不新增导航或状态框架。

### 跨功能共存

- 音量百分比保留原键与原生浮层默认值，亮度提示不变；浮层使用 26sp、原生昼夜配对材质和实际 Insets。可选自动模式直接借用现有 Toast 胶囊或动态岛 transient lease，连续数值原位更新，扬声器 / 静音图标在现有槽位按需加载并复用，不构造 Android Toast、不建立新窗口 / 队列 / 时钟。动态岛仅在可见竖屏且没有音乐、Live Activity 或其它反馈时准入，失去所有权后回退为原生提示；胶囊续用原生退场回调和已解析的无障碍时限。[原生绑定回归](../../app/src/test/java/tv/withaibuild/customiuizer/mods/VolumePercentageNativeBindingTest.kt)覆盖首次 / 同值打开、活动流、动画目标及旧 owner 隔离；窗口、租约、方向与退出竞争由既有 Island / Toast 行为回归覆盖。xaga 定向试用已核对原生浮层、原生胶囊、岛体与 iOS 共存，连续更新保持原窗口，横屏回退与双隐藏展开取得特有效果证据；发现音量窗口的零 Insets 后，补用已捕获状态栏的实际边界，独立回归先失败后通过。fuxi 当前只有静态合同，完整视频、来电及跨设备观感仍待验；窗口身份和 Host 分配 / 回调证据不外推整机 CPU、帧率或功耗。
- 控制中心 UI、音量 HUD 与手势共用插件发现入口。安装期间禁止重入替换租约，安装中途释放不再发布旧运行时；同一加载器退役后不重复叠加未按租约隔离的 UI Hook。手势先准备完整 ABI，再原子安装三处 Hook，部分失败回滚并保持残留回调被动；手势缺失保留独立 UI 安装，局部 UI 失败保留已就绪手势，结果仍为 `FAILED_PARTIAL`。依赖准备的包装致命异常已由实际 provider 回调复现并修复，状态栏同根因一并处理；普通依赖缺失不发布半成品。状态读取在冷路径准备，触摸只读单参数；不新增帧回调、监听或全局调度器。
- Duo / 旧电池样式 / 隐藏电池优先于独立 iOS 电池绘制。岛体只临时接管重叠状态图标的 alpha / 避让，归还最新原生目标；组合回归执行真实 Duo 绘制并核对岛体释放后像素与父容器状态。
- 音量、Home Indicator 各保留原生窗口与输入；Deck 的任务 / Surface 和 Dock 的装饰层继续消费原生 Overview / 场景状态。Hook 与观感另由对应 APK / ROM 验收。

| 链路 | 实际接入与精校边界 | 验证与剩余缺口 |
| --- | --- | --- |
| Deck | 已接入原生任务、手势、scroller 和窗口交接；`.75 / .13 / 9 / −18 / .12` 的布局分工与当前几何一致，spring response 不当播放时长。保留成熟实现 | Host 覆盖窗口、删除回填、取消、方向及快速切换；未松手邻卡完整物理、首帧与持续横屏 HOLD 仍需原机及目标候选验收 |
| Home Indicator | 已接入原生 NavigationHandle；5 / 8 点及宽度因子有静态依据，402 为 A14 映射。窗口、触摸、显隐和唤回继续由 HyperOS 管理 | 几何、窗口准入与释放有回归；没有把 iOS 全部显隐及 ownership 时序重写成另一套 Android 状态机，跨窗口观感待验 |
| 音量 HUD | 已有实际插件 Hook、拖动、按钮、路由及释放实现。展开快捷区在原生状态应用后按剩余内容测量；单按钮隐藏收缩排列轴，双隐藏移除整个快捷区及其间距，收起和旋转采用最新原生尺寸。设置切换复用既有偏好分发与弱所有者，不增加布局监听或帧调度。现行收合条采用原生宿主轴向，不能冒称五态和 iOS 横向布局全部等价 | [布局回流回归](../../app/src/test/java/tv/withaibuild/customiuizer/mods/VolumeShortcutReflowTest.kt)覆盖实际父容器测量、四种组合、展开 / 收起 / 旋转 / 重建、即时设置切换及尺寸所有权；四份 A14 样本已核对原生接口，xaga 已核对当前候选双隐藏展开，横屏视频及其它目标实机仍待验。Base / Deflating、横屏尺寸与求解器完整映射仍为部分接入；不按历史“未实现”说明重做既有功能 |
| Dock | 修复 HotSeats 临时 detach 后全宽背景不再挂载，以及普通背景错过场景回调后保持隐藏；创建、attach、窗口恢复时读取原生场景，稳定帧无新增调度 | 覆盖 Overview 内重建与移除期间场景变化；其它偶发失模糊、返回闪现及设备长程仍待验，不据短程未复现宣告完成 |
| 普通状态栏图标 | 新增独立电池绘制入口，保留 slot、百分比、隐藏、父视图充电符号和原生状态 / 颜色。Duo、旧电池自定义及隐藏优先；内嵌数字保留原生 TextView，以填充边界着色；快充、性能、旧主题及无数字能力时保留原样式 | 22 × 11.5 只借用已核验 iconSize=1 的比例，不认定为 16 Pro 实际分支；轮廓复用共享 G4，尺寸为 Android 近似，充电符号只由原生父视图绘制。Wi-Fi、蜂窝和普通 symbol 未新增替换；真实档位、原始矢量 / 字体和全部状态验收仍缺，不能借 Duo 的其它参考版本资源宣称 22G100 等价 |

中央音量改用原图轮廓校准的矢量，已知扬声器、铃声及静音按原生资源身份选取，耳机 / 蓝牙 / 未知路由保留原生；xaga 已核对扬声器与静音矢量的实际中央 HUD，路由和多设备观感仍待验。微调为实际 HUD 宽度的 −100%～100%，在现有定位器内受 Insets 与展开按钮安全区限幅。电池及五圆点左右间距为 0.5 dp 步进，相邻边界共用最大增量，原生留白不累计。Legacy Deck 的 UI 回调补齐原生 clip 分支遗漏，复用同一进度和让位实现，WindowElement 不变。上述视觉及多设备一致性仍需当前 APK 对照。

中央与侧边音量样式共用列更新和展开状态变更的解绑与重绑。折叠态先确认唯一合格列再接管绘制，中央样式无需侧条触摸和端点档位 ABI。Home Indicator 的绘制对象归手势条 View 的挂载监听持有，全局查询仅保留弱引用。Dock 与岛体返回复用整组 Hook 安装，失败后即使撤销未成功也只透传原生。Launcher 的 Legacy / WindowElement 分流继续按实际能力选择。当前改动的设备效果仍需对应候选验证。

## 待实机验收

- 横屏 Deck 沿用 Launcher 原生方向仲裁及固定旋转容器，松手时移除额外的 Activity 方向请求。点击打开在原生换算前使用选中卡片的当前实显内容框，WindowElement 前卡遮挡以本帧原生窗口和 Surface 矩形为准。真机待核对 90° / 270° 上滑停留、松手、前后卡首点恢复、取消及再入场，比较截图与应用 Surface 的首帧。历史真横屏窗口的设备记录不覆盖这一版。原生固定旋转可保留竖屏 Launcher 系统栏坐标，横屏指示条仍沿用原生导航窗口与 Deck 容器各自的生命周期。

后卡打开时，Legacy 与 WindowElement 共用前卡的重定位与让位计算。重新解码 22G100 确认 iPhone 稳态卡片使用居中 30 pt、0.18 的单层弥散投影，手势进入多任务状态时目标阴影 alpha 已为 1。A14 首卡在截图接管前由原生窗口缩放驱动同一 Outline，截图稳定后接手，回滑与取消消费原生姿态，见 [DECK 阴影证据](../features/ios18-recents-reference.md)。既有 xaga 八卡样本的 GPU P50 约 3.24 ms，P95 基线约 3.65 ms，偏移后为 3.70–4.48 ms。弥散曲线、Launcher 内截图交接、暗色观感和转场帧时间待对应候选复验。中央音量折叠时隐藏静音和勿扰快捷区，展开恢复两项原生控件。垂直微调保留带符号的原设置值。

已授权对 `8ea67d17` 进行同历史证书的临时安装，安装字节、宿主映射和 API 102 已核对；动态岛接管以及媒体原生交互取得定向证据。Deck 打开 / 返回只记 UI_PATH，不升级为 Hook 特有效果。验收后原 APK、应用偏好、已确认的远端偏好、作用域及两宿主加载已读回恢复。自动化工具已修正状态目录变量，防止退出后残留设备占用；此处不记录设备或会话标识。

| 范围 | 已有证据 | 尚不能确认 |
| --- | --- | --- |
| 动态岛通知接管 | [自主验证样板](../AGENTIC_VERIFICATION.md#可复用场景与断言边界)已关联安装字节 / 生产源码、同 PID 加载日志、API 102 ID 回读、接管回调与岛体具名窗口内容；禁用 / 启用对照、同键更新、取消及 SystemUI 重建后再次接管通过 | 只证明该候选和 ROM 的固定通知链；全部通知类型、锁屏隐私、跨 ROM 和长期生命周期仍需对应场景。未直接提取 Java ClassLoader 对象身份 |
| 动态岛媒体 / 活动 / 原生返回 | Host 覆盖来源仲裁、租约、迟到失效、计时服务销毁、波形可见性及返回几何；历史定向设备证据按 APK 区分 | 通话、PiP、电量接管的完整宿主部署；快速打断、安全窗口、异常恢复及横屏。通知首次建窗曾见 27.6–33.2 ms 主线程 doFrame，未完成干预归因 |
| 长岛文字与摄像头保护区 | 当前实现为物理外侧对齐、RTL 镜像；Host 覆盖两行、字体 / 挖孔宽度、缩放与位移裁切 | 恢复外侧对齐后的当前正式 APK 观感；旧版向内对齐的结论已作废 |
| Deck | 7603 / 8255 / 8604 的桌面与应用入口共用姿态换算。跟手与收回统一从原生窗口样本求邻卡边缘，保留松手的原生 scroller 和 Spring。缩略图轮廓由原 TaskView RenderNode 投影，90 项 Recents 回归通过。Android 14 独立硬件绘制样本已测深浅卡片的左右投影、缩放、位移与反向隐藏。历史设备证据覆盖慢滑 HOLD、松手、后卡打开、删除回填、反向取消、应用往返及真实横屏窗口 | 当前候选的 Launcher Hook、首次合成帧、长时间横屏 HOLD、POCO 真机、原机观感与可比性能仍待验，见 [#118](https://github.com/thetvplus/customiuizer-a14/issues/118) |
| Dock | 原生材质、Overview、稳定几何与释放有回归；新增重挂载与陈旧场景回归能识别旧缺陷 | 当前修复的真实消失 / 失模糊、最近任务残留、返回闪现、动画中断及长程设备表现待验；缺少同设备可比性能对照 |
| Duo、Home Indicator、音量 | 已核对样本的 ABI、状态 / 绘制 owner 与原生调用链；几何和部分状态有 Host / 短时设备证据 | 全状态、所有方向、快速中断、独立宿主、原机动态轨迹与设备性能，不由同签名推断通过 |
| 普通 Toast 主题 | 四份 A14 样本的 SystemUI 材质分支会替换框架背景、文字颜色和垂直偏移。fuxi 国行、台版与 munch 的 ToastPresenter 还会通过 ToastStubImpl 在布局后替换背景，duchamp 的同一入口直接显示普通窗口。Host 回归覆盖首次布局保留主题背景、还原材质偏移和原生回退 | [#139 的主题需求](https://github.com/thetvplus/customiuizer-a14/issues/139) 已在 [#144 确认 313 版 Toast 显示正常](https://github.com/thetvplus/customiuizer-a14/issues/144#issuecomment-7249417190)。深浅色切换、自定义位置和关闭选项仍缺逐项验收 |
| 侧边音量条背景 | 折叠音量柱和快捷键的局部背景由插件的音量模糊视图处理，百分比与窗口后方的模糊独立 | [#140](https://github.com/thetvplus/customiuizer-a14/issues/140) 验收默认、0%、中间值、100%、折叠往返、快捷键切换以及系统模糊关闭后的表现 |
| 温度／电流、电源长按、最近任务菜单 | Host 已复现重复定时链、旧按压误触发和菜单任务残留；集成续审又复现两项按键功能同时启用时，电源先按、音量后按仍触发旧手电任务，已补取消交接及真实双 Hook / Handler 回归。复用既有身份与队列，不增加监听或采样 | 当前候选的目标 ROM 部署、实体按键交接、长期资源及性能；队列消息与保留链证据不等于设备 CPU / PSS 收益 |
| Wi-Fi 共享入口 | 两项选项启用时原生拦截由 2→1，原生执行仍为一次且不物化参数数组；原回调对照保持正常行为。四份 A14 原件的方法 / 字段已核对，执行边界见[架构](../../ARCHITECTURE.md#api-102-安装与-service) | 当前候选与 Duo / 其它模块组合的实机表现、主线程耗时及功耗；不由 Host 调用数推断整机收益。移动信号的不同优先级、初始分支和嵌套更新继续独立 |
| 自动定位与 VPN 关闭 | 白名单定位记录由模块开启时的系统设置行 ID。运行期间按配置延时；系统重启后，下一次移除最后一张匹配卡片时重新核对该 ID 与剩余任务，通过才立即关闭。黑名单延时仍由匹配应用前台状态驱动。VPN 继续核对当次原生会话身份，同一客户端或配置的重连不足以恢复所有权 | 恢复卡片、手动切换和跨 ROM 的端到端时序。旧版遗留的开启状态缺少所有权记录 |
| POCO / 导航 / 输入法 | Deck、文件夹图标模糊分别按独立能力准入；主屏导航、IME 返回键及跨用户回退有契约回归 | POCO 的主题 / 壁纸 / 深浅色 / 省电动态矩阵及未测构建；自绘导航按钮。POCO Dock 和 Launcher 原生返回上岛仍未接入 |

## 全局输入、图像与资源成本审计（2026-10-30）

以下是续审依据，不是整机性能或全功能验收。只补新增调用链；调用数、Host 分配、ART、PSS、CPU / GPU 与功耗分开报告。

| 成本类别 | 保留的决定 / 证据 | 下一步条件 |
| --- | --- | --- |
| 输入与 Hook 参数 | 删除无业务作用的拦截 Hook，权威触摸入口只读单参数；非亮度会话 / 无效起点不查亮度。历史 Host 对照各 120 次多余调用降至零，原生调用不变 | 保留 DOWN 亮度起值、多指后加入、原生结果 / 异常和 owner 清理；Host API 次数不是 Binder 次数 |
| 图标与设置数据 | 冷加载复用本次 ApplicationInfo 与必要共享库标志，不跨请求缓存包元数据；现行 Compose 图标走有界 IO / LRU | 旧四类 Adapter / ListView 计数仅是历史实现证据，不指导当前设置优化；按现行消费者测量 |
| 通知调色 | 保留单通知弱 Bitmap / generation 缓存，不增加跨通知共享缓存 | 先证明 ROM 图像身份命中、线程归属、失效与锁等待，再比较小容量方案 |
| 天气与时钟 | 四类有效格式确实需要天气才订阅 / 查询；需求关闭取消在途发布，亮屏重新启用时刷新一次，重复启用不重复工作 | 弱引用为空不等于全部消费者消失；仍有格式需求但无输出的成本须先核实真实 View 生命周期 |
| 偏好传播 | 保留当前快照与 DOWN 冻结语义，不为低频设置事件新增状态框架 | 出现实际批量设置热点后再测解析 / 发布次数，保留 null 全刷新与独立业务事件 |
| Compose 列表 / 搜索 / 生成 | 结构未变复用可见 Row 与分组元数据；设置 JSON 是唯一生成输入，生成结果与全输入扫描逐字节校验 | 已证明的 Host 对象减少及构建期读取减少不换算设备启动 / 功耗。无新瓶颈不增加数据库、增量搜索或构建缓存机制 |
| 内存与生命周期 | 缓存有界 / loader 隔离，替换与 detach 释放；保留有效 ReflectionCache、FeatureRegistry 和 StrongToast 基础设施 | 有 retain-chain、loader churn 或持续增长证据再改引用；不按静态强引用数报告泄漏 |
| 图像、资源与绘制 | Dock 复用原生材质；岛内容切换已移除动态模糊 / 效果缓存，保留单份旧显示列表；波形按实际可见帧管理采集 | 先测主线程 / RenderThread / GPU 和图像分配；不据源码复杂度或减少对象推断帧率、整机省电 |

### 定向性能收口（2026-11-12）

- DECK 首次绑定由构造流程初始化一次，attach 回调只刷新已存在的 owner。首次绑定少执行一次几何准入、滚动边界更新及 `requestLayout()` 调用。PreDraw 保留对原生 Header、Z、缩略图和活动 Matrix 所有权的读取，属性变化仍在原生窗口与卡片交接的同一帧消费。
- 录音波形的 Binder 返回不可用时，下一次 PreDraw 可以再次提交同一个采样请求。同一回归输入在 88 ms 内从 12 次读取降为 1 次。失败的可见来源沿用现有 100 ms 采样间隔，重复静默只保留已有波形，后续来源、遮挡恢复与解绑仍由原有生命周期触发。
- 音量 HUD 的 PreDraw 与输入区域分别消费原生位置，系统在 ViewRoot 保留 Insets 快照。媒体样式复用 Drawable，ConstraintSet 只在载入或重绑失效后准备。岛体保留按可见性停止的采样和有限动画，重复效果对象由 Android 14 的 RenderNode 去重。Dock、Duo、按需安装及扫描桥保留现有触发与释放边界。
- 锁屏专辑图仍按 Bitmap 代际和目标尺寸去重，使用有界结果缓存和串行后台模糊。真实缓存命中率、未命中频率与宿主 CPU 成本待测。当前候选的输入延迟、UI / RenderThread P95/P99、GPU 和长期 PSS 也需同 ROM 的前后对照，下面的历史开关数据保留其原有证据边界。
- 音量自动隐藏直接读取已发布的 `PrefMap`，同一回调只取当前分支所需的一个设置。动态岛同一可见所有者复用弱引用，无变换时直接使用屏幕矩形。Dock 已读取的模糊策略用于当次材质安装，DECK 单次布局复用已读取的卡片边界。当前改动的真实宿主交互与可比设备性能待验。
- 通知自动展开通过同一 `PrefMap` 版本读取模式和名单。无效模式直接交还原生，使用 `StatusBarNotification.getPackageName()` 的虚调用保留 ROM 包名覆写。fuxi CN / TW、duchamp CN、munch ID 和从连接设备只读取得的 xaga 样本均确认 `RowAppearanceCoordinator.onAfterRenderEntry` 调用该宿主的 `setFeedbackIcon`。fuxi CN 的 Smali 另确认原生先执行自身展开决定，覆写 getter 读取 `mPkgName`。这是静态调用证据，当前候选的 Hook 成功与端到端展开仍待实机。
- 偏好监听已注册时，启动重试直接读取发布快照。Wi-Fi 自动化读取 VPN 目标时只取类型和 ID，完整应用名单仍由 VPN 自动切换消费。

### SystemUI 原生入口维护

- DexSQL 对 duchamp CN、fuxi CN / TW 和 munch ID 的 SystemUI 核对了 `MiuiClock` 三参数构造器、时钟和通知图标的 `onDarkChanged` 签名，以及第二行网速的 `setNetworkSpeedIcon(NetworkSpeedState)`。四份样本的双参数时钟构造器均委托到三参数构造器。网速调用来自原生控制器的初始化、文本更新和可见性更新。
- 四份样本的 `MiuiBatteryMeterView.updateAll()` 都读取自身声明的数字、百分比和标记 `TextView`。模块在安装时解析同一组字段。默认样式且没有基线时直接返回，自定义及恢复路径每个字段只读一次。基线随原生子视图更换而刷新，恢复默认后释放。字段或安装点缺失时由 Feature 安装边界隔离。Android 14 Host 覆盖恢复、重复更新、替换子视图和 Battery4 的边距归属。
- StrongToast 在存在高度匹配基线时才查找并恢复原生子视图。岛体几何与窗口生命周期由动态岛路径负责，StrongToast 已移除无生产调用的旧几何实现及对应专项。
- 网速样式跟随四份 ROM 经 `StatusIconDisplayable` 分发的 `NetworkSpeedView.onDensityOrFontScaleChanged()`。原生更新数字、单位和暗色状态后，模块恢复这两个子视图的字形并使完整样式失效。选择时钟样式时在应用样式的位置恢复字形。移除进程级 `TextView.setTextAppearance` Hook 和只剩测试调用的样式分支。
- 温度与电流监控按原生 `NetworkSpeedController` 构造签名读取 Context 和后台 Looper。单行自定义图标只在准确的 `IconManager.addHolder(int, String, boolean, StatusBarIconHolder)` 安装成功后注册。普通图标只访问 holder 的 `mType`，原生链继续执行一次。网速格式、时钟控制器、移动信号状态与暗色回调、挖孔布局也改用四份样本共同的确切签名。
- 四份 ROM 的网速后台 Handler 在原生 `200001` 节拍结束后安排 4 秒后继。间隔 Hook 仅处理控制器当前后台 Handler 的成功回调，恢复 4 秒时复用原生消息。详细网速在原生隐藏状态跳过网络查询、接口采样和自定义格式化，并保留 `updateVisibility` 传入的 `EMPTY` 清空数组。上下行样本按控制器发布为一对，原生重置或无可用默认网络时重新取基线。
- 四份 ROM 的 `MiuiPhoneStatusBarView.handleEvent(MotionEvent)` 都以 `mMotionToControlCenter` 保存手势归属，并在抬手或取消时清除。左右对调保留状态栏每个事件的原生处理，包括焦点通知。与 `ControlPanelWindowManager.dispatchToControlPanel(MotionEvent, float)` 成对安装，安装时解析字段及插件窗口接口，触摸时按原生 `downX` 分流。左侧按下由控制中心实际接收后才保留归属。窗口未加入、窗口缺失或插件拒收时，清除标记并将本次按下交回通知栏。Host 回归覆盖上述回退、后续手势恢复、跨越中线、取消及关闭控制中心。
- iOS 音量面板只在进入最小或最大档位的回弹路径安排 600 ms 释放任务。离开边界即取消该任务，普通档位保留原生音量状态与按键回调的 32 ms 合并窗口。
- 四份 ROM 的两版控制中心插件均从 `QSTileItemView.updateSize()` 读取 `R.id.icon_frame` 和原生视图缓存。自定义列数在安装时解析同一资源 ID、缓存入口和高度字段，按磁贴自身密度换算。原生更新仍负责标签高度与折叠布局，只有 `onFinishInflate()` 后补做一次折叠布局。圆角比例随插件安装捕获。面板动画在安装时解析成员，透明度未变时跳过模块自己的竖排判断与写入，仍使用原生方向和强制竖排规则。
- 两版插件的 `MainPanelContentDistributor` 在构造时按原生优先级排序，`distributePanels(boolean)` 保留同一顺序并先检查当前面板模式下的可用性。自定义列数的面板布局、跨度、内容分发、动画和磁贴尺寸使用同一安装批次。每个分发器的左面板跨度绑定成功后才允许搬移内容。批次回滚或跨度绑定失败时，竖排沿用原生右面板。隐藏编辑和安全提示共用构造回调，从原生控制器列表独立移除。竖排自定义布局按原序搬移磁贴、编辑入口和安全提示，并去掉右栏尾部占位。横排沿用原生分栏。
- 两版插件的 `MainPanelAdapter` 均使用同一个跨栏方法，并在内容重建时替换 `contentMap`。模块安装时解析该方法、原生条目查找和跨栏接口。每个左栏查找器弱引用自己的适配器，布局时读取该适配器当前内容表，按配置列数限制跨度。右栏沿用原生查询。跨栏 Hook 安装失败时保留原生列数和分流，隐藏选项仍会生效。
- 两版插件均由 `MainPanelController.updateResources()` 依次调用分栏与尺寸入口。横排交给原生 `setUseSeparatedPanels(Boolean)` 挂载左栏并读取中缝尺寸。竖排用容器原生的子视图排序保持左栏挂载。两处 Hook 成对安装，竖排宽高变化时才更新参数，并复用已有的布局请求。横排尺寸仍由原生 `updatePanelSize()` 更新。
- 两版插件的运营商回调先写文本再更新隐私提示和显隐。显示文本与回调输入不同时才改写参数，保留一次原生写入。步数视图复用运营商栏在竖排的锚点、实际底边距和隐私显隐结果，只修改自身布局，保留已有的步数观察者生命周期。展开回调从页眉控制器的弱引用取得步数视图，位移相同则跳过写入。
- 未挂载的步数视图只显示已有缓存，挂载后才开始观察屏幕与分钟广播。首个活跃视图启动一次三秒等待，后续挂载沿用同一时点。分钟广播或亮屏先触发刷新时取消等待。最后一个视图拆除时释放观察者和任务，旧 Context 的分钟广播不再触发查询，跨 Context 的同步查询仍保持串行。
- 四份 ROM 的控制中心亮度提示使用 `MiuiBrightnessController.onStart(int)`、`onChanged(ToggleSliderBase, boolean, boolean, int, boolean)` 和 `onStop(int)`。起始数值由原生回调直接提供，安装时读取 Gamma 上限，整数百分比相同时跳过格式化与写入。移除在原生绑定对象上找不到监听器字段的兼容分支。音量进度按两版插件的确切签名安装，非当前窗口及程序更新省去无用的拖动参数读取，实时 Insets 与已有布局事件继续控制位置。
- 两版音量插件的横竖屏计时器都在 `MiuiVolumeTimerDrawableHelper.initTimerString()` 后、首次绘制前取得对应的时长和标签。模块在此复用原生 `setTimeSegments(int[])` 发布 11 档，每个实例保留独立数组和原生关闭标签。移除全局资源替换，同语言复用时长文本。拖动位置在安装时解析字段和边距资源 ID，按当前配置读取原生宽度和边距。
- 四份 ROM 的 `StatusBarMobileView.onDarkChanged()` 均在写完原生图标和着色状态后进入 `applyDarknessInternal()`，双卡图标在该公共入口完成整组更新。双排图标与双排数字在 `setMobileIcons()` 就地更新状态，原生继续消费同一参数列表，图标资源名称解析延至首次双卡更新。原生判断主卡状态相等而跳过绘制时，`applyMobileState()` 返回后按 View 已呈现的副卡档位增量更新下排，原生已绘制或档位相同时跳过。档位只由当前 View 的 tag 持有。非双卡列表以及原生 `setSubs()` 移除旧图标后的非双卡状态清除配对，新建单卡图标沿用原生。副卡独立变更、单双卡切换、圆点样式组合及亮暗切换待插卡实机复验。
- 重新构建 `1c33ef4b` 的 Develop APK，内嵌版本与 Git 一致。与上一份本地 Develop APK 对照，资源表、打包资源及 Manifest 内容相同。APK 的 994 个设置索引 XML 元素与生成结果一致，96 个双卡图标名称齐全。两版插件中的页眉和磁贴资源字段均可在 AAPT2 资源表定位对应名称，计时器尺寸 ID 随版本变化。四份 ROM 的 SystemUI 网速和信号名均可定位，MiuiHome 与 POCO 的 `icon_title` 位于各自的资源包。核心合同将磁贴归入 `plugin`，补齐两个尺寸回调，联合复核入口见 [DexSQL 资源表复核](../rom-intelligence/DEXSQL.md#资源表复核)。
- 当前候选的 SystemUI 实装、主题与字体重载、第二行网速、控制中心左右分流、自定义磁贴尺寸、面板分栏与动画、步数刷新、亮度与音量百分比提示、音量计时器、音量按键回弹和宿主性能仍待对应 ROM 实机验收。静态签名通过只覆盖四份离线样本。

### Launcher 原生入口维护

- MiuiHome 8604 与 POCO 7603 的 `ItemIcon.mTitleView` 均指向实际标题 View。`ShortcutIcon.fromXml` 的包装重载委托到主实现，桌面标题在原生创建、外观变化后按当前资源换算字号，尺寸相同直接跳过写入。壁纸路径按各宿主资源包定位 `icon_title`。
- 文件夹宽度与方形占位图使用安装时解析的原生字段。重复宽度赋值和边界相同的布局被跳过，待处理的原生布局请求仍会执行。`Folder.onLayout(boolean, int, int, int, int)` 及助手手势 `handleTouchEvent(MotionEvent, View)` 按两种 Launcher 的共同签名安装。
- 桌面双击状态挂在 Workspace 的 View tag，三参数原生构造成功后初始化。触摸分发直接读取该 tag，动作执行时取当前 View 的 Context。横竖屏桌面、文件夹过渡、标题重绑及 POCO 真机效果待验。

### 实机成本与 Native 取舍（2026-11-08）

基于 `40f42fe346e6f247fecd65f5f13cea497fa531c3` 的准确 Develop 产物。单一 HyperOS 1 / Android 14 设备，实际 120 Hz、热状态 0、固定方向；自动化、截图和内存查询不进入 trace 操作窗口。以下是同 APK 的目标功能组合开 / 关，关闭侧仍保留其它原有配置，不是代码优化前后或纯原生系统对照。每场景三组交替，取各侧中位数；最大组内极差只作描述性噪声参考，不是显著性检验。

该 A14 样本的 MISettings 在 SDK 33 起走 Settings.Secure 的 `user_refresh_rate`，对应分支还消费 `miui_refresh_rate`；实测仅写同名 System 键未落实 60 Hz。通用对照按[轻量测量](../OPTIMIZATION_GATES.md#轻量测量)核对实际刷新率。

| 场景 / 宿主 | 关闭 → 开启 | 结论与边界 |
| --- | --- | --- |
| 20 次音量键 / 12 s，SystemUI | 主线程 CPU 1574.04 → 1773.74 ms；帧 P95 16.82 → 16.06、P99 18.32 → 17.62 ms | 观察到主线程多用 199.70 ms，尚未隔离到 HUD 或具体方法；总 CPU 和帧差小于组内波动，不判提速或无回归 |
| 两次最近任务打开 / 返回 / 12 s，Launcher | 帧 P95 19.94 → 23.68、P99 21.21 → 25.82 ms | 较慢倾向仍落在 5.21 / 5.87 ms 组内极差内；真实 Deck 呈现已确认，持续 HOLD、删除回填、横屏和窗口交接性能仍待验 |
| 后台通知接管 / 更新 / 取消 / 8 s，SystemUI | CPU 682.27 → 1646.67 ms；主线程 193.73 → 357.50 ms | 确认真正岛窗口及重建恢复；额外有限动画产生更多渲染工作，帧差仍在噪声内。未证明存在可删除的数学计算或闲置循环 |
| 静止 / 灭屏各 30 s，SystemUI | CPU 127.37 → 96.04 / 15.05 → 16.30 ms | 差异均在组内波动内；灭屏两侧均 0 个实际 surface 帧，不推断功耗或零唤醒 |

帧指标来自独立实际 surface 行的完成时长，不是输入延迟、主线程耗时或 FPS。媒体卡片仅有一组各两次播放 / 暂停的确认回调；Seek 两侧均未得到有效提交，不能记完整通过或模块回归。相同宿主连续约 328 s 的两轮交互 / 静止 / 灭屏观察未见 PSS 单调增长，保留原生超时，不等于长期泄漏检出。厂商 ATrace 解析错误、部分 ftrace 配置缺失和无可用方法栈限制了 GC / Binder / 唤醒归因；GPU、对象分配、真实岛音乐、共享 Wi-Fi 高频及功耗仍未量化。

Native 审计沿实际消费者区分计算与宿主工作，当前不增加生产 JNI、常驻缓冲、采样或构建依赖：

| 范围 | 当前成本来源 / 决定 |
| --- | --- |
| 岛 G4 / 形变 / 动画 | `IslandCapsuleGeometry` / `G4RoundRectGeometry` 已一次准备控制点，`IslandShape` 按几何变化复用 Path；吸收 mesh 为 13 行、幂表预备，Spring 系数在 retarget 准备。保留 ART 与原生动画时钟；尚无方法栈证明这些标量计算主导设备成本。C 计算坐标后仍须提交 Framework Path / View，不借私有 Skia 指针绕过宿主合同 |
| 音频 | 系统 Visualizer 已提供 FFT，`AudioFftBands` 只汇总有符号复数 bin；岛为 512 / 1024 字节、最多约 10 Hz、五个输出，传统可视化为 31 频段复用缓冲。后者使用宿主最大采样率，不套用岛的 10 Hz 测量结论 |
| Deck | 有界可见卡片的标量指数 / 缩放，原生 scroller / spring / Surface 保持所有权。没有批量计算热点证据，不迁移手势、窗口或 Hook 到 C |
| Dock / Duo / 状态图标 | Dock 材质由 ROM 渲染，稳定几何不扫描图标；Duo 路径、字形、环形按内容变化准备，有限过渡才采样。保留 Canvas / Path 与状态回调，C 不会自动减少布局或 GPU 工作 |
| Hook / 其它业务 | API 102、单参数读取、loader 缓存、冷路径反射准备及原生结果 / 异常继续留在托管层；JNI 不消除 Binder、Framework 对象访问或业务 I/O。现有 DexKit 仅在相关能力需要时加载，扫描 bridge 有释放；不扩展为所有进程预载。设置、备份、网络 / 天气和媒体会话未发现值得新增 Native 的独立计算热循环 |
| 锁屏专辑图模糊 | `HookUtils.fastBlur` 是真正的整图 CPU 候选；消费者已限 512² 像素、串行后台处理、generation 检查及结果缓存。整图 C 原型有可重复收益，但尚缺真实宿主缓存未命中频率、完整流水线、优化 APK / R8、异常注入及多 ROM 证据，暂不落地 |

独立同设备 ART 实验使用原函数源码、统一输入、JDK 27 / Kotlin 2.4.21 / D8 9.5.28 / API 34，C 为 arm64 Clang 18 `-O3`；三次新进程内轮换顺序，设备锁屏、热状态 0，无模块替换。只是热 JIT 计算对照，不代表优化 APK 或 UI P95/P99：

| 输入 | 原 Kotlin | 优化 Kotlin 原型 | JNI C 原型 |
| --- | --- | --- | --- |
| 五频段，1024 字节 / 48 kHz | 0.540 μs / 次 | 预备频段边界 0.519 μs | 含输入复制 / 五值回传 0.258 μs；按岛上限仅节省约 3 μs / s，不值得引入库 |
| 整图模糊，512² / 半径 31 | 16.949 ms；托管分配约 5.26 MB / 次 | 打包中间 RGB、滑动加权和：12.868 ms；约 2.11 MB | 同一滑动算法、含 JNI、Bitmap 复制 / 读写及 malloc / free：7.538 ms；托管约 1.05 MB，另有 native scratch / 可能的 JNI 复制，不是总内存降至 1.05 MB |
| 整图模糊，128² / 半径 1 | 0.633 ms | 0.725 ms，出现小图退化 | 0.424 ms；有限事件仍需计加载与宿主收益 |

五频段每进程 480 组等价样本及独立有符号脉冲校验通过；模糊每进程 48 组窄图、边缘、半透明和大半径逐像素比较通过。FFT 的 P95/P99 是每批 4096 次的平均值分布，模糊每配置 54 次，均不充当交互尾延迟。FFT 最小库文件 5456 B，进程冷加载 / 文件缓存热为 2.04–2.68 ms，库映射 RSS 16 KiB / PSS 12 KiB；不是完整 Native 接入的 APK、进程内存或启动成本。JNI 空调用约 23 ns 只是该原型下限，不含数组 / Framework 访问。全局功耗及发布 APK 增量未测。

结论：保留当前实现；整图模糊列为条件候选，不把更快的隔离 kernel 当作已获得宿主净收益，也不把小图更慢的 Kotlin 原型直接替换现有实现。[Android JNI 指南](https://developer.android.com/ndk/guides/jni-tips)要求控制数据搬运；若后续证实频繁缓存未命中，再评估按需仅在消费者进程加载、loader / namespace 隔离、R8 入口、OOM 回退和 native 崩溃对宿主的影响。不得预载到 system_server 或以 JNI 替代 API 102。必要私有收据为 `.di-evidence/device-performance-receipt.json` 与 `.di-evidence/native-audit-receipt.json`，原型、ROM 链接输入及采样不进入公开仓库。

### 冷启动与最终产物（2026-11-08）

基于 `08088585` 精修两个明确的关闭路径成本：`MainModule` 的资源替换容器改为首次消费者访问时由类初始化安全发布，未使用资源替换的宿主不创建替换表、GetterInstaller 或失败计时数组；全部消费者共用原有进程级 owner。`FeatureInstallRegistry.register` 不再为每项声明写入全局 NOT_INSTALLED，缺省读取与实际安装时的原子 claim 已提供同样语义，删除失去生产调用的初始化方法。

关闭声明零状态项回归先在旧实现失败；修复后与资源共享、跨 registry 单次安装、暂时失败重试、偏好稍后就绪及启动 owner 回归一起验证。保留完整声明顺序、能力准入、偏好 bootstrap、必要诊断和原生异常合同；不为减少元数据对象重写 catalog，不跨 loader 合并反射缓存。

Develop / Release 原有优化、资源压缩与签名隔离保持。R8 分析中影响最大的项目规则保护 626 个 Hooker 类的合并隔离，防止设置应用提前解析 compileOnly API；不为分析分数删除该合同。重复许可证、资源配置及 Open With 样本有来源或消费者，未按内容相同直接删除。最终入口、延迟边界、API 102、映射、资源与未签名产物检查的私有入口为 `.di-evidence/cold-start-artifact-receipt.json`。Host 状态项、产物差异及 R8 分数不换算设备启动毫秒、P95/P99 或持续内存收益。

## 代码职责与告警复核

- 双排信号、网速和音量快捷键的状态归属见[功能所有权](../../ARCHITECTURE.md#功能所有权与源码位置)。插件重载后，已安装的回调继续使用各自的经典或侧边样式。网速采样和文字样式已有独立入口，状态栏保留按显示器分发第二行网速的职责。图标屏蔽名单从 ROM 初始值派生，左侧容器的可见性跟随所属状态栏。网速格式和样式按偏好代次更新，速率使用样本实际间隔。锁屏和多显示器重建仍待实机验收。音量百分比、磁贴和手势共用控制中心入口。后续拆分随对应功能的快照、挂载与释放一起进行。
- 信号图标按 SIM、等级、明暗和用户样式选取，音量面板子 View 的 ID 由宿主提供。相关资源名在首次需要时解析，保留 `DiscouragedApi` 告警以便 ROM 变化时复核。状态栏和控制中心的可见性判断已使用现有 KTX 扩展，编译后直接读取或设置原生 View 的可见性。
- Debug Lint 的私有 AppCompat 搜索文案已有公开系统资源可替代。其他私有图形和无障碍描述随库升级验证。灵动岛单击由 GestureDetector 在抬起或双击判定结束后调用 performClick；直接在触摸回调补调会重复派发。系统服务 Context 的 StaticFieldLeak 告警应沿服务替换、关闭及回调释放逐条核实。
- 生产构建沿用 Kotlin 2.4.21。2.5.0-RC2 的独立候选验证覆盖语言与 API 级别 2.4，切换语言级别仍需独立验证。DECK 的 JVM 测试直接使用已有 AndroidX DynamicAnimation 依赖中的 FloatPropertyCompat。[Kotlin 发行记录](https://github.com/JetBrains/kotlin/releases/tag/v2.5.0-RC2)
- 已核对四份 A14 ROM 及 [#148](https://github.com/thetvplus/customiuizer-a14/issues/148) 附带的 SystemUI、音量插件和完整主题。控制中心日夜主题使用同一点九图，贴图透明度和切换进度共用原生展开比例。模块仅缩放模糊调用。侧边音量条区分跟随系统与显式 0%。显式选择 0% 时，首次折叠也会清除临时音量柱父容器的独立底色。窗口模糊路径在同一窗口重新折叠时，使用插件原有绘制方法恢复已被替换的背景。Host 回归覆盖 1%、50%、99%、重复折叠和原生材质分流。原主题视觉效果和首次输入后的宿主表现待反馈者复验。
- 备份恢复先迁移历史值，按设置的存储类型校验后再替换本地偏好。应用选择器保留查询范围外的分身选择，只清理经核实已不存在的分身。
- 普通应用查询已使用 API 34 可用的类型化 PackageManager flags。Fragment 的结果回传仍跨页面依赖请求码、目标 Fragment 与重建时机，迁移需要发送端和接收端一起验证。独立源码风险扫描的指纹包含行号，已有基线发生漂移；复核时先与同输入的父版本比对，保留原 disposition。

## 仓库安全待办

- 独立依赖图在 [master 运行](https://github.com/thetvplus/customiuizer-a14/actions/runs/43043479358)完成生成与隔离提交。迁移前 [main 运行](https://github.com/thetvplus/customiuizer-a14/actions/runs/42529732427)保留首次验收依据。依赖输入变更后按 [CI 入口](../TESTING.md#ci)刷新。
- 旧版 Guava、Bouncy Castle、Commons Lang 和 HttpClient 的告警曾来自 AGP 独立的 `androidLintTool`。补齐版本约束后，定向 Lint 通过，APK / JVM 测试运行时依赖清单与修复前一致。2026-11-18 仓库 API 返回 0 条开放的 Dependabot 告警，证据范围限于已提交的依赖图和 GitHub 当前告警状态。
- Gradle Wrapper 升至 9.9.3，发行包和 Wrapper JAR 已按官方 SHA-256 核对。发行包内置 Guava 33.7.2-jre，已包含 CVE-2026-102554 的修复。工程版本使用 AGP 9.5.3、DexKit 2.3.1 和 Robolectric 4.18.1，可约束的宿主依赖继续使用 Guava 33.8.0-jre 和 Bouncy Castle 1.87。[Gradle 发行说明](https://docs.gradle.org/9.9.3/release-notes.html) · [Guava 修复版本](https://github.com/google/guava/releases/tag/v33.7.2)
- 本机 Oracle JDK 与 CI Temurin 均使用 27.0.1.1。CI 保留发行包签名校验，JVM 目标为 26。[Oracle 发行说明](https://www.oracle.com/java/technologies/javase/27-0-1-1-relnotes.html) · [Temurin 发布](https://github.com/adoptium/temurin27-binaries/releases/tag/jdk-27.0.1.1%2B4)
- Compose BOM 升至 2026.11.01。Compose UI 1.13.0 的 AAR 要求 compileSdk 37.1，Gradle、CI 和测试夹具同步使用该平台，APK 的 minSdk 和 targetSdk 仍为 34。设置页的 HyperOS 1 / Android 14 实机验收待补。[Compose 2026 年 11 月更新](https://developer.android.com/blog/posts/jetpack-compose-november-2026-release)
- 应用列表清理和最近任务旧值转换使用 `apply()` 发布内存值并异步持久化。偏好合同迁移继续同步提交并返回真实结果。系统保存提示对 `/sdcard/` 的处理仅识别宿主消息中的旧路径拼写。控制中心的步数 View 由插件创建，继续使用原生主题和 `TextView`，只在该类声明 AppCompat Lint 例外。
- JDK 27 的 JVM 回归仍报告 DECK 测试夹具通过 `ReflectionHelpers` 写入 `final` 字段。后续用构造流程重建这些夹具，保留生产字段的只读合同与现有 JVM 访问限制。
- Python 3.15.2 和 PyYAML 6.0.4 的本地验证通过 763 项工具测试。JDK 27.0.1.1 下通过 4,602 项 JVM 测试、完整 Debug Lint 和 Develop/R8。安装器源码读取收敛至共用入口并复跑 27 项接线断言。应用搜索分配回归直接调用生产筛选器，其结果对应本地 JVM 测量。
- CodeQL Default setup 当前保留 Python / Actions，JS 已停用；两份 JS 随无消费者的设计工具删除。候选 `c156bc45` 的两项真实扫描无告警；日志解析器的指数回溯有独立超时复现与修复回归，另三项旧告警属于已移除、仅支持 npm/PyPI/Go 的辅助工具，不手工关闭 main 的历史告警。Java/Kotlin 的原 autobuild 因缺 JDK 27 失败。[手动构建试验](https://github.com/thetvplus/customiuizer-a14/actions/runs/42510958785) 已用 JDK 27.0.1 / Kotlin 2.4.21 / CodeQL 2.27.4 实际提取全部 429 个 Kotlin、5 个 Java 主源码及 3 个生成文件，Kotlin/Java 代码指标为 87,476/1,340 行，分析无告警；不据此扩大到未测工具版本或 Hook 行为。保留按需入口与提取完整性门禁，不新增定时扫描或重复 Python/Actions；SARIF 暂不上传 Security，持续 Java/Kotlin 告警接入仍待主线 Advanced 迁移。

## 验证与证据

| 证据 | 可复用范围与限制 |
| --- | --- |
| 当前源码 / Host / R8 | 依 [TESTING 的复用条件](../TESTING.md#证据复用)核对输入、环境、范围和实际结果；旧 Full、告警数、候选体积与中间 PASS 不充当当前状态 |
| 五轮集成续审 | 共享 Wi-Fi / Deck 的单次原生执行、跳过、普通异常 / fatal、能力独立失败及 loader 隔离继续由实际行为回归覆盖；精简后全量 Python 755 项无失败 / 跳过，必需独立 mutation 10/10 检出，生成输出确定性及文档检查通过。新增按键组合缺陷先在未修复实现上得到断言失败 |
| 设备准入与恢复 | 已授权在单一 xaga IN / A14 / HyperOS 1 目标临时安装候选，既有通知接管、原生媒体动作与释放、音量对照及宿主重建证据保存在忽略目录 `.di-evidence/runtime-coexistence/`；结束恢复原正式 APK、偏好与作用域并锁屏。该目标不是四份离线样本之一，也不证明后续候选或其它 ROM 已通过；完整 Deck、真实播放器双 UI 与性能边界仍按待验项 |
| 多 ROM 能力复核 | 2026-11-08 恢复并复用原 ROM Catalog / 官方 DexSQL 缓存，生产范围仅 duchamp CN、fuxi CN / TW、munch ID。新增媒体、电池、控制中心手势的 67 个所需声明逐样本匹配，媒体的 32 个资源名均存在；POCO 缺失 WindowElement 继续走既有 Legacy 准入，不扩大全 Launcher 路由。原 264 项生成目录未漂移。声明、Host 与实机边界见[兼容矩阵](../../COMPATIBILITY.md#a14-样本与能力准入)；本次私有收据在 `.di-evidence/rom-compatibility-receipt.json`，非第二套兼容数据库。索引中三份非 ZIP MiuiBooster.jar 不在本次核心合同证据内，不能当作有效定义源 |
| Hook 样板与选测 | 当前实现见 [AGENTIC_VERIFICATION](../AGENTIC_VERIFICATION.md)。真实叶子工具差异定向执行约 3.38 s，宽选工具约 127.38 s，范围不同；岛体轮廓由 87 个 owner 类收敛到 7 个实际消费者类并执行通过，共享尺寸仍宽选。不是整轮同倍提速 |
| Python 测试质量 | 清理重复存在性 / 字号 / 惰性工厂断言和 JVM 方法名伪证据；生成器遗漏 Kotlin 或仅 Kotlin 漂移的受控输入，旧检查通过，新检查均因断言失败检出。资源合并请求 2621→10；同机单次纯 Python 回归约 52.3→38.2 s，本地化约 10.42→0.58 s。未计六项既有 Gradle 集成，不外推整轮 CI 倍率；原始对照在忽略目录 `.di-evidence/python-test-quality/`。原 required-only、CI 和发布合同保持 |
| 设备性能与 Native | 当前准确候选的同配置对照、独立 ART / JNI 原型及待验边界见[实机成本与 Native 取舍](#实机成本与-native-取舍2026-11-08)。旧自动化退出不可信的通知采样继续排除；不宣称整机提速、零后台开销或 Native 已进入生产 |
| 原始材料 | ROM / iOS 原件、SQL / Smali、JUnit、APK / mapping、设备日志与 trace 私有留存；通知样板入口为忽略目录 `.di-evidence/verification-ii/`。实验环境按原值恢复并清理本次临时资源 |

逆向来源和仍有效的技术取舍保留在功能专题、[M03 通知合同](../rom-intelligence/M03_NOTIFICATION_CONTRACT.md)、[遗留语义](LEGACY_SEMANTIC_CALIBRATION.md)与[退役依据](A14_FEATURE_RETIREMENTS.md)。过程追溯可查[整理前的固定版本](https://github.com/thetvplus/customiuizer-a14/blob/2a2a21e12401df16fb316756eacd93db476cc232/docs/maintenance/A14_REFINEMENT_ROADMAP.md)，不得以其中被后续修正的方案覆盖当前代码。
