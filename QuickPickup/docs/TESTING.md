# 验证记录

验证日期：2026-12-19。环境：Windows，JDK 21，Android SDK Platform 35 / Build-Tools 36.0.0，Node.js 24.11.0（构建用），官方 Android Emulator 37.3.10 / API 35 x86_64（1080×2400，420 dpi）。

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
- 25 行以 `PASS` 开头的回归输出全部通过，包括：
  - 新增 `CustomCodeStoreTest`：`PASS: CustomCodeStore 30 local import/privacy checks`；
  - 新增 `ImageFitTest`：`PASS: ImageFit 4-direction fit and centering checks`；
  - 上游 Java 回归：URL 白名单、导航、广告 / 登录门禁、拼多多 bundle 适配、切页几何、待取页面刷新、退出隔离等；
  - 上游全部 22 个 `tests/*.test.mjs` 文件：菜鸟 / 淘宝 / 拼多多 / 京东页面投影、登录协议、订单 / 身份码提取、扫码可见性、主题、加载与刷新恢复等。
- 另有若干不以 `PASS` 开头但也通过的检查计数（如 `Site clearing queue/policy: 17 checks passed` 等）。
- `aapt2 dump badging`：`package: name='com.fairycrane.handycode' versionCode='46' versionName='0.9.3-quick4'`；`sdkVersion:'26'`；`targetSdkVersion:'35'`；`application-label:'取件快码'`。
- `aapt2 dump permissions`：仅 `android.permission.INTERNET`。
- `apksigner verify --verbose`：v2 = true，v3 = true；`Release` 构建的 `android:debuggable` 检查通过。
- 最终 APK：`dist/PickupCode-0.9.3-quick4-release.apk`，633687 字节，SHA-256 `bc7ecf733a6c8054ef030de31a066f2619527a566a4cb92580a697def1188cda`。
- 签名证书 SHA-256（本地生成，非商店发布密钥）：`8ca251576eca8c32b7c794155b31531e2998d9f88d4eda363362d4697ce5903e`。
- 源码构建自检：曾在解压到空目录的源码副本中执行 `npm ci --ignore-scripts`，并使用本机同一把 `.local/debug.keystore` 完成 Release 构建，退出码 `0`，新增测试同样通过。公开仓库和公开源码包不包含 `.local` 签名密钥；重新构建前请按 README 自行生成或提供本机签名密钥。重建 APK 同为 633687 字节，但因 ZIP 时间戳不同哈希会变化；安装请以“发布”文件夹的 APK 和对应 `.sha256` 为准。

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

## 3. 静态检查 / 未覆盖范围

- 已用 `aapt2 dump xmltree` 确认 `CustomIdentityActivity`、`CustomCodeViewerActivity` 均 `exported=false`，只有 `MainActivity` 导出。
- 已阅读新增代码确认本地图片路径不进入网络请求、日志或外部存储；`INTERNET` 为上游官方网页所需。
- 未在实体 Android 手机上做相机对屏扫码测试；未使用真实菜鸟 / 淘宝 / 拼多多 / 京东账号完成登录，也未验证真实待取订单里的取件码和实际驿站扫码。模拟器上能加载各平台官方登录 / 提示界面（如京东官方登录注册页），但真实账号、平台风控、会话有效期和上游 H5 的后续改版并不由本验证保证。菜鸟待取区的最终真实列表渲染也属于需要在本人账号上验收的范围。
- 未在 Android 8–14 实机逐版本验证；声明 minSdk 26，代码在 API 26 路径上有兼容分支，但仍以目标 API 35 模拟器为主要验证环境。
