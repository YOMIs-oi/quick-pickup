# 验证记录

验证日期：2026-12-19。环境：Windows，JDK 21，Android SDK Platform 35 / Build-Tools 36.0.0，Node.js 24.22.3，Android Emulator 37.4.4.0 / API 35 x86_64（1080×2400，420 dpi）。

## 1. 自动构建与回归

执行：

```powershell
$env:PATH="W:\.toolchain\node;$env:PATH"
powershell -NoProfile -ExecutionPolicy Bypass -File Q:\QuickPickup\build-android.ps1 `
  -Configuration Release -AndroidSdk W:\.toolchain\sdk -JavaHome W:\.toolchain\jdk\jdk-21.0.2
```

由于当前工作区位于中文路径，而 aapt2 在该终端下不能直接打开中文路径，本次先执行了 `subst W: <workspace>`、`subst Q: <07_取件快码>` 并以 W:/Q: 路径调用。`node_modules` 由 `npm ci --ignore-scripts` 安装，仅用于 Node 测试。

结果：

- 退出码 `0`，完成 `aapt2 → javac → 回归 → D8 → zipalign → apksigner` 全部 6 步。
- 27 行以 `PASS` 开头的回归输出全部通过，包括：
  - 新增 `CustomCodeStoreTest`：`PASS: CustomCodeStore 30 local import/privacy checks`；
  - 新增 `ImageFitTest`：`PASS: ImageFit 4-direction fit and centering checks`；
  - 上游 Java 回归：URL 白名单、导航、广告 / 登录门禁、拼多多 bundle 适配、切页几何、待取页面刷新、退出隔离等；
  - 新增 `tests/dashboard-parcels.test.mjs`：淘宝投影取件码 / 菜鸟共用列表和拼多多的源 DOM 提取、相同运单得到相同去重 key、`data-hc-parcels-only` 不作为第二个来源；
  - 新增 `tests/WaybillResultParserTest.java`：淘宝 / 拼多多的取件码标签解析、跨行取件码、驿站 / 快递柜识别、多个取件码时优先取运单号之后的最近一个、未就绪 / 无结果 / 运单号不能误当取件码；
  - 上游全部 22 个 `tests/*.test.mjs` 文件：菜鸟 / 淘宝 / 拼多多 / 京东页面投影、登录协议、订单 / 身份码提取、扫码可见性、主题、加载与刷新恢复等。
- 另有若干不以 `PASS` 开头但也通过的检查计数（如 `Site clearing queue/policy: 17 checks passed` 等）。
- `aapt2 dump badging`：`package: name='com.fairycrane.handycode' versionCode='49' versionName='0.11.0-quick7'`；`sdkVersion:'26'`；`targetSdkVersion:'35'`；`application-label:'取件快码'`。
- `aapt2 dump permissions`：仅 `android.permission.INTERNET`。
- `apksigner verify --verbose`：v2 = true，v3 = true；`Release` 构建的 `android:debuggable` 检查通过。
- 最终 APK：`dist/PickupCode-0.11.0-quick7-release.apk`，650144 字节，SHA-256 `590c34b50f369c5a43a6e10116222526e64e01fe5f1ff09908f268baaff0bbee`。
- 签名证书 SHA-256（本地生成，非商店发布密钥）：`8ca251576eca8c32b7c794155b31531e2998d9f88d4eda363362d4697ce5903e`。
- 源码构建自检：0.9.x 曾在解压到空目录的源码副本中执行 `npm ci --ignore-scripts`，并使用本机同一把 `.local/debug.keystore` 完成 Release 构建。0.10.0 的源码包由本轮已完整构建、回归的同一份工作区源码重新打包，并核对了压缩包与构建源文件一致。公开仓库和公开源码包不包含 `.local` 签名密钥；重新构建前请按 README 自行生成或提供本机签名密钥。重建 APK 会因 ZIP 时间戳不同而哈希变化；安装请以“发布”文件夹的 APK 和对应 `.sha256` 为准。

## 2. 模拟器界面与交互验收：本地身份码（0.9.0 实测，0.9.1 未改该部分）

0.9.0-quick1 的最终 APK 用 `adb install -r` 安装到 API 35 模拟器，清除应用数据后从快捷方式 extra `open_my_codes=1` 冷启动，以下均实际操作：

| 项目 | 结果 |
| --- | --- |
| 冷启动 direct to 我的身份码 | 进入 `CustomIdentityActivity`，空状态显示“仅本机保存 · 0 / 12”和导入提示 |
| 系统文件选择器单选 PNG | 成功导入，出现 1 张卡片和“已导入 1 张，仅保存在本机”Toast |
| 多选导入 PNG + JPG | 长按进入选择模式，选 2 项后计数变为 3 / 12；生成“我的码 2”“我的码 3”，均显示缩略图 |
| 无效图片（文本改名 .png） | 返回“未导入：请选择不超过 16 MB 且能正常打开的图片”，计数保持 2；应用无崩溃 |
| 改名 | 将“我的码 1”改为 HomeCode，列表立即更新；重新进入后名称仍在 |
| 删除 | 对“我的码 3”打开 `⋮ → 删除` 并二次确认，计数 3 → 2，且对应卡片消失 |
| 全屏出示 | `CustomCodeViewerActivity` 全屏黑底，图片完整 FIT；无裁剪，顶部有“关闭 / 旋转” |
| 高亮与常亮 | `dumpsys window`：viewer 的 `sbrt=1.0`、`fl=KEEP_SCREEN_ON`；`dumpsys power`：`mStayOn=true` |
| 旋转 | 从 0° 旋转 90° 后图片完整可见、水平 / 垂直居中；回退修复前的空白 / 裁切问题不再出现 |
| 深色模式 | 主界面切到深色后，从“我的码”进入列表，背景、卡片、文字、状态栏图标均为深色适配；退出再进保持 |
| 主界面入口 | 浅色 / 深色下顶部“我的码”按钮可见、可点，标题区未溢出 |
| 静态快捷方式 | `dumpsys shortcut` 列出 5 个已注册 shortcut：菜鸟、淘宝、拼多多、京东、我的身份码；`am start ... --es open_my_codes 1` 进我的身份码；`--es provider jd` 切到京东标签 |
| 覆盖安装保留数据 | 多次 `adb install -r` 后已导入的本地码仍存在（同一签名、allowBackup=false 不影响更新）；`pm clear` 后为空 |
| 最终运行日志 | 清空 logcat 后冷启动、导入、查看、旋转、切换主题期间未出现 `FATAL EXCEPTION` |

截图证据在交付目录 `截图/`。测试素材为脚本生成的假条码（含“示例身份码”“非真实取件码”等字样），未使用任何真实账号或真实身份码。

## 2.1 菜鸟标签待取包裹（0.9.1-quick2）

- Release APK 覆盖安装到 API 35 模拟器，清空 logcat 后启动，切到菜鸟标签；未登录时出现已有的“如果需要使用菜鸟身份码，请先登录淘宝”提示和“前往淘宝登录”按钮，无 `FATAL EXCEPTION`。
- 因为本次没有真实淘宝、菜鸟账号，正常流程到不了“已出码 → 待取包裹加载”分支。为检查这一分支的原生布局和生命周期，在**独立临时副本**（不进入交付物）中把 `CainiaoPage.showPage()` 的登录等待状态临时改成 ready，并把几何 data 设为手机尺寸，构建仅测试用的包后安装到模拟器：成功在身份码区域下方显示“待取包裹”标题、刷新状态和“正在加载”卡片；无崩溃、无 `FATAL EXCEPTION`。测试副本随后未用于任何交付文件。
- 该待取区复用的官方 URL 与 `taobao.html` 投影代码已经在 0.8.8 淘宝页回归和真机记录里验证过；本次新增的是把它以独立 WebView 挂到菜鸟身份码下方，强制状态测试只验证了布局与启动，不替代真实账号登录后的整条链路。
- 真实账号的“登录 → 菜鸟待取列表完成渲染 → 显示真实取件码 → 驿站扫码”仍未验证；若官方页面改版，待取区会和淘宝页一起受影响。未新增权限，清单仍只有 `INTERNET`。

## 2.2 增补入口与返回按钮（0.9.2-quick3；菜鸟自动跳淘宝的部分已在 0.9.3 撤销）

- Release APK 重新构建并安装到 API 35 模拟器：京东页的“待取包裹”标题栏在 1080×2400 / 420dpi 下完整显示“添加快递”“手机号查件”“刷新”，无重叠或截断；未登录时点进 JD 登录页不影响上方按钮布局。模拟器能解析 `VIEW https://www.jdl.com/...` 的默认 WebViewBrowserActivity，官方查件页本身未在本次无账号环境中完成查询。
- 为验证没有真实淘宝登录无法走到的分支，在独立临时副本（不进入交付物）中强制菜鸟进入 ready 并显示待取卡：截图确认菜鸟待取标题栏出现“添加包裹 / 添加手机号 / 刷新中”。点击“添加包裹”后，测试包确实切到“淘宝”标签并进入其登录 / 待取内嵌流程（没有真实账号，后续官方页面无法完成）；这验证了菜鸟按钮到淘宝流程的桥接和切换，不代替真实账号的端到端验收。
- 另一个独立临时副本在启动后强制打开淘宝的官方添加包裹内嵌弹层：确认左上角出现原生“‹ 返回”按钮；点击后按钮消失并关闭弹层回到取件页，应用未崩溃、无 `FATAL EXCEPTION`。测试包同样未进入交付物。
- 最终 Release 源码中无 `TEST-ONLY` 测试钩子；仅声明 `INTERNET` 权限。

## 2.3 菜鸟页恢复只读（0.9.3-quick4）

- 重新执行 Release 构建，退出码 `0`，25 行 `PASS` 回归全部通过；最终 APK 的 `aapt2` 包信息为 versionCode `46` / `0.9.3-quick4`，权限仍只有 `INTERNET`。
- 静态验证最终 DEX / 资源：包含菜鸟说明文案“待取及添加入口由淘宝 / 菜鸟官方流程提供”；不再包含 `HandyCodeParcelsBridge`、`openTaobaoParcelUtilityFromCainiao`、`pendingTaobaoListAction` 或 `ParcelActionListener`。`CainiaoPage.buildParcelsMarkup()` 再次隐藏 `.hc-actions a` 与 `[data-phone-manage]`，只保留刷新按钮；淘宝页添加流程与悬浮返回按钮代码未动。
- 0.9.3 没有重新跑模拟器界面测试：本轮改动是删除 0.9.2 已验证的跨标签桥接并添加只读说明，仍使用 0.9.1/0.9.2 已验证的待取卡布局；最终 APK 已完成编译、全量回归、签名与包检查，真实账号验收边界同前。
- 用户反馈说明（不在本版修改）：淘宝 / 菜鸟的“添加包裹”实际打开的是官方运单号查询表单，查询到某个运单不代表官方待取列表会永久保存它，也不代表本应用能替官方写入包裹；只有官方页面返回的待取记录才会显示在列表里。

## 2.4 统一仪表盘与合并待取（0.10.0-quick5）

- 最终 Release 安装到 Android 15 模拟器并清除应用数据后启动：首页为顶部“取件码”框（当前为淘宝），框内左上是“淘宝身份码”图标文字，框下为菜鸟 / 淘宝 / 拼多多 / 京东四个切换项，再下面是“待取包裹 / 四平台合并”及独立刷新按钮；旧底部玻璃导航默认不再占用高度。浅色 / 深色主题都做了截图检查，主题过渡结束后卡片、切换条、标题、刷新按钮和来源徽标颜色正确。
- 在独立测试副本（不进入交付产物）中放开“仅当 combinedDisplayed 才轮询”的测试条件，用 DevTools 把同一套合并页注入未登录 WebView，然后在官方同构 DOM 中放入**合成数据**（取件码、运单号、姓名、手机号均为测试字符串）。列表实际渲染为独立卡片：驿站名、24sp 取件码、详情行，以及右上角的来源徽标；第一张卡显示“菜鸟 · 淘宝 · 拼多多”（淘宝 / 菜鸟同一运单与拼多多重复，合并为一张），下一张拼多多独有包裹显示“拼多多”。这验证了合并、去重和来源徽标渲染，但**不等于真实账号页面已验证**。
- 在测试副本中注入 1 条淘宝 / 菜鸟 + 9 条拼多多合成项后：顶部可见 3 张卡和第 4 张的一部分；在列表区域上滑后可见第 5–8 张，身份码框、四平台切换条和列表标题位置不变，确认只有列表内部滚动、页面本身不动。期间无 `FATAL EXCEPTION`。
- 点四个平台选项中的“菜鸟”：身份码框内徽标与边框内内容换成菜鸟，所选高亮移到菜鸟，待取列表和来源徽标保持不变（在合成数据阶段验证）。这验证了“只有身份码框切换、列表不动”。从仪表盘点“完整页面”：恢复原来的全屏官方页面与底部导航，可看到官方登录页；点“聚合视图”回到仪表盘；系统返回键在完整页面且页面无内部返回时也会先回仪表盘。`我的码`、外观开关和原有页面结构仍可用。
- 明确未覆盖：没有真实电商账号，没有验证真实登录后的淘宝 / 拼多多 DOM 一定符合本轮合成测试使用的选择器；如果真实页面字段结构不同，提取器可能需要按实际 DOM 调整。合并列表不是私有 API，只读取官方已渲染内容；京东原生取件码提取由 `JdPage.dashboardParcels()` 进入同一原生列表，但其真实有待取订单的展示尚未实测。测试副本与注入数据未进入最终 APK、源码包或文档截图以外的产物。

## 2.5 仪表盘修整与放大铺满（0.10.1-quick6）

- 用户反馈后的修正复测（API 35 模拟器，1080×2400 / 420dpi）：最终 Release 覆盖安装后选择“京东”，身份码框顶部只显示“JD 京东身份码”，下方没有残留的原“身份码”标题；原来从框下面露出来的 JD 待取卡片也不再出现。四平台标题隐藏规则分别在淘宝 / 菜鸟合并页、拼多多页、菜鸟布局页与 JD 原生标题上实现；`MainActivity.buildUi()` 启动时即调用 `applyDashboardPageMode(!fullPageMode)`，`jdPage.setDashboardMode(true)` 首屏生效。
- 点击放大的验证（调试测试副本，不进入交付物）：在拼多多 WebView 中注入一个用于测试的身份码 `<img aria-expanded>` 和同版本 `pickup-motion.js`，用 `HandyPickupMotion.bindZoom` / `replace` / `setExpanded(true)` 模拟真实点击放大。原生 250ms 状态轮询检测到 `aria-expanded=true` 后，将身份码区域从 280dp 收起裁剪改为占满页面，实测 `window.innerHeight` 从 `280` 变为 `781`，平台切换条与待取列表隐藏；调用 `setExpanded(false)` 后原生恢复 280dp 仪表盘和切换条 / 列表。验证仅证明原生放大容器和恢复逻辑及同一份 `pickup-motion.js` 在测试 DOM 上可工作；**真实淘宝 / 菜鸟 / 拼多多 / 京东账号登录后的身份码点击未实测**。JD 额外调用 `refreshZoomBounds()` 把放大可用高度交给 `HandyJdIdentity.setAvailable`，此分支与真实 JD 身份码的联调仍待真实账号验收。
- 本轮 `build-android.ps1 -Configuration Release` 退出码 `0`，26 行 PASS 回归全部通过；`aapt2 badging` 版本 `48 / 0.10.1-quick6`，权限仍只有 `INTERNET`。

## 2.6 手动查询取件码（0.11.0-quick7）

- Release 构建退出码 `0`，27 行 PASS（含新增的取件码文本解析测试）；最终 APK versionCode `49` / versionName `0.11.0-quick7`，仅 `INTERNET` 权限。
- Android 15 模拟器（1080×2400 / 420dpi）安装最终 Release 并清空数据：待取标题栏出现“＋添加”。点击打开原生弹窗：标题“查询取件码”、两个平台选项“淘宝 / 拼多多”、单号输入框、取消与确定；输入 `YT1234567890123` 并确定（因软键盘弹出，按钮实测坐标移到 [553,1031][999,1141] 后点击）后弹窗关闭，显示“正在后台查询，请稍候…”。约 30 秒后弹出无结果提示，未向列表写入假记录，无 `FATAL EXCEPTION`。未登录的隐藏查询页显示“您需要登录才能继续访问”，之后已增加基于页面文本的提前识别，但该最后修改后的快速失败提示未重新在模拟器上逐字捕获；最终 Release APK 在修改后重新构建通过。
- 在独立测试副本（不进入交付物）中向本机记录预置一条合成 `ManualQuery` 并走真实保存路径：重启前后列表都显示卡片，驿站“示例大学东区取件驿站”、取件码“1-2-3456”、右上角来源“手动查询 · 淘宝”及单号 `TEST0000000001`，确认手动卡片渲染和 SharedPreferences 重启保留。该条数据是合成的，不是从官方查询页实际获得的。
- **未覆盖（核心边界）**：没有真实淘宝 / 拼多多账号，未能实际跑完“登录 → 官方页接收单号 → 官方返回取件码 → 解析并显示”的成功链路。输入框选择器来自官方公开页面 HTML（淘宝 `#J-search`、拼多多 `#id111s` / `.submit-btn`）；如果官方改版、需要短信 / 图形验证或结果文本不符合预期，查询会提示失败而不会生成卡片。对隐藏 WebView 的不可见性 / cookie 共享仅在代码层确认；其无障碍文本在模拟器 `uiautomator` 中仍可能被枚举，界面截图未见其显示。真实的成功提示、长按删除与关闭应用后继续查询等未逐一实机验收。

## 3. 静态检查 / 未覆盖范围

- 已用 `aapt2 dump xmltree` 确认 `CustomIdentityActivity`、`CustomCodeViewerActivity` 均 `exported=false`，只有 `MainActivity` 导出。
- 已阅读新增代码确认本地图片路径不进入网络请求、日志或外部存储；`INTERNET` 为上游官方网页所需。
- 未在实体 Android 手机上做相机对屏扫码测试；未使用真实菜鸟 / 淘宝 / 拼多多 / 京东账号完成登录，也未验证真实待取订单里的取件码和实际驿站扫码。模拟器上能加载各平台官方登录 / 提示界面（如京东官方登录注册页），但真实账号、平台风控、会话有效期和上游 H5 的后续改版并不由本验证保证。菜鸟待取区的最终真实列表渲染也属于需要在本人账号上验收的范围。
- 未在 Android 8–14 实机逐版本验证；声明 minSdk 26，代码在 API 26 路径上有兼容分支，但仍以目标 API 35 模拟器为主要验证环境。
