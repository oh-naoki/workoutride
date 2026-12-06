package app.cardbinder

import androidx.compose.ui.window.ComposeUIViewController
import app.cardbinder.ui.App

/** iOS (SwiftUI/UIKit) から呼ぶエントリポイント。 */
@Suppress("FunctionName", "unused")
fun MainViewController() = ComposeUIViewController { App() }
