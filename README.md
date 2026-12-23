# ShortsFlow

YouTube Shorts 向けのオープンソース非公式 Android ネイティブクライアント（Kotlin / Jetpack Compose / Media3 ExoPlayer / NewPipeExtractor）。

## 主な機能

- **縦スワイプ無限フィード**: `VerticalPager` + Media3 `ExoPlayer` による滑らかな縦動画再生（先読みプリフェッチ対応）
- **広告なし・アカウント不要**: `NewPipeExtractor` + YouTube InnerTube API により Google ログイン不要で動作
- **快適な再生操作**:
  - タップで再生/一時停止、ダブルタップでお気に入り登録
  - 画面長押しで一時 **2.0x 早送り再生**
  - 常時操作できる**シークバー**（タイムスタンププレビュー付き）
  - 再生速度変更 (`0.5x` ～ `2.0x`)・画質選択 (`1080p` / `720p` / `480p` / `360p`)・再生終了後の自動次へ送り/ループ切替
- **Shorts 特化検索**: キーワード検索・人気ジャンルチップ・検索履歴保存・URL貼り付け即再生
- **チャンネル別 Shorts 一覧**: チャンネルプロフィール表示・Shorts タブ一覧・ローカルフォロー
- **ローカルライブラリ (Room DB)**: お気に入り・視聴履歴・フォロー中チャンネルを端末内に保存
- **コメント表示**: YouTube のコメントをページネーション対応ボトムシートで閲覧
- **直接URL再生 & 共有インテント対応**: `youtube.com/shorts/...` や `youtu.be/...` のURL貼り付け・Android共有メニューからの直接起動

## 技術スタック

- **言語 / UI**: Kotlin 2.0, Jetpack Compose (Material 3)
- **動画再生**: AndroidX Media3 ExoPlayer (`MergingMediaSource` による HD 映像+音声結合 & プログレッシブ/HLS フォールバック)
- **データ抽出**: `NewPipeExtractor v0.27.2` + YouTube InnerTube API (`OkHttp`)
- **永続化**: Room Database + Jetpack DataStore
- **画像読み込み**: Coil Compose

## ビルド方法

### GitHub Actions（推奨）
`main` ブランチへの push または Actions タブの `Run workflow` から自動ビルドされます。完了後、Artifacts から `ShortsFlow-debug-apk` または `ShortsFlow-release-apk` をダウンロードして Android 端末にインストールできます。

### ローカルビルド
```bash
./gradlew testDebugUnitTest assembleDebug
```
