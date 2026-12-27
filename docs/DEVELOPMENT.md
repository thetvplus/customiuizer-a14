# 开发与构建

工程入口与授权边界见 [AGENTS.md](../AGENTS.md)；本页维护协作、环境、构建及生成输入，验证选择只见 [TESTING](TESTING.md#执行分级)。

## Git 与协作

`main` 的仓库 Ruleset 要求 Squash PR、线性历史和解决对话。日常禁止强推和删除，审批人数为零。月度唯一例外见[月度定版](RELEASE.md#月度定版)。签名提交、部署检查和锁分支保持关闭。合并检查只要求 `Fast CI`，范围见 [TESTING](TESTING.md#ci)。正式签名与发布须满足 [RELEASE](RELEASE.md) 的 exact main CI、来源和环境门禁。

- **首次写入、任务切换或冲突**。核对相关 Issue / PR、工作树、HEAD、Worktree 和目标远端。独立任务使用对应工作分支，记录范围和下一步。一个 Worktree 由一方写入；范围冲突时暂停重叠部分。
- **续接与交接**。沿用当前任务，刷新已变化的归属、授权和证据。共享写入前核对涉及的引用和 diff。远端不可用时将协作状态标为未知。交接记录任务入口、分支、HEAD、变更、验证、待办和推送状态。
- **分支清理**。先读回实际远端默认分支与目标引用，再核对开放 PR、关联 Worktree 和协作依赖。确认分支成果已等价纳入，且有可恢复来源后，逐支删除并读回。清理 Actions 运行与产物见 [RELEASE](RELEASE.md#actions产物与证明清理)。

### 主线提交与发行节奏

从最近实际公开的源码 Tag 核对累计 diff 和第一父提交。新版本的年月、序号、Android 升级与下载索引见[发行规则](RELEASE.md#版本与记录)。

1. 在任务分支保留可独立验证和回退的阶段提交。需要把多个任务纳入同一正式版时，用短期 `release/<version>` 分支整合，核对范围、冲突与各项验证，再发 Squash PR。
2. 每次发行前复审远端分支及其周边影响，检查 Actions 运行记录，对确认的问题做必要小修。每个日常版本的全部改动经同一个 Squash PR 合入 `main`，从上一实际公开版的源码 Tag 到新版本 Tag 只增加一个第一父提交。
3. Squash 标题采用 `release: <version> — <版本主题>`，主题取自用户可感知的变化。分支上的独立维护保留 `docs:`、`ci:`、`security:` 或 `fix:` 前缀，并写明具体对象。范围、取舍和验证写入 PR，用户变化写入双语 Changelog。
4. Squash 后按最终提交的树、有效差异和验证核对成果。用 `git rev-list --first-parent --count <上一公开Tag>..<新Tag>` 核对提交数。未发布的集成问题在合入前修正，主干不得堆叠同一版本的补丁提交。已公开 Tag 与签名来源保留。合并、Tag 和正式发布各自使用当前任务的明确授权。
5. 月度准备 PR 与日常发行分开。只有明确触发[月度定版](RELEASE.md#月度定版)时，由受保护的工作流替换当月连续过渡提交并验证原始父链。定版前后冻结其它主干写入，完成后各工作分支从新 main 重新整合尚未交付的差异，避免把旧日常链引回主干。

### Issue 收口

逐项对照 Issue 的完成条件和当前候选证据。代码已合入时记录实现来源；要求实机、视觉或组合验收的条目继续跟踪到相应证据通过。完成后说明覆盖范围，再按完成关闭。明确终止或转移跟踪的条目说明原因和后续入口，按对应状态关闭。公开记录遵循 [证据边界](../AGENTS.md#验证发布与证据)。

### 提交、推送与确认

已授权实施的开发任务通过必要验证并审阅完整 diff 后，默认 commit / push 到当前任务对应的工作分支，不再询问是否保存到远端；用户明确要求只读、暂不提交 / 推送或停止时优先遵守。长任务可按已验证且可独立回退的阶段成果提交、推送，不为每次改文件创建碎片提交。默认授权只覆盖任务工作分支；若当前在 main，先建立或切换到所属任务分支，不能据此直推 main、创建 Tag 或发布 Release。

推送前增量核对工作树、完整任务 diff、HEAD、分支归属、upstream / 目标引用及真实远端变化，不夹带未知修改。只 fetch 受影响的分支；远端已前进时先确认祖先关系和差异，按当前授权安全整合并补验受影响部分，不能 force push、覆盖其他 Agent 或跳过必要回归。首次推送显式指定任务分支并设置 upstream，不依赖可能指向其它分支的默认目标。

推送后使用 `git ls-remote --heads origin refs/heads/<任务分支>` 读回远端完整 SHA，与本地 HEAD 比较；只看 push 退出成功、本地 `origin/*` 或提交记录不足以确认送达。若命令超时、连接中断或返回不确定，先读回远端，确认是否已保存，再决定是否重试。收口默认要求有效成果已推送且工作树干净，并报告 HEAD、真实远端 SHA 及同步状态；未完成的推送必须明确标为未保存到远端，不把本地提交误报为成功，也不为凑干净状态丢弃未知改动。

### 本地 Git 网络与失败恢复

本机访问 GitHub 优先检测 `127.0.0.1:4573`，先确认端口可达及代理协议；端口开放本身不能证明代理可用。HTTP 以 CONNECT 代理响应确认，SOCKS 以相应握手确认，不假定端口类型；两种均支持时优先 HTTP。HTTP 代理使用 `http://127.0.0.1:4573`，确认 SOCKS5 后使用 `socks5h://127.0.0.1:4573`，其它 SOCKS 版本按实际协议配置。

确认可用后优先设置当前仓库、仅 GitHub URL 生效的本地配置，例如 HTTP 模式的 `git config --local http.https://github.com/.proxy http://127.0.0.1:4573`；SOCKS 模式只替换为已确认的协议。此配置属于本仓库的 Git 元数据（同仓库 Worktree 可共享），不写 global 配置或环境变量，不修改远端 URL、Git 身份、凭据或 TLS 校验，不加入跟踪的配置文件，也不影响 GitHub Actions 云端环境。保留原有配置以便回退；没有网络失败证据时不反复检测或改写已经确认有效的设置。

本机代理不可用时，单次命令恢复原有网络路径再尝试；若原先无代理，可用 `git -c http.https://github.com/.proxy= <原 Git 命令参数>` 临时绕过失效的本机代理，不影响其它项目。连接和传输使用短超时 / 低速退出并限制总等待；同一路径失败后先区分代理、网络、权限和远端拒绝，仅在条件改变或明确瞬时错误时重试一次，不能长时间原样重连。认证或权限拒绝不靠重试解决，也不改凭据或放宽安全限制；保留本地提交并报告实际阻塞。

GitHub CLI / API 仅作为已有 Git 网络故障证据下的备用路径。先核对远端引用和提交是否已经存在，复用已上传对象，只补缺失对象；重试不能盲目重新上传或重建提交。确需通过 Git data API 保存时，必须保持原 tree / commit 完整 SHA，核对父提交和目标引用，仅作非强制更新，最后独立读回；无法保持来源或安全确认时停止远端写入并明确未完成。不另建推送系统或持久化状态数据库。

## 环境

- 使用 JDK 27.0.1.1，`JAVA_HOME` 指向 JDK 根目录。构建 CI 与正式签名固定到 Temurin 27.0.1.1+4。Gradle daemon 与 Java toolchain 使用 27，Java / Kotlin 字节码目标统一为 27（class 主版本 71）。D8 / R8、Host 测试和 A14 运行期 API 分别验证。
- Gradle Wrapper 固定发行包版本和官方 SHA-256。更新 JDK 后核对 daemon、编译工具链及 JVM 测试实际选择的运行时。CI 的 Temurin 安装保留强制下载和签名验证。
- 开发、CI 与签名构建使用 [.python-version](../.python-version) 的 Python 版本。运行 `python -m pip install -r tools/requirements.txt` 安装工具依赖。Windows 可设置 `$env:PYTHONUTF8='1'` 统一子进程编码。
- 编译使用 Android SDK 37.2 与 Build Tools 37.0.0，安装项见 [ci_install_android_sdk.sh](../tools/ci_install_android_sdk.sh)。APK 验证与两类夹具构建共用这组版本。本机 `local.properties` 的 `sdk.dir` 指向 SDK 根目录，不入库。compileSdk 不改变 minSdk / targetSdk 34 的运行边界。
- 使用仓库 wrapper；版本以 [libs.versions.toml](../gradle/libs.versions.toml)、[根构建](../build.gradle.kts)、[app 构建](../app/build.gradle.kts) 和 [wrapper 配置](../gradle/wrapper/gradle-wrapper.properties) 为准。
- PowerShell 按目录与 `rg -g '*.kt'` 等过滤器检索，不向工具传入未展开的路径通配符。经 Python / 受管执行器启动 Gradle 时使用绝对 `gradlew.bat` 路径（`verify.py` 已处理），避免把 POSIX 的 `./gradlew` 传入 Windows 子进程。

日常构建复用 Gradle daemon、配置缓存和任务输出缓存。Gradle 堆上限为 2 GiB，Kotlin daemon 继承堆上限。签名作业按[发行规范](RELEASE.md)关闭配置缓存。

默认使用官方仓库。`-PuseChinaMirrors=true` 选择已有镜像，libxposed 始终独占 Maven Central。[依赖校验](../gradle/verification-metadata.xml)覆盖 libxposed、DexKit、cxx 和 FlatBuffers 的构建产物与元数据。升级时按 Maven Central 原件核对 SHA-256。构建工具与 APK 的 FlatBuffers、Kotlin 可能来自不同 classpath，按实际解析图审查。

## 日常验证

[TESTING](TESTING.md#执行分级)统一维护 Quick / Standard / Deep / Release 的命令和复用条件；其余章节解释各层证明范围。

升级可为安全、能力、兼容或维护；保留官方来源、差异、回退和相应回归，不自动授权合并或发布。性能证据见 [OPTIMIZATION_GATES](OPTIMIZATION_GATES.md)。

## 构建与生成物

```powershell
.\gradlew.bat :app:assembleDebug
.\gradlew.bat :app:assembleDevelop :app:lintVitalDevelop
```

| 变体 | 用途 |
| --- | --- |
| debug | 诊断；带 `-debug`，不混淆、不收缩资源 |
| develop | R8 / 资源收缩与 CI 检查，默认未签名 |
| release | 正式候选，授权及外部签名按 [RELEASE](RELEASE.md)；无正式签名时带 `-unsigned` |

输出在 `app/build/outputs/`。设置唯一来源为 `app/settings/prefs_*.json`；`generatePreferenceArtifacts` 生成按需 Compose 模型工厂、非 UI 搜索索引和偏好目录到 `app/build/generated/`，不手改或提交生成物。

保持单一 app 模块，只有独立构建 / 分发合同才新增模块。生产辅助 API 按 A14 实际消费者维护；开发采样不嵌入生产源码，测试与替身只放 test 源码集。三个变体的 provenance 由同一注册函数维护，仍各有独立目录、任务及消费依赖，release 独有完整 sourceCommit。默认构建使用同一 Git HEAD 提供完整 SHA 和八位 revision，显式 revision 供 CI 与诊断构建使用。构建配置变化后用实际合并 assets 验证隔离，不能仅看脚本文本。

设置生成任务按相对路径跟踪 Python 版本声明、settings JSON、schema / Kotlin 生成器脚本，Kotlin 声明输入限定 `mods/utils/feature/`。普通 Hook / Java / UI 改动不应重生成设置；新增偏好声明移出 feature 目录时同步生成依赖。回归须将限定输入结果与全源码扫描逐字节比较。

生成 res / Kotlin 和各变体 provenance assets 用 AGP `addGeneratedSourceDirectory` 声明消费依赖；独立 lint 的 provenance 依赖用公开 PreBuild 生命周期 API 注册，不匹配内部任务名。

Develop 和 Release 使用 AGP 的 optimization 开关；模块规则由 [keepRules 源集](../app/src/main/keepRules/module.keep)提供，Manifest 组件的名称和构造器由 AAPT2 保留。R8 的 HyperOS 缺失类规则按完整类名覆盖 `compileOnly` 框架声明中的私有类型。新缺失类先核对引用方与最终 DEX。Xposed 入口随 R8 改名同步写入 `META-INF/xposed/java_init.list`。

Feature / routing 变化后运行 `python tools/extract_process_matrix.py`，检查 JSON / CSV diff 及 [确定性门禁](TESTING.md#独立故障验证)。ROM / APK / mapping / 日志与签名材料按根规则留在忽略目录或仓库外。

页面导航文档按需运行 `python tools/generate_feature_map.py`，过期检查用 `--check`；`python tools/check_docs.py` 检查仓库 Markdown 的本地链接、锚点和图片。两者独立于 Gradle，不改变分页 / 搜索 / 偏好目录生成物。职责与更新标准见 [DOCS_STYLE](DOCS_STYLE.md)。
