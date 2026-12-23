# ShortsFlow

YouTube Shorts 向けのオープンソース非公式 Android ネイティブクライアント（Kotlin / Jetpack Compose / Media3 ExoPlayer / NewPipeExtractor）。

## 主な機能

- **待ち時間ほぼゼロの縦スワイプ再生**:
  - **3スロット `ExoPlayer` プール**（前・現在・次）で隣接 Shorts を事前デコード待機（Pre-warming）
  - **Media3 `SimpleCache`（最大 200MB）** による次動画の先頭映像・音声チャンク先読み
  - **`TextureView` 描画**＋**5本先までの並列ストリーム解決**で連続高速スワイプ時も途切れにくい再生体験
- **音量ボタン操作**:
  - フィード再生中、**音量アップ短押し＝前の動画 / 音量ダウン短押し＝次の動画**へ即移動
  - **長押し**で通常のメディア音量調整（設定画面で ON/OFF 切替可能）
- **任意 Google / YouTube ログイン（アプリ内 WebView 方式）**:
  - 設定画面からログイン可能（未ログインのままでも全基本機能を利用可能）
  - ログイン時は Cookie + `SAPISIDHASH` 認証により、**パーソナライズおすすめ Shorts・登録チャンネルの最新 Shorts・YouTube 本家への高評価/チャンネル登録同期**に対応
- **快適な再生コントロール**:
  - シングルタップ再生/一時停止、ダブルタップお気に入り（ログイン時は高評価も同期）
  - 画面長押しで一時 **2.0x 早送り再生**
  - 常時操作できる**シークバー**、倍速 (`0.5x` ～ `2.0x`)・画質選択 (`1080p`～`360p`)・自動次へ送り/ループ切替
- **Shorts 特化検索・チャンネル別 Shorts・ローカルライブラリ・コメント・URL 直接再生**

## ビルド方法

GitHub Actions で自動ビルドされます。Actions タブの最新ランにある **Artifacts** から `ShortsFlow-release-apk` または `ShortsFlow-debug-apk` をダウンロードして Android 端末にインストールできます。

```bash
./gradlew testDebugUnitTest assembleDebug
```
