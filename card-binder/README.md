# カードバインダー（KMP / Compose Multiplatform）

トレーディングカードの所持管理アプリ。カメラにカードをかざすと、ML Kit の日本語テキスト認識で
左下の弾記号（例: `SV8a`）・カード番号（例: `123/187`）・レアリティ・カード名を読み取り、確認してから保存できます。

## 構成

```
shared/                 KMP モジュール（Android + iOS）
  commonMain/           Compose UI・ViewModel・Room KMP・OCR 結果の解析 (CardTextParser)
  androidMain/          CameraX + ML Kit(日本語, 同梱モデル)・カード切り出し・JPEG 保存・CSV 共有
  iosMain/              スタブ（Vision で実装する想定。TODO コメント参照）＋ MainViewController
  commonTest/           OCR 解析ロジックのユニットテスト
  androidUnitTest/      Robolectric + Roborazzi の画面スクリーンショット
androidApp/             Android アプリ本体（MainActivity のみ）
```

- プラットフォーム依存部分は `shared/src/commonMain/.../platform/Platform.kt` の `expect` 宣言にまとまっています。
  iOS で Vision を入れる場合も、OCR 結果を `OcrLine` に変換して `CardTextParser.parse()` に渡せば共通の解析が使えます。
- 弾・番号・状態が同じカードを保存すると、既存の行に枚数が加算されます（`CardRepository.addOrMerge`）。

## ビルド

```
./gradlew :androidApp:assembleDebug           # APK: androidApp/build/outputs/apk/debug/
./gradlew :androidApp:installDebug            # 接続した実機にインストール
./gradlew :shared:testDebugUnitTest           # テスト + スクリーンショット (shared/build/screenshots/)
./gradlew :shared:compileKotlinIosArm64       # iOS 向け共通コードのコンパイル確認（Linux でも可）
```

`local.properties` に `sdk.dir` を設定してください（Android Studio で開けば自動で作られます）。

iOS アプリとして動かすには、Xcode で iOS App プロジェクトを作り、
`./gradlew :shared:linkDebugFrameworkIosSimulatorArm64` などで生成される `Shared.framework` を組み込み、
`MainViewControllerKt.MainViewController()` を `UIViewControllerRepresentable` で表示します（macOS 必須）。
