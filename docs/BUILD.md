# 构建与发布

## 1. 环境要求

| 项 | 版本 |
|---|---|
| JDK | 17（AGP 8.5 要求 17 及以上） |
| Android SDK Platform | 34 |
| Build Tools | 34.0.0 |
| Gradle | 8.7（随 Wrapper 提供，无需本机安装） |

命令行安装 SDK 组件：

```bash
sdkmanager "platforms;android-34" "build-tools;34.0.0" "platform-tools"
```

## 2. 本地构建

```bash
git clone <your-repo-url>
cd QuoteHelper

# 告诉 Gradle SDK 在哪（此文件已在 .gitignore 中）
echo "sdk.dir=$ANDROID_HOME" > local.properties

./gradlew :app:testDebugUnitTest    # 单元测试
./gradlew :app:assembleDebug        # 打 debug 包
```

产物：`app/build/outputs/apk/debug/app-debug.apk`

安装到已连接的设备：

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

## 3. 包体积

APK 约 58MB，主要是两块：`assets/ocr/` 下的 PP-OCRv6 模型（det 9.5MB + rec 21MB）和 ONNX Runtime 的 native 库（arm64 + armeabi-v7a 合计约 31MB）。模型离线可用，因此必须随包分发。

`app/build.gradle` 中的 ABI 过滤只保留真机常见的两种架构：

```groovy
ndk { abiFilters 'armeabi-v7a', 'arm64-v8a' }
```

去掉 `x86_64` 是为了减小体积；如果需要在模拟器上跑，请临时把 `x86_64` 加回来。

## 4. Release 签名

仓库代码不包含签名密钥。`app/build.gradle` 会读取项目根目录的 `keystore.properties`（已 gitignore），存在时自动为 release 构建签名：

```properties
storeFile=quotehelper.jks
storePassword=******
keyAlias=quotehelperkey
keyPassword=******
```

当前发布使用的 keystore 为根目录下的 `quotehelper.jks`（PKCS12，RSA 2048，有效期 10000 天），**务必备份，丢失后无法发布可覆盖安装的更新**。

换一台机器构建或重新生成 keystore：

```bash
keytool -genkeypair -v -keystore quotehelper.jks -storetype PKCS12 \
        -alias quotehelperkey -keyalg RSA -keysize 2048 -validity 10000
```

构建正式包：

```bash
./gradlew :app:assembleRelease
# 产物：app/build/outputs/apk/release/app-release.apk
```

校验签名：

```bash
apksigner verify --print-certs app/build/outputs/apk/release/app-release.apk
```

注意：更换签名后无法覆盖安装旧签名版本，需要先卸载旧版（会清空本机设置与 API Key）。

开启混淆前请注意：`XlsxBuilder` 生成的是字符串 XML，不受影响；但 `ai.onnxruntime.**` 与 `org.json` 相关类需要保留规则。当前 `minifyEnabled false`，尚未启用混淆。

## 5. 持续集成

仓库自带 `.github/workflows/android.yml`：push 与 PR 会跑单元测试并构建 debug APK，产物可在 Actions 页面下载。发布 Release 时把 APK 作为附件上传即可。

## 6. 常见构建错误

| 报错 | 原因 | 处理 |
|---|---|---|
| `SDK location not found` | 缺 `local.properties` 或未设 `ANDROID_HOME` | 二选一补上 |
| `Failed to find target with hash string 'android-34'` | 没装 platform 34 | `sdkmanager "platforms;android-34"` |
| `Unsupported class file major version` | JDK 版本过低 | 换 JDK 17 |
| `Could not resolve com.microsoft.onnxruntime:onnxruntime-android` | 网络受限或未配置 Maven Central | 检查仓库配置与网络 |
| `Could not resolve ...` 且本机有 `~/.gradle/init.gradle` | 全局初始化脚本里的仓库地址配错（例如把 `mavenCentral()` 拼成 `mavelCentral`），会阻断所有构建 | 修正该脚本，或用 `GRADLE_USER_HOME` 指向一个空目录绕过 |
| 下载依赖很慢 | 访问 Maven Central / Google 受限 | 在 `settings.gradle` 里改用国内镜像 |

## 7. 调试技巧

- 在线识别是否连通，不用拍照：**设置 → 测试 AI**，会用内置样张真实请求一次，返回耗时、行数或具体 HTTP 错误
- 本地识别看不到中间结果时，可临时在 `LocalOcr` 的 `onResult` 打印 `rawText`（合并后的视觉行），确认是“没认到字”还是“字认到了但没拼成行”
- 朗读不出声，先看 **设置 → 朗读** 的状态行与引擎详情，再点「试听一句」；媒体音量为 0 与缺少语音包是两种不同提示
