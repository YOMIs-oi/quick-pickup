# 本分支改动清单

基线：HandyCode `0.8.8`，提交 `303897d43b6fa410f9a494afd1357b11b7f03bdf`。上游原有源码与文档保留在仓库中，原始说明移至 `docs/UPSTREAM_README.md`，本文件只列新增与修改。

## 1. 本地“我的身份码”

新增：

- `app/src/main/java/com/fairycrane/handycode/CustomCodeStore.java`
  - 存储目录为应用私有 `filesDir/custom_codes/`，每个码由 `<32位十六进制id>.img` 与 `<id>.meta` 组成；
  - `.img` 保存原始字节，保证条码不被二次压缩；
  - `.meta` 使用 UTF-8 / Base64 存名称与导入时间，名称清洗控制字符与首尾空白，最多 24 个 Unicode 码点；
  - 最多 12 张、单张 16 MB；写入用同目录临时文件 + 原子替换；失败会清理残留；id 白名单防止路径穿越；元数据损坏时回退到可用默认名而不是隐藏图片。
- `app/src/main/java/com/fairycrane/handycode/CustomCodeImages.java`
  - 只用本地 `BitmapFactory` 读取，按显示尺寸采样，避免大图 OOM；
  - 应用 EXIF 方向（照片竖拍 / 翻转），兼容截图无 EXIF 的情况；
  - 宽高上限 12000 像素，异常或解码失败返回空由界面提示。
- `app/src/main/java/com/fairycrane/handycode/CustomIdentityActivity.java`
  - 接收系统 `ACTION_OPEN_DOCUMENT` 选图，`image/*` + `EXTRA_ALLOW_MULTIPLE`；只读取授权 URI 一次后复制到私有目录，不申请读写存储权限；
  - 空状态、单张卡片、多张列表；显示名称、导入时间、缩略图；
  - “导入 / 从相册选择图片”、改名、删除二次确认；无效图片和达到上限的安全提示；
  - 跟随主界面 `theme_mode`，适配浅色 / 深色。
- `app/src/main/java/com/fairycrane/handycode/CustomCodeViewerActivity.java`
  - 内部页面（不导出），从 id 在本机查找图片；
  - 窗口亮度 `1.0`、`FLAG_KEEP_SCREEN_ON`，点击图片或“旋转”按 90° 旋转；
  - 退出 / 销毁时释放 Bitmap。
- `app/src/main/java/com/fairycrane/handycode/RotatingFitImageView.java`
  - 自定义 ImageView，通过 Matrix 在四个方向按旋转后的包围盒居中完整显示，不裁剪。
- `app/src/main/java/com/fairycrane/handycode/ImageFit.java`
  - 从 View 中抽出的纯几何计算，便于用 JVM 单元测试验证四向适配。

## 1.1 菜鸟标签补上待取包裹（0.9.1-quick2）

修改 `CainiaoPage.java`，未改官方取件页 URL 与白名单：

- 原有菜鸟身份码 WebView 保留在顶部；在身份码卡片真实高度（含放大后的高度）下方增加第二个 WebView；
- 第二个 WebView 加载与淘宝页相同的 `taobao.html` 投影页，但注入 `data-hc-parcels-only` 模式：
  - 隐藏第一张“身份码”卡片、退出入口、“添加包裹 / 添加手机号”等依赖主界面弹窗流程的入口；
  - 保留“待取包裹”标题、官方列表投影与刷新按钮，背景跟随浅色 / 深色主题；
  - 页面仍从 `pages-fast.m.taobao.com` 的官方身份入口下发本地组合标记，两个子 iframe 分别是原有的淘宝身份门禁页与 `TAOBAO_PARCELS_ENTRY` 官方待取页，因此同源 DOM 投影逻辑继续复用上游代码。
- 只有菜鸟官方身份页已出码且当前菜鸟标签可见时才显示待取 WebView；登录、授权流程、加载失败、刷新中或离开标签时隐藏，避免遮挡身份码 / 登录表单；
- 待取区使用独立滚动，位置随身份码卡片几何更新；切换标签时暂停 / 恢复 WebView，退出登录或重置会话时销毁；
- `goBack()` 在菜鸟身份码没有正在进行的官方流程但待取 WebView 有历史时，先返回待取 WebView 的上一页；
- 待取数据源仍是菜鸟 / 淘宝官方页面，不新增接口、不读取或搬运 Cookie，也不把拼多多登录态搬到淘宝。

## 1.2 添加入口、京东官方查询与悬浮返回（0.9.2-quick3）

- 菜鸟待取卡取消隐藏 `data-add-package` 与 `data-phone-manage`；通过 `@JavascriptInterface` 桥（只接收 `package` / `phone` 两个固定值）把点击交给 `MainActivity.openTaobaoParcelUtilityFromCainiao()`。
- `MainActivity` 不复制表单逻辑：切换到淘宝标签后，在已就绪的官方合并页上触发原来的“添加包裹 / 添加手机号”控件；允许这一次程序触发的官方新窗口请求，随后自动清除标记。手机号入口若尚未被官方页面投影出来，会在 5 秒内重试，超时则提示稍后再试。切回菜鸟标签时待取 WebView 调用 `HandyCodeRefreshParcels` 刷新。
- `MainActivity` 在 `browserFrame` 左上角增加原生“‹ 返回”悬浮按钮（`updateInlineBackButton()` 管理），淘宝 / 菜鸟的添加包裹、号码管理、添加手机号等 `popupView` / `phoneAddView` 显示时出现，调用原有 `goBack()`，支持先退回号码管理页再关闭；系统返回键仍保持原有行为。按钮颜色跟随主题。
- `JdPage` 标题栏增加“添加快递”“手机号查件”，两者打开京东物流官方查件页 `https://www.jdl.com/orderSearch`（通过系统浏览器 Intent）。它们不是京东商城订单接口，也不会把结果并入原生取件码列表；京东商城订单页本身没有添加手机号 / 任意运单的入口。
- 版本升至 `0.9.2-quick3`（45）。

## 1.3 菜鸟待取区恢复只读（0.9.3-quick4）

- 产品确认“菜鸟自己的添加包裹 / 添加手机号 / 独立退出登录”在现有官方身份码 H5 中不存在，因此撤销 0.9.2 的跨标签自动触发逻辑：
  - 删除 `CainiaoPage` 的 `ParcelActionListener`、`ParcelBridge`、`HandyCodeParcelsBridge` JavaScript 接口以及按钮上的内联事件；
  - 删除 `MainActivity` 的 `pendingTaobaoListAction`、`tryPendingTaobaoListAction`、`openTaobaoParcelUtilityFromCainiao` 和程序化窗口放行标记；`onCreateWindow` 恢复只接受真实用户手势；
  - `buildParcelsMarkup()` 重新隐藏 `.hc-actions a` 与 `[data-phone-manage]`，只保留刷新；
  - 在 `#parcels-content` 之前插入 `.hc-parcels-origin-note`：“待取及添加入口由淘宝 / 菜鸟官方流程提供；添加包裹、手机号请到‘淘宝’页操作。”，浅色 / 深色各自配色。
- 淘宝页原有“添加包裹 / 添加手机号”及官方内嵌流程不变；`MainActivity` 的悬浮“‹ 返回”按钮保留（适用于淘宝的添加与号码管理页面）。
- 菜鸟仍与淘宝共用登录态，所以退出入口仍在淘宝页且会同时退出两者；不在菜鸟页表面增加一个实际退出淘宝的按钮。
- 版本升至 `0.9.3-quick4`（46）。

## 2. 主界面与快捷入口

修改 `MainActivity.java`：

- 顶部右侧“淘宝”等标题与外观开关之间加入“我的码”按钮；
- 主题过渡时同步该按钮的文字色与背景；
- 冷启动额外参数 `open_my_codes=1` 和 `onNewIntent` 均打开 `CustomIdentityActivity`；打开前清除 extra，返回主界面不会再次弹出；
- 原有四平台选择、手势、WebView 生命周期和登录流程不在这一层改动；菜鸟页的扩展见 1.1。

修改 `AndroidManifest.xml` / `strings.xml` / `xml/shortcuts.xml` / `drawable/ic_my_codes.xml` / `styles.xml`：

- `applicationId` 仍为 `com.fairycrane.handycode`，当前版本为 `0.9.3-quick4`（46），应用名改为“取件快码”；
- 注册两个 `exported=false` 的内部 Activity；
- 静态快捷方式从 2 个补全为 5 个：菜鸟、淘宝、拼多多、京东、我的身份码；前四个仍复用 `MainActivity` 的 `provider` extra，我的身份码使用 `open_my_codes=1` 字符串 extra（避免 AAPT 对 shortcut `<extra android:valueType>` 的枚举校验问题）。

## 3. 测试与构建

- 新增 `tests/CustomCodeStoreTest.java`：30 项断言，覆盖名称清洗 / 长度 / Emoji、导入字节保真、排序、查找、非法 id、改名保留时间与字节、删除、12 张上限、16 MB 上限、空文件、损坏元数据回退。
- 新增 `tests/ImageFitTest.java`：对多种纵横比验证 0° / 90° / 180° / 270° 的缩放、居中、不越界、单轴贴满及边界输入。
- `build-android.ps1`：测试 classpath 增加两个新类；运行新测试；我的身份码测试把 `java.io.tmpdir` 指向构建目录（当前 DSH 执行环境中，子进程对系统 Temp 的写入被拒绝）；APK 名改为 `PickupCode-...`；release 记录名改为 QuickPickup 分支。
- `package.json` / `package-lock.json` 名称与版本更新；其余构建依赖不变。

## 4. 没有改动的东西

- 上游四平台的官方 URL 白名单、DOM 投影、登录 / 验证码交互、拼多多同源代理、京东订单识别、退出隔离、WebView 版本和手势；这些仍由上游回归集保护。
- 应用仍只声明 `INTERNET` 权限；没有新增存储、相机、短信、通知、无障碍权限。
- `allowBackup=false`、`debuggable=false`、`usesCleartextTraffic=false` 保持上游原值。
- 原有 MIT LICENSE 原文保留；新增代码随项目按 MIT 许可提供，并额外在 `NOTICE.md` 标明上游来源与改动。

## 5. 交付时人工验证发现并已修复的问题

在 API 35 模拟器上实际点击时发现了两处只读代码不易发现的缺陷，均修复并回归：

1. `CustomCodeViewerActivity.onCreate()` 在 `setContentView` 之前调用 `getWindow().getInsetsController()`，在 API 35 的懒初始化 `PhoneWindow` 上抛 `NullPointerException` 导致全屏页闪退。修复为先 `window.getDecorView()`，并在样式设置处判空。
2. 全屏旋转后图片空白 / 局部被裁：Matrix 旋转绕 drawable 原点后包围盒出现负坐标，且应使用旋转后的尺寸重新取 fit-scale。修复为统一计算旋转后的缩放、偏移；抽出 `ImageFit` 加入四向几何测试。

修复后重新构建、覆盖安装最终 APK 并重跑相关页面流程，最终 `logcat` 无 `FATAL EXCEPTION`。

## 6. 0.9.1-quick2 验证说明

- 在 API 35 模拟器上安装 Release APK，进入未登录的菜鸟标签，出现“需要使用菜鸟身份码，请先登录淘宝”的原有登录提示，无崩溃。
- 为验证无账号时无法走到的待取布局，在**独立临时副本**中注入仅测试用的 ready 状态，构建测试包后确认菜鸟页下方渲染出“待取包裹”卡片、显示刷新 / 加载状态且应用不崩溃；测试包未进入交付物，交付源码与 APK 中没有该测试钩子。
- 真实已登录账号下的菜鸟待取数据来源是上游已在淘宝页使用的官方待取投影，本次没有真实账号，因此“登录 → 官方待取列表渲染 → 真实取件码”的最终验收仍需在手机账号环境完成。
