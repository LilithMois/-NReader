# PureReader · 南城阅读

一个轻量、纯粹、离线优先的 Android 阅读器。支持本地 TXT / EPUB 导入与在线书源聚合，界面基于 Jetpack Compose 构建，安装包约 **1.9 MB**。

> 个人与朋友小范围使用，不面向应用商店分发。

## 特性与优点

- **双格式本地导入**
  - TXT：自动探测编码（UTF-8 / GBK），兼容 BOM、全角缩进等常见排版。
  - EPUB：解析 OPF / NCX / nav 超链接目录，目录过粗时回退扫描正文标题并支持锚点切片。
- **在线书源聚合**：多书源并行搜索、按源分组展示，兼容 Legado 书源规则子集，支持粘贴链接直接导入。
- **可靠的目录解析**：解析器升级后已导入的旧书会自动识别并重建目录，无需删书重导。
- **流畅的阅读体验**：Compose 翻页、字号 / 行距 / 主题调节，点击中部调出菜单，底栏为「上一章 / 目录 / 下一章」，目录支持章节号直达。
- **章节缓存**：读过的章节与目录状态落盘，支持重新载入、只看已缓存；删书时自动清理缓存与封面。
- **封面与图片**：EPUB 封面提取、在线封面下载并校验图片魔数；正文内嵌图片可开关（默认关闭，过滤广告图）。
- **轻量无负担**：无广告、无账号、无后台推送，断网可读，约 1.9 MB。

## 技术栈

| 分层 | 选型 |
| --- | --- |
| 语言 / UI | Kotlin、Jetpack Compose（Material 3） |
| 架构 | MVVM + Repository + StateFlow，手动依赖容器 |
| 持久化 | Room（KSP 注解处理） |
| 导航 | Navigation Compose |
| 网络 / 解析 | OkHttp、Jsoup |
| 序列化 | Gson |
| 并发 | Kotlin Coroutines |

## 环境要求

- JDK 17
- Android SDK Platform 34（`compileSdk 34`，`minSdk 26`，`targetSdk 34`）
- Gradle 8.7+（开发时使用 8.9）
- 构建工具版本：AGP 8.5.2、Kotlin 1.9.24、KSP 1.9.24-1.0.20

## 构建方式

1. 配置 SDK 路径。在 `PureReader/local.properties` 写入下列内容（该文件不入库，需自行创建）：

   ```properties
   sdk.dir=/path/to/Android/Sdk
   ```

2. 构建 Debug 包：

   ```bash
   cd PureReader
   gradle :app:assembleDebug
   ```

   产物：`app/build/outputs/apk/debug/app-debug.apk`

> 仓库暂未包含 Gradle Wrapper。若本机没有全局 Gradle，可在 `PureReader` 目录执行 `gradle wrapper` 生成 `gradlew`，之后改用 `./gradlew`（Windows 为 `gradlew.bat`）。

## 打包方式（Release）

Release 使用 `app/build.gradle.kts` 中 `signingConfigs.release` 的配置。**签名文件 `keystore/release.keystore` 与口令均不入库**，需自行准备：

1. 将你的 `release.keystore` 放入 `PureReader/keystore/`。
2. 在 `PureReader/local.properties`（不入库）中配置签名口令，构建脚本会从此读取：

   ```properties
   RELEASE_STORE_PASSWORD=你的 keystore 口令
   RELEASE_KEY_ALIAS=你的 key 别名
   RELEASE_KEY_PASSWORD=你的 key 口令
   ```

   > 口令不再写在 `build.gradle.kts` 里，仓库公开也不会泄露。缺省时 `keyAlias` 回退为 `pure-reader`；若未配置口令，`assembleDebug` 不受影响，仅 `assembleRelease` 会提示缺少签名口令。

3. 构建：

   ```bash
   cd PureReader
   gradle :app:assembleRelease
   ```

   产物：`app/build/outputs/apk/release/app-release.apk`

- 已开启 R8 混淆与资源压缩（`isMinifyEnabled` / `isShrinkResources`）。
- 版本号在 `app/build.gradle.kts` 的 `versionCode` / `versionName` 中维护。
- 同签名构建的 APK 可直接覆盖安装旧版本。

## 测试

```bash
cd PureReader
gradle :app:testDebugUnitTest
```

单元测试覆盖章节解析、目录排序、封面解析、章节缓存、Legado 书源导入及 TXT BOM 首章等关键逻辑。

## 目录结构

```
reader/
├─ PureReader/                 Android 工程（纳入版本控制）
│  ├─ app/src/main/java/...    Kotlin 源码（data / source / ui / viewmodel 分层）
│  ├─ app/src/test/java/...    单元测试
│  ├─ app/build.gradle.kts     构建与签名配置
│  └─ keystore/                签名密钥（不入库）
├─ release/                    构建产物：APK 与整包（不入库）
├─ docs/                       技术评估等文档（不入库）
├─ archive_unused/             未使用的图标 / 封面素材（不入库）
├─ .gitignore
└─ .gitattributes
```

## 未纳入版本控制的内容

以下内容由 `.gitignore` 忽略，仅保留在本地：`keystore/`（签名密钥）、`local.properties`（SDK 路径与签名口令）、`release/`、`docs/`、`archive_unused/`、`_backup_*/`、`.workbuddy/`、`build/`、`.gradle/`。

## 许可证

本项目基于 [MIT License](LICENSE) 开源。

## 免责声明

本项目仅供技术学习与个人阅读使用。阅读器所聚合的第三方书源及其内容版权归原作者 / 发布平台所有，本项目不存储、不分发任何书籍内容。请勿将本项目用于商业用途或传播侵权内容，由此产生的一切后果由使用者自行承担。
