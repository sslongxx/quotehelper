# 贡献指南

## 提 Issue

请尽量包含：

- 手机型号、Android 版本（设置页或系统设置里可见）
- 是「AI 识别」还是「本机识别」时出问题
- 复现步骤，以及实际结果 / 期望结果
- 如果是识别错误：单据照片（**先自行遮挡客户名、电话等隐私信息**）+ 错误的那几行截图
- 如果是崩溃：`adb logcat | grep quotehelper` 的相关片段

## 提 PR

1. Fork 后从 `main` 切分支，命名如 `fix/local-ocr-merge`
2. 保持改动聚焦，一个 PR 只做一件事
3. 提交前本地跑通：

```bash
./gradlew :app:testDebugUnitTest
./gradlew :app:assembleDebug
```

4. 改动识别 / 解析逻辑时**必须补单元测试**，用例写在 `app/src/test/java/com/quotehelper/app/`
5. PR 描述里说明：改了什么、为什么改、怎么验证的（有真机截图最好）

## 代码约定

- 语言：Java 17，4 空格缩进，不用 var
- 界面：继续用代码构建 View，不引入 Compose 或第三方 UI 库（包体积与老设备兼容性考虑）
- 文案：面向识字困难用户，按钮用动词、短句，不使用 emoji 与专业术语
- 注释：写“为什么”，不写“是什么”；中文注释可以
- 依赖：新增依赖前请说明体积影响；能自己写的小工具（如 xlsx 生成）不引库

## 目录约定

| 位置 | 放什么 |
|---|---|
| `app/src/main/java/com/quotehelper/app/` | 全部业务代码 |
| `app/src/main/res/` | 图标、颜色、主题（无布局 XML） |
| `app/src/test/java/...` | 单元测试，不依赖 Android 运行时 |
| `docs/` | 架构、构建、API 配置说明 |

## 发布流程

1. 更新 `app/build.gradle` 的 `versionCode` / `versionName`
2. 打 tag：`git tag v0.9.0 && git push --tags`
3. 在 GitHub 创建 Release，附上 `app-release.apk`（签名方式见 [docs/BUILD.md](docs/BUILD.md)）
