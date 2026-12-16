# 第三方组件声明

本项目自身代码以 [MIT](LICENSE) 许可发布。以下第三方组件随仓库或安装包分发，遵循各自的许可协议。

## PP-OCRv6 模型

- 文件：`app/src/main/assets/ocr/PP-OCRv6_det_small.onnx`、`PP-OCRv6_rec_small.onnx`、`keys.txt`
- 来源：[PaddleOCR](https://github.com/PaddlePaddle/PaddleOCR)（PP-OCRv6 small 检测 / 识别模型）
- 许可：Apache License 2.0
- 说明：字符表由模型 metadata 导出；模型文件未作修改，随 APK 离线使用。

## ONNX Runtime Android

- 依赖：`com.microsoft.onnxruntime:onnxruntime-android:1.20.0`
- 来源：[Microsoft ONNX Runtime](https://github.com/microsoft/onnxruntime)
- 许可：MIT License
- 用途：在手机上推理 PP-OCRv6 模型。

## AndroidX Core

- 依赖：`androidx.core:core:1.13.1`
- 来源：[AndroidX](https://developer.android.com/jetpack/androidx)
- 许可：Apache License 2.0

## 仅测试使用

- JUnit 4.13.2（Eclipse Public License 1.0）
- org.json 20240303（Public Domain / JSON License）

以上仅测试依赖，不进入安装包。
