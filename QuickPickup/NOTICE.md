# 来源与许可说明

`取件快码 / QuickPickup` 是基于以下项目的修改版：

- 项目：**HandyCode** — <https://github.com/xianhe51920/handycode>
- 基线版本：`0.8.8`
- 基线提交：`303897d43b6fa410f9a494afd1357b11b7f03bdf`（2026-12-09）
- 上游许可：MIT License，Copyright (c) 2026 HandyCode contributors；原文见 [LICENSE](LICENSE)
- 上游原始说明：见 [docs/UPSTREAM_README.md](docs/UPSTREAM_README.md)

HandyCode 的页面、脚本、资源、图标与测试保留其原有版权和 MIT 许可。本分支没有获得上游作者的官方背书，也不代表上游的最新版本。

本分支相对基线的主要改动：

- 产品名改为“取件快码”，当前版本为 `0.9.3-quick4` / `46`；
- 新增“我的身份码”本地图片库（导入、改名、删除、全屏高亮展示、旋转）；
- 0.9.1-quick2：在菜鸟身份码下方复用淘宝 / 菜鸟官方待取页，新增“待取包裹”卡片；
- 0.9.2-quick3：菜鸟待取卡恢复“添加包裹 / 添加手机号”并接入淘宝页官方内嵌流程；为淘宝 / 菜鸟内嵌流程增加悬浮返回按钮；为京东增加京东物流官网的“添加快递 / 手机号查件”入口；
- 0.9.3-quick4：菜鸟页恢复只读（身份码 + 待取包裹 + 刷新），移除跳淘宝的添加菜单并加入来源说明；淘宝 / 菜鸟官方内嵌流程的悬浮返回按钮保留；
- 新增相应的纯 Java 存储与适配几何回归测试，更新构建脚本；
- 主界面加入“我的码”入口，并新增菜鸟、京东、我的身份码桌面快捷方式。

详细清单见 [docs/FORK_CHANGES.md](docs/FORK_CHANGES.md)。

构建中仅开发测试使用 `linkedom`（其许可见 `node_modules/linkedom/LICENSE` 或上游 lock 记录）；应用 APK 内的 AndroidX WebKit 兼容库及许可由上游仓库提供。
