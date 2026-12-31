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

## 1.4 统一仪表盘与四平台合并待取（0.10.0-quick5）

- 首页重排（`MainActivity.buildUi()`）：移除旧底部玻璃导航的默认占用；`viewport` 放进固定高度的 `identityFrame`（292dp→最终 280dp）并裁剪，只在顶部露出当前平台身份码卡。身份码卡左上叠加 `identityBadge`（平台图标 + “菜鸟/淘宝/拼多多/京东身份码”）。四个平台按钮移到 `identityFrame` 下方的 `dashboardSwitchRow`，选中态跟随主题，不再使用底部导航；`selectPage / completeSelection` 原有翻页动画只在裁剪后的身份码区域内播放，动画时徽标淡出、完成后更新并淡入。右上角保留“我的码”和外观开关，“完整页面”按钮切换原整页模式（重新显示底部导航和完整官方页面，用于登录、添加、退号、退出）。
- 合并列表（新增 `PickupEntry.java`、`assets/dashboard-parcels.js` 及 `tests/dashboard-parcels.test.mjs`）：身份码框下方是 `dashboardPanel`，标题“待取包裹 / 四平台合并 · 同一包裹只显示一次”，内容为独立 `ScrollView` + 原生 `parcelCard`。页面根布局仍是 `LinearLayout`，不滚动；列表超过高度时只滚动 `parcelScroll`。卡片包含驿站名、24sp 取件码、详情与右上角来源徽标。
- 数据读取全部只读来自官方已渲染内容：
  - `MainActivity.pollParcels()` 每 1.5 秒从已加载的淘宝 / 菜鸟合并页调用 `window.HandyCodeDashboardParcels()`，从拼多多页面调用同名函数，从 `JdPage.dashboardParcels()` 读取京东订单快照；
  - `dashboard-parcels.js` 对淘宝 / 菜鸟读取投影中由 `clone()` 标注的 `[data-hc-code]`（字体较大 / 加粗的取件码文本），对拼多多读取源 DOM 的 `.package-code-value` 等稳定字段；
  - `PickupEntry.merge()` 以规范化后的 key 去重并合并来源标签；有运单号时使用 `waybill:<运单号>` 作为跨平台 key，没有时退回平台 + 取件码 + 驿站；
  - 淘宝 / 菜鸟同一份官方数据标记为“菜鸟 · 淘宝”；与拼多多重复时徽标合并为“菜鸟 · 淘宝 · 拼多多”；不会为同一运单重复出卡。
- 完整页面的数据展示靠 dashboard 样式控制：`taobao.html` 新增 `html[data-hc-dashboard]` 隐藏第二张“待取包裹”卡与退出按钮；`pdd-layout.js` 新增同属性隐藏第二张 PDD 卡；`JdPage.dashboardMode` 隐藏原生京东包裹区。切到“完整页面”时去掉这些限制；回聚合时还原并滚回顶部。`PddPage` 新增 `readDashboardParcels / setDashboardMode / refreshDashboardParcels / scrollDashboardTop`，`JdPage` 新增 `dashboardParcels / setDashboardMode / refreshFromDashboard / scrollDashboardTop`，`CainiaoPage` 新增 `scrollDashboardTop`。
- 列表右上角“刷新”会触发淘宝 `HandyCodeRefreshParcels`、拼多多“待取包裹刷新”控件和京东 `reload()`；`onResume/onPause/onDestroy` 管理轮询生命周期，退出站点数据时清空快照。
- 已知边界（已写入 README）：这是基于 DOM 的适配，没有真实账号验证；若官方 DOM/CSS 字段改变，列表可能暂时识别不到包裹。京东官方物流官网查询仍不并入商城订单待取列表。完整页面、身份码框、我的码、主题和自定义身份码功能保留。
- 版本升至 `0.10.0-quick5`（47）。

## 1.5 仪表盘修整：框内标题、JD 精简模式、放大占满（0.10.1-quick6）

- 四个平台的身份码框都隐藏自身原有“身份码”标题，让 `identityBadge`（图标 + “菜鸟 / 淘宝 / 拼多多 / 京东身份码”）成为框内唯一标题：
  - `taobao.html`：`html[data-hc-dashboard] .hc-card:first-of-type>.hc-heading h2{visibility:hidden!important}`；
  - `pdd-layout.js`：`html[data-hc-dashboard] .hc-pdd-card:first-child>.hc-pdd-heading h2{visibility:hidden!important}`；
  - `cainiao-layout.js`：`html[data-hc-dashboard] #hc-cainiao-card h2{visibility:hidden!important}`，由 `CainiaoPage.dashboardMode` 在 `inspect()` 的 update 脚本里切换 `data-hc-dashboard`；
  - `JdIdentityCard.setDashboardMode(true)` 将原生标题设为 `INVISIBLE`，`JdPage.setDashboardMode()` 透传。
- `MainActivity.buildUi()` 末尾新增 `applyDashboardPageMode(!fullPageMode)`，启动时就调用 `jdPage.setDashboardMode(true)`（此前 JD 的 `dashboardMode` 默认 false，只有切换“完整页面”时才更新，导致徽标后露出原“身份码”标题和原待取卡片）。同时 `applyDashboardPageMode` 增加 `cainiaoPage.setDashboardMode`，并把仪表盘徽标高度调到 38dp、顶部 14dp，完整盖在原标题位置上。
- 身份码放大修复：新增 `zoomPoll`（250ms，仅在 activity resumed 且非完整页面时）、`requestIdentityExpanded`（各页读取 `[aria-expanded=true]`）、`collapseCurrentIdentityZoom`。`setIdentityZoomExpanded(true)` 把 `identityFrame` 从固定 280dp 改成 weight=1，隐藏 `dashboardSwitchRow`、`dashboardPanel` 和 `bottomBar`，使官方 `pickup-motion.js` / JD `jd-identity.js` 的放大动画能使用完整 WebView 高度；`false` 时恢复高度和仪表盘，并滚回顶部。
- `PddPage.readIdentityExpanded/collapseIdentityZoom`、`CainiaoPage.readIdentityExpanded/collapseIdentityZoom`、`JdPage/JdIdentityCard.readIdentityExpanded/collapseIdentityZoom/refreshZoomBounds` 提供读取与还原；JD 在放大后 140ms 调用 `refreshZoomBounds()`，按新的 `results` 高度更新 `HandyJdIdentity.setAvailable`。`goBack()` 在放大时先收回，`setFullPageMode(true)` 在放大时先收回；`updateNavigationEnabled` 在放大时禁用翻页滑动。`onPause/onResume/onDestroy` 启停 zoom 轮询。
- 版本升至 `0.10.1-quick6`（48）。

## 1.6 原生弹窗与后台手动查询（0.11.0-quick7）

- 标题栏新增 `dashboardAdd`（“＋添加”），点击 `MainActivity.showAddWaybillDialog()` 打开原生 AlertDialog：上选淘宝 / 拼多多，中间 `EditText` 输入 5–32 位字母 / 数字并校验，下方取消 / 确定。说明文案明确“只加入本软件的‘手动查询’，不会写入平台待取列表”；菜鸟、京东没有官方按单号查取件码入口，不提供假入口并提示原因。
- 新增 `WaybillQueryManager.java`：在 `MainActivity.buildUi()` 末尾创建并添加到根布局的 1×1 不可见 WebView（同 CookieManager 登录态）。`query()` 对应淘宝 `TAOBAO_ADD_PACKAGE_ENTRY` 与拼多多 `https://m.pinduoduo.net/mdkd/add-package`；JS 自动设置官方页面输入框（`#J-search` 回车 / `#id111s` + `.submit-btn`），轮询页面可见文本直到超时 30 秒。检测 URL 的 login/passport 以及淘宝未登录提示“您需要登录才能继续访问”，输入框不存在、网络错误、SSL 失败等都有明确失败提示，不写入记录。
- 新增 `WaybillResultParser.java`（public，纯 Java，可单测）：从官方页面可见文本优先提取“取件码”标签后的字母数字 / 货架号，其次匹配带连字符的取件码并优先取运单号之后最近的一个；排除运单号本身、中文片段和纯标签文字，提取驿站 / 快递柜等地点行。识别不到时返回 null，不伪造结果。
- `MainActivity.onWaybillQueryResult()`：成功时构造 `ManualQuery`（platform / waybill / code / station / detail）写入 `SharedPreferences` 的 `manual_queries`，并 `renderParcelList()`；卡片来源徽标为“手动查询 · 淘宝 / 拼多多”，与官方来源同样按 `waybill:` key 去重（已有官方条目时不重复显示手动卡），持久化在本机并在重启后加载。长按手动查询卡片可确认删除本机记录（`confirmRemoveManualQuery`），不影响官方账号。
- 待取列表脚注更新为说明手动查询仅存本机、不代表官方待取；并新增 `截图/07-手动查询取件码-合成测试数据.png`、`截图/08-查询取件码弹窗.png`（均为合成示例）。
- 新增 `tests/WaybillResultParserTest.java`，并在 `build-android.ps1` 的 Java 回归列表与测试运行中登记（`WaybillResultParser` 也在测试 javac 列表）。版本升至 `0.11.0-quick7`（49）。

## 1.7 后台直查增强、生命周期修复与界面美术重排（0.12.0-quick8）

- **后台查询引擎升级（`WaybillQueryManager.java` / `WaybillResultParser.java`）**：
  - 将后台 WebView 从 `1×1` 改为放置于不透明主界面之后的完整移动端视口 `FrameLayout` 容器，保证 H5/React 页面正常排版和事件响应，空闲时暂停并隐藏。
  - 新增 FIFO 任务队列与 `auto` 自动平台回退（优先查询已登录平台，未命中自动切换另一平台），实时通过 `onProgress` 更新列表中的查询卡片；支持单条取消。
  - 增强表单/按钮选择器回退与按 generation 隔离的状态标记（`data-hc-wq-gen`），防止连续查询读到旧 DOM；支持提前识别登录、安全验证和明确“未查询到”提示。
  - `WaybillResultParser` 新增日期/热线误识别防护、快递公司识别、更多取件码标签、`detectProblem()` 状态分类以及 `extractWaybill()` 剪贴板短信单号提取。
- **应用缺陷修复（`MainActivity.java` / `JdPage.java` / `PddPage.java` / `CainiaoPage.java`）**：
  - `JdPage` 在 `dashboardMode` 下隐藏 `logout`，新增不破坏后台暂停态的 `refreshFromDashboard(boolean activeTab)` 与 `isShowingLoginOrError()`；`PddPage` 同步提供 `refreshDashboardParcels(boolean activeTab)` 与 `isShowingLoginOrError()`。
  - `CainiaoPage` 的未登录提示面板适配紧凑仪表盘高度，点击“前往淘宝登录”自动打开完整页面淘宝登录。
  - `MainActivity` 在当前平台处于登录/报错态时自动隐藏 `identityBadge`；完整页面下恢复 `titleViewport` 平台标题；修复 `dashboard-parcels.js` 注入位置至 `</body>` 前；修复无登录态时列表永久显示加载中的问题。
- **界面美术与交互重排（`AppTheme.java` / `MainActivity.java`）**：
  - `AppTheme` 新增柔和强调色、平台分色与浅底徽标 token；统一顶部按钮 34dp 高度与水波纹描边胶囊；四平台切换条升级为圆角卡片分段底座；包裹卡片加入左侧平台色条、分色来源徽标、等宽大号取件码、一键复制以及查询中/待查/空状态卡片；“添加包裹”弹窗支持 3 段平台选择与剪贴板智能粘贴。
- 扩展 `tests/WaybillResultParserTest.java`，版本升至 `0.12.0-quick8`（versionCode 50），全量 Java 与 23 个 Node.js 回归测试及 Release 签名校验通过。

## 1.8 双通道后台物流追踪、在途列表与到站自动流转（0.13.0-quick14）

- **纯 Java 物流解析与状态机（`LogisticsParser.java` + `tests/LogisticsParserTest.java`）**：
  - 过滤广告/领券促销行，支持顺丰/圆通/中通/申通/韵达/极兔/京东/邮政/EMS 等快递公司名提取与单号前缀兜底。
  - 严格区分中转枢纽（转运中心/分拨中心/网点→`IN_TRANSIT`）、派送中（`DELIVERING`）、到达站点/快递柜/代收待取（`ARRIVED`，含“驿站代收/已签收待取”保护）与真正本人取走/签收（`PICKED_UP`）。
  - 到达站点时复用 `WaybillResultParser` 提取可能内嵌的取件码与驿站/快递柜名称；识别顺丰等手机后4位校验提示。
- **双通道后台物流查询器（`LogisticsQueryManager.java`）**：
  - 复用不透明主界面后完整视口后台 WebView + FIFO 队列模型，空闲时 `about:blank` + `INVISIBLE` + `onPause()`，拦截所有非 `http/https` 协议及非目标域跳转。
  - 通道 1 查询 `m.kuaidi100.com/app/query/?nu=...` 读取完整 `alllists` / DOM 节点并支持手机后4位校验；失败或遇人机校验时不绕过，自动回退至通道 2（淘宝/菜鸟 `school-search-ssr`）补充轨迹或已到站取件码。
- **方案 A 界面布局与到站自动流转（`MainActivity.java` / `AppTheme.java`）**：
  - 下半屏采用「待取包裹 / 在途物流」双标签分段胶囊 + 独立计数徽标；统一「＋ 添加」弹窗支持「追踪物流 · 自动转待取」与「直接查取件码」双模式，并支持备注与手机后4位选填。
  - `TransitParcel` 持久化至 `SharedPreferences`（`transit_parcels`），在途卡片支持点击展开/收起完整垂直时间轴、复制单号、改备注、填后4位、单条/批量刷新与删除。
  - 到站自动流转：`LogisticsParser.State.ARRIVED` 命中或官方待取列表同步到同单号时自动将包裹从「在途物流」移入「待取包裹」，无内嵌取件码时自动入队 `WaybillQueryManager` 补查取件码；直接查取件码命中 `IN_TRANSIT` 时自动转入「在途物流」追踪。
- 版本升至 `0.13.0-quick14`（versionCode `56`），11 项 Java 单测与 23 项 Node.js 回归测试全部通过，v2/v3 签名与单 `INTERNET` 权限校验通过。

## 1.9 淘宝首次登录卡加载根治与全量体检修复（0.13.1-quick15）

- **淘宝登录加载链路修复**：
  - `UrlPolicy` 新增 `hasTaobaoSessionCookie()` 与 `havana.` 登录域识别（并在 `UrlPolicyTest` 中新增用例）；`TaobaoLoginTheme` 同步放行 `https://havana.taobao.com`。
  - `MainActivity.shouldInterceptRequest()` 仅在存在有效淘宝会话 Cookie 时才走 `servedDirectCombined`，避免首次安装/未登录用户卡在隐藏 `iframe`。
  - `taobao.html` 在 `#identity-source` 命中 `recover() === 'login'` 或跨域 `SecurityError` 时发送 `__HANDYCODE_PHASE__:login` 主动触发回退。
  - `MainActivity.revealTaobaoLoginFallback()` 宽限期满后无条件撤掉 `transitionPanel`，不再因非标准登录/风控形态把页面死盖至超时。
  - 聚合视图下新增 `loginExpandPill`（「展开完整页面登录 ›」），避免 276dp 矮框裁切登录与滑块界面。
- **全量体检问题一并修复**：
  - `PddPage` 新增 `tabActive` 标志，修复非当前标签触发 `refreshDashboardParcels(false)` 后 4.5s 不再 `pausePage()` 的后台耗电问题。
  - `WaybillQueryManager` 与 `LogisticsQueryManager` 新增 `pause()`/`resume()` 与剩余超时保存，随 `MainActivity.onPause()/onResume()` 同步启停；`onSaveInstanceState` 持久化 `activeDashboardTab`。
  - `ManualQuery` 新增 `note` 字段并在 `transferArrivedParcelToPickup()` 与 `onWaybillQueryResult()` 间保留合并，不再丢失包裹备注。
  - `LogisticsQueryManager` 去除 `; wv)` UA 标记并为顺丰后4位校验增加 DOM 输入框/按钮提交兜底。
  - `CustomIdentityActivity` 改用单线程 `ExecutorService` 异步解码缩略图并在 `onDestroy()` 关闭；`SiteDataClearer` 补全旧版 WebView 退登子域；清理 `MainActivity` / `CainiaoPage` 残留的 `@@DASHBOARD_PARCELS@@` 替换死代码。
- 版本升至 `0.13.1-quick15`（versionCode `57`），全量 11 项 Java 单测（含 55 项淘宝路由/会话用例）与 23 项 Node.js 回归测试全部通过。

## 1.10 并发极速查物流、查取件码提速与京东同步根治（0.14.0-quick16）

- **在途物流查询引擎重构（`LogisticsQueryManager.java` / `LogisticsParser.java`）**：
  - 新增 Stage 0 并发 HTTPS 直查通道（3 并发线程池）：通过 `autoComNum` 解析最多 4 个候选 `comCode`（附加单号前缀映射 `guessComCodeByPrefix`），直查 `m.kuaidi100.com/query` JSON 接口，单条延迟从 5–30s 降至 ~0.3–0.8s，且纯数字单号自动轮试多个候选快递，显著提升命中率；仅在限流/异常或需官方补充时回退禁用图片的 WebView / 淘宝通道。
  - `LogisticsParser.filterNodes()` 过滤“查无结果 / 暂无物流信息 / 参数异常”等占位文案，避免结合 `state=3` 被误判为 `PICKED_UP`。
- **后台取件码查询优化（`WaybillQueryManager.java` / `WaybillResultParser.java`）**：
  - 后台 WebView 启用 `setBlockNetworkImage(true)` / `setLoadsImagesAutomatically(false)`；`auto` 模式按本地 Cookie 自动跳过未登录平台；为拼多多 `_app-*.js` 增加磁盘缓存；缩短轮询节奏并在淘宝页等待 `[class*="loading--"]` 挂载后再触发提交。
- **京东包裹同步修复（`JdPage.java` / `JdIdentityCard.java` / `jd-orders.js` / `MainActivity.java`）**：
  - 修复 `JdPage.refreshFromDashboard(false)` 未调 `schedule()` 导致后台刷新直接超时的问题；修复 `identityChanged()` 仅在 `loginVisible` 时才 `reload()` 的漏同步问题；开启京东子域第三方 Cookie；新增 `onOrdersChanged` 实时推送仪表盘。
  - `jd-orders.js` 支持 JSONP、`data/result.orderList`、`orderInfoList`、`waybillCode` 提取（用于跨平台 `waybill:` 去重）、扩展驿站/丰巢到站匹配及 SPA 卡片 DOM 兜底。
- **交互细节完善（`MainActivity.java`）**：
  - 暂未查到取件码的卡片新增一键「查物流」入口；京东“网页端暂无取件码”卡片可点击直达京东页；在途列表新增「清理已签收记录」一键清理。
- 版本升至 `0.14.0-quick16`（versionCode `58`），11 项 Java 单测与 23 项 Node.js 回归测试全部通过。

## 1.11 边界与并发缺陷补齐（0.14.1-quick17）

- `LogisticsQueryManager` 将 `httpInFlight`/`cancelledWaybills` 升级为单调递增 `httpSeq` + `activeHttpTokens`，彻底消除同一单号快速“取消→重查”时的并发竞态。
- `jd-orders.js` 的 `domOrders()` 新增 DOM 容器去重与 `dom_` key 归一，并在 `tests/jd-orders.test.mjs` 新增回归断言。
- `MainActivity.onWaybillQueryResult()` 在手动查出取件码时自动退役「在途物流」同单号记录，查出已签收时同步更新状态；`canUseTaobaoFallback()` 结合 `hasTaobaoSessionCookie()`，避免冷启动漏掉淘宝补充通道；`logoutListener` 改为按退出平台精准移除 `parcelSnapshots`。
- 版本升至 `0.14.1-quick17`（versionCode `59`），11 项 Java 单测与 23 项 Node.js 回归测试全部通过。

## 1.12 全量体验升级与桌面小组件（0.15.0-quick18）

- **新增零依赖下拉刷新容器（`PullRefreshScrollView.java`）**：仅在 `scrollY == 0` 且纵向主导下拉时生效，橡皮筋阻尼并在松手超过阈值后触发 `refreshAllParcels()`，不干扰内部水平滑动与翻页。
- **新增浅/深色自适应桌面小组件（`PickupWidgetProvider.java` + `res/layout/widget_pickup.xml` + `res/xml/pickup_widget_info.xml` + `values/widget_colors.xml` / `values-night/widget_colors.xml`）**：零新增权限，缓存变更才推送更新，支持显示待取总数与前 3 条取件码。
- **在途物流增强（`LogisticsParser.java` / `LogisticsQueryManager.java` / `MainActivity.java`）**：新增 `COMMON_COURIERS`、`courierNameForCode()`、`stateSortOrder()`、`formatRelativeTime()`（均已补齐单测）；支持 `forcedComCode` 手动换快递定向重查、派送中置顶/已签收沉底自动排序、15 分钟冷却静默自动刷新、展开卡片水平可滚动作条（含一键「查取件码」）。
- **待取体验增强（`MainActivity.java`）**：打开添加弹窗自动感应剪贴板单号并展示轻提示胶囊；待取包裹 ≥ 2 件自动按驿站分组；新增 `showBigPickupCodeDialog()` 大字出示弹窗（直接在弹窗独立窗口提亮保常亮，不与主窗口 `scanWatch` 冲突）。
- **内存优化（`ThemeTransition.java`）**：`clearFrame()` 与 `PixelCopy` 取消/失败分支显式回收截屏 `Bitmap`。
- 版本升至 `0.15.0-quick18`（versionCode `60`），11 项 Java 单测与 23 项 Node.js 回归测试全部通过。

## 1.13 查包裹全链路提速（0.15.1-quick19）

- `WaybillQueryManager.java`：新增 `prewarm()` / `clearPrewarm()` 在添加弹窗打开期间预加载官方查件页，`startCurrentAttempt()` 直接复用干净预热页（60ms 首检）；新增 `onPageCommitVisible` (120ms) / `onPageFinished` (80ms) 即刻唤醒轮询；淘宝查件脚本填单后 70ms 页内自动点击提交（`submitted-auto`），缩短轮询间隔至 180～240ms、单平台超时至 12s，`pause()` 自动释放未消费的预热页。
- `LogisticsQueryManager.java`：并发线程池扩至 5 路；对已指定快递或可由单号前缀唯一识别的快递启用 0ms 直查 `m.kuaidi100.com/query` Fast-Path，仅未命中时调用同域 `m.kuaidi100.com/apicenter/kdquerytools.do?method=autoComNum` 复用 TLS 长连接；`httpGet` 转发并回写 `CookieManager` Cookie，收紧连接/读取超时至 3.5s/4.5s；WebView 兜底接入 `onPageCommitVisible` / `onPageFinished` 唤醒、70ms 页内自动提交及 10s 超时。
- `WaybillResultParser.java`：将未到站/已签收/手机核验快速识别窗口从 1.2s 收紧至 0.9s，无结果快速失败窗口从 1.6s 收紧至 1.2s。
- `MainActivity.java`：在 `showAddWaybillDialog()` 接入预热与关闭释放、登出清理预热；缩短标签错峰预热与手动刷新后的首次轮询延迟。版本升至 `0.15.1-quick19`（61）。

## 1.14 修复点击在途物流/刷新闪退与主类模块化拆分（0.15.2-quick20+）

- `MainActivity.java`：修复切换到「在途物流」或刷新在途列表时触发 `ConcurrentModificationException` 闪退的问题；随后将包裹领域模型、持久化仓库、卡片渲染与原生弹窗从 `MainActivity.java`（5,012 行 → 3,323 行，净减 1,689 行）拆分为 5 个独立模块，上游淘宝/拼多多/京东/菜鸟页面宿主逻辑零改动。
- 新增 `UiStyle.java`（共享轻量 View/Drawable 样式工具）、`ParcelModels.java`（纯 Java `ManualQuery` / `TransitParcel` 与只读排序）、`ParcelRepository.java`（本地快照与 `SharedPreferences` JSON 持久化/去重合并）、`ParcelCardRenderer.java`（待取/驿站分组/在途时间轴纯只读渲染层）、`ParcelDialogs.java`（添加包裹/大字出示/备注/尾号/换快递/删除确认弹窗）。
- 新增 `tests/ParcelModelsTest.java` 并接入 `build-android.ps1`，在 JVM 上回归验证只读排序不触发 `ConcurrentModificationException`、空状态防御与查找逻辑。
- `LogisticsQueryManager.java`：按当前并发池容量（5 路）准确回报「正在高速查询物流轨迹…」/「排队等待查询物流…」。

## 1.15 阶段 A+B 架构解耦与全量升级（0.16.0-quick21）

- 完整拆分 `MainActivity.java`（5,012 行 → ~900 有效行）：新增 `TaobaoHost.java`（封装淘宝 WebView、合并投影、登录门禁、弹窗与错误面板）与 `ParcelCoordinator.java`（编排包裹查询队列、到站流转、标记已取+撤销、实时搜索筛选与备份导入导出），配合 `UiStyle` / `ParcelModels` / `ParcelRepository` / `ParcelCardRenderer` / `ParcelDialogs` 实现四平台完全对称。
- `ParcelRepository.java` & `ParcelModels.java`：新增 7 天 TTL 已取归档表、零权限 SAF JSON 备份导出/安全合并导入与关键词过滤，补齐 `ParcelModelsTest.java` 单测。
- `LogisticsParser.java` & `LogisticsQueryManager.java`：新增 >48 小时停滞检测（含 `LogisticsParserTest.java` 单测）、纯数字单号 `ExecutorCompletionService` 双候选并发竞速、细粒度错误分类，以及供桌面小组件复用的静态 `fastHttpProbe()`。
- `PickupWidgetProvider.java` & `widget_pickup.xml`：新增驿站分组摘要、更新时间与 `ACTION_WIDGET_REFRESH` 一键刷新（`goAsync()` 轻量后台探测在途更新并保留官方缓存）。版本升至 `0.16.0-quick21`（63）。

## 1.16 阶段 C：后台到站通知、摄像头扫条码与左滑局部平滑更新（0.17.0-quick22）

- 新增 `TransitMonitorJobService.java` 与 `ArrivalNotifier.java`：使用系统原生 `JobScheduler`（30 分钟周期，有在途包裹时自动调度、清空时自动取消）与 `NotificationChannel` 实现到站系统通知（按单号去重，支持 Android 13+ `POST_NOTIFICATIONS` 按需授权与弹窗开关）。
- 新增 `BarcodeDecoder.java`、`BarcodeScannerActivity.java` 与 `tests/BarcodeDecoderTest.java`：零依赖纯 Java Code 128（A/B/C，含 mod-103 校验）与 Code 39 多角度条码解码器 + 原生 `Camera2` 实时取景（含手电筒与防权限弹窗死循环保护），接入「＋ 添加」弹窗「扫码」按钮。
- 新增 `SwipeActionRow.java` 并升级 `ParcelCardRenderer.java`：实现左滑快捷操作（待取「已取/删除」、在途「刷新/删除」，与 `PullRefreshScrollView` 纵向滚动安全隔离）及按键值比对的局部平滑复用（`reconcileRows` 禁用 `DISAPPEARING` 防 `LayoutTransition` 重排崩溃）。
- `AndroidManifest.xml`：新增按需运行时权限 `CAMERA`（`camera` 硬件标记为可选）与 `POST_NOTIFICATIONS`，注册不导出的 `BarcodeScannerActivity` 与受 `BIND_JOB_SERVICE` 保护的 `TransitMonitorJobService`。版本升至 `0.17.0-quick22`（64）。

## 1.17 多尺寸自适应桌面小组件（0.17.1-quick23）

- 升级 `PickupWidgetProvider.java` 为多尺寸基类，并新增 `PickupWidget2x2Provider.java`、`PickupWidget2x1Provider.java`、`PickupWidget1x2Provider.java` 三个独立小组件入口（桌面小组件面板可直接选择 `4×2`、`2×2`、`2×1`、`1×2`）。
- 新增 `res/layout/widget_pickup_2x2.xml`、`widget_pickup_2x1.xml`、`widget_pickup_1x2.xml` 及对应 `res/xml/pickup_widget_*_info.xml`（均配置 `targetCellWidth/Height`、`minResizeWidth/Height` 与 `previewLayout`，同时为 `widget_pickup.xml` 补齐预览示例数据）。
- 实现 `onAppWidgetOptionsChanged` + 屏幕方向感知的 `resolveSizeMode()`（竖屏读取 `MIN_WIDTH × MAX_HEIGHT`、横屏读取 `MAX_WIDTH × MIN_HEIGHT`，避免部分桌面将 2 行小组件误判为 `2×1`），支持拖拽缩放自动切换最合适版式；`pushWidgetViews()` 与 `ACTION_WIDGET_REFRESH` 一键刷新统一同步全部 4 种小组件并加 `AtomicBoolean` 防并发连点重入；`updateFromParcels()` 同步写入未签收在途件数，零新增权限。版本升至 `0.17.1-quick23`（65）。

## 2. 主界面与快捷入口

修改 `MainActivity.java`：

- 顶部右侧“淘宝”等标题与外观开关之间加入“我的码”按钮；
- 主题过渡时同步该按钮的文字色与背景；
- 冷启动额外参数 `open_my_codes=1` 和 `onNewIntent` 均打开 `CustomIdentityActivity`；打开前清除 extra，返回主界面不会再次弹出；
- 原有四平台选择、手势、WebView 生命周期和登录流程不在这一层改动；菜鸟页的扩展见 1.1。

修改 `AndroidManifest.xml` / `strings.xml` / `xml/shortcuts.xml` / `drawable/ic_my_codes.xml` / `styles.xml`：

- `applicationId` 仍为 `com.fairycrane.handycode`，当前版本为 `0.17.1-quick23`（65），应用名改为“取件快码”；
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
