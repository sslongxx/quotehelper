<p align="center"><img src="docs/images/icon.png" width="96" alt="QuoteHelper icon"></p>

<h1 align="center">报价小助手 QuoteHelper</h1>

<p align="center">拍一张单据照片，自动读出明细、算好金额、生成 Excel 报价表，并引导分享出去。</p>

<p align="center">
  <img alt="Android 8.1+" src="https://img.shields.io/badge/Android-8.1%2B-3DDC84?logo=android&logoColor=white">
  <img alt="Java 17" src="https://img.shields.io/badge/Java-17-007396?logo=openjdk&logoColor=white">
  <img alt="OCR" src="https://img.shields.io/badge/OCR-PP--OCRv6%20%2B%20VLM-4285F4">
  <img alt="License MIT" src="https://img.shields.io/badge/license-MIT-blue">
</p>

一个面向**识字困难用户**的安卓工具：整屏只有几个大字，所有内容都能朗读出来，改错只需要按加号减号。不需要登录，不上传照片，没网也能用。

适合的场景：拿到一张手写或打印的清单（品名 / 单价 / 数量），需要快速整理成报价表发给对方。

---

## 特性

| 能力 | 说明 |
|---|---|
| **双通道识别** | 有网且配好 API Key 时走视觉大模型，准确率高；断网 / 未配置 / 调用失败时自动退回手机本地 PP-OCRv6 中文离线模型（ONNX） |
| **金额自动重算** | 只采信「品名 / 单价 / 数量」，合计与总计一律由程序计算，不信任手写结果 |
| **逐条朗读** | 调用系统 TTS 离线朗读，可整体朗读、单行朗读、暂停 / 继续；也可切到云端语音合成 |
| **极简界面** | 首页只有三行字；拍照页只有“拍照识别”四个大字；全屏无广告、无弹窗、无 emoji |
| **改错成本低** | 哪行不对点哪行，用「−」「＋」调数字，改完自动复读一遍 |
| **本地生成 Excel** | 纯 Java 手写 xlsx（无第三方库），金额格式、列宽、合并单元格、总计加粗都已处理 |
| **隐私优先** | 照片默认只在本机处理；API Key 存在本机 SharedPreferences；无统计、无埋点 |

## 使用流程

```
首页 ─┬─ 拍照识别 ────▶ 系统相机 ─┐
      ├─ 相册导入识别 ──────────┤
      │                        ▼
      │                  识别（在线 / 本地）
      │                        │
      │                        ▼
      │              确认页：逐行朗读 + 改数字
      │                        │
      │                        ▼
      │              表格页：报价表 + 总计
      │                        │
      └─ 设置                  ▼
          AI 服务商         分享（系统分享面板 / 微信）
          朗读方式
          测试 AI
```

识别失败时不会停在半路：回到首页并说明卡在哪一步（AI 报错原文 + 本机认到的字），给出「重拍一张」「手动填表」两个出口。

## 安装

前往 [Releases](../../releases) 下载最新 `QuoteHelper-x.y.apk`，传到手机后直接安装（需允许“安装未知来源应用”）。

- 最低 Android 8.1（API 27），仅支持 ARM 设备
- 鸿蒙 NEXT（纯血鸿蒙）**无法安装 APK**，请使用安卓设备或自行编译为 Web/ArkTS 版本
- Release 包使用正式签名（密钥库与口令仅保存在本机，不进仓库）；如需自行构建 release 包，请按 [docs/BUILD.md](docs/BUILD.md) 配置 `keystore.properties`

## 首次配置

不配置也能用，但只能走本机离线识别。想用 AI 识别：

1. 打开 **设置 → AI 服务商**，选「智谱」或「千问」（自动填好接口地址与模型名）
2. 粘贴自己的 API Key
3. 点 **测试 AI** —— 会用内置样张真实调用一次接口，直接告诉你是否连通、耗时、识别出几行
4. 通过后返回首页拍照，顶部提示会显示「AI 识别」或「本机识别」

各家 Key 的申请步骤、常见错误码对照见 [docs/API-SETUP.md](docs/API-SETUP.md)。

## 识别策略

| 条件 | 通道 | 提示 |
|---|---|---|
| 开关打开 + 有网 + 已填 Key | 视觉大模型（OpenAI 兼容接口） | `AI 识别，N 行` |
| 断网 / 未填 Key / 调用失败 | PP-OCRv6 中文离线模型（ONNX Runtime 推理） | `本机识别`，确认页额外显示橙色提醒 |
| AI 返回 401 / 403 / 余额不足 | 暂停在线通道 30 分钟，直接走本地 | 首次触发时提示一次原因 |

模型返回的 JSON 形状不可控，解析器同时兼容 `{"items":[...]}`、`[{...}]`、`[[品名,单价,数量]]` 三种结构，并自动剔除“总计 / 合计”行。

本地通道用 PP-OCRv6 small（DBNet 检测 + SVTR 识别，ONNX Runtime 推理）：先把图片压缩到长边 1280 做文本检测，再把同一视觉行的框**按纵向位置合并**（左右并排的两栏会在宽间隙处拆开，各自成条），逐行识别、CTC 解码，最后按“单价 × 数量 ≈ 合计”校验取数；支持中文数量（两个、十件）、数量单位反推单价（3袋 45 → 15元 × 3）、数字形近字纠正（1O → 10）、全角数字、逗号分列，并跳过电话、日期行。模型与字表在 `assets/ocr/` 里随 APK 打包，不联网。

## 隐私

- 照片只有在**开关打开、已配置 Key、且当前有网**时才会发送到你指定的模型接口；三者缺一，全程留在本机（默认未配置 Key，等于默认不外传）
- API Key 仅保存在本机 `SharedPreferences`，不会上传到任何第三方服务器
- 应用只申请 `INTERNET` 与 `ACCESS_NETWORK_STATE` 两个权限，不申请相机、存储、通讯录
- 无第三方统计 SDK

## 已知限制

- **手写识别仍是最大不确定项**。印刷体表格识别稳定；连笔、潦草、竖排、无表格线的单据，离线模型仍会认错字（PaddleOCR 官方手写整行准确率约 57.6%，一行错一字就算整行错），在线模型也会出错，务必逐行核对
- 本地识别按“横排表格”优化：左右并排的两栏会在宽间隙处拆开，但竖排、两栏基线严重错位、同一条明细折成两行书写的版式仍可能合并出错
- 朗读依赖手机自带中文 TTS 引擎；若设备被精简过、缺少中文语音包，会提示并提供跳转系统语音设置
- 云端语音合成（智谱 GLM-TTS）按字符计费，赠送额度通常不含语音模型，429 属正常现象，会自动回退到本机朗读
- 界面文字为内联中文，暂未做多语言

## 技术栈

- Java 17 / Android Gradle Plugin 8.x / `minSdk 27` / `targetSdk 34`
- 界面全部用代码构建（无 XML 布局、无 Compose、无第三方 UI 库）
- OCR：离线为 PP-OCRv6 small（ONNX 模型约 31MB 随 APK 打包，推理用 ONNX Runtime Android）；在线为 OpenAI 兼容视觉大模型
- Excel：自研 `XlsxBuilder`，直接写 OOXML，无 Apache POI
- 语音：`android.speech.tts`（本地）+ OpenAI 兼容 `/audio/speech`（云端，可选）
- 单元测试：JUnit4（34 个用例，覆盖 JSON 解析、逐行解析、分栏行合并、小数数量、检测后处理、CTC 解码、xlsx 结构）

## 目录结构

```
.
├── app/src/main/java/com/quotehelper/app/
│   ├── MainActivity.java   页面切换与识别调度（首页/拍照/确认/表格）
│   ├── Ui.java             搭界面的小工具（文字、按钮、圆角、dp）
│   ├── SettingsPage.java   设置页：识别与朗读两套配置
│   ├── Reader.java         朗读状态机（读整表/读单行/暂停/继续/高亮）
│   ├── OnlineOcr.java      在线视觉模型调用
│   ├── LocalOcr.java       离线识别入口（调用 OnnxOcr）+ 行合并
│   ├── OnnxOcr.java        PP-OCRv6 检测/识别：DBNet 后处理 + CTC 解码（ONNX Runtime）
│   ├── OcrParser.java      两种识别结果 → 统一 List<QuoteItem>
│   ├── XlsxBuilder.java    xlsx 生成
│   ├── CloudTts.java       云端语音合成（磁盘缓存，重启后仍复用）
│   ├── Tts.java            系统朗读（多引擎回退 + 诊断）
│   ├── BitmapUtils.java    解码、压缩、旋转、相册 Uri 落盘
│   ├── CacheCleaner.java   启动时清理临时照片与音频
│   ├── Providers.java      服务商预设
│   ├── Prefs.java          设置持久化
│   ├── QuoteItem.java      数据模型
│   └── SampleImage.java    「测试 AI」用的样张
├── app/src/main/assets/ocr/  离线模型（PP-OCRv6 det / rec）与字符表
├── app/src/test/java/...   单元测试
├── docs/                   架构、构建、API 配置文档
└── gradle/                 Gradle Wrapper
```

## 构建与测试

```bash
git clone https://github.com/sslongxx/quotehelper.git
cd quotehelper
echo "sdk.dir=$ANDROID_HOME" > local.properties

./gradlew :app:testDebugUnitTest   # 单元测试
./gradlew :app:assembleDebug       # 产物：app/build/outputs/apk/debug/app-debug.apk
```

需要 JDK 17、Android SDK（platform 34 + build-tools 34.0.0）。release 签名、ABI 裁剪、CI 说明见 [docs/BUILD.md](docs/BUILD.md)。

## 文档

- [更新记录](CHANGELOG.md)：各版本改动
- [架构说明](docs/ARCHITECTURE.md)：模块职责、识别双通道、降级策略、朗读实现、已知缺陷
- [构建与发布](docs/BUILD.md)：环境、签名、包体积、常见构建错误
- [API 配置](docs/API-SETUP.md)：智谱 / 千问 / 自定义接口的申请与排错
- [示例报价表](docs/sample-quote.xlsx)：由 `XlsxBuilder` 真实导出的文件，可直接用 Excel / WPS 打开
- [第三方组件声明](THIRD_PARTY_NOTICES.md)：PP-OCRv6 模型、ONNX Runtime 等许可说明

## 路线图

- [ ] 支持多页单据合并成一张表
- [ ] 语音改数字（说“第二行数量改成 5”）
- [ ] 报价单增加客户名、日期、备注
- [x] 左右并排两栏的保守拆行（v0.11）
- [ ] 竖排 / 基线错位 / 折行书写的行合并策略
- [x] release 正式签名（v0.12）
- [ ] 自动发布流程

## 贡献

欢迎提 Issue 和 PR。提交前请确保 `./gradlew :app:testDebugUnitTest` 全绿；涉及识别逻辑的改动请附上测试用例。细节见 [CONTRIBUTING.md](CONTRIBUTING.md)。

## License

[MIT](LICENSE)。随包分发的第三方组件见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。

## 免责声明

识别结果由 OCR 与语言模型生成，可能存在错误。请务必在使用前逐行核对金额与数量，本软件不对因误识别造成的损失承担责任。
