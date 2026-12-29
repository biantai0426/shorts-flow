# ShortsFlow

YouTube Shorts 向けのオープンソース非公式 Android ネイティブクライアント（Kotlin / Jetpack Compose / Media3 ExoPlayer / NewPipeExtractor）。

## 現在の進捗（2026年12月）

- **CAMERAタブの削除**: 専用CAMERAタブを削除し、FEEDタブの長押しでカメラ画面を開くように変更
- **Gradle JVM toolchain**: Java 17 → 21 へ升级
- **Ubuntu 26.04 CI対応**: `androidsdk/setup-android` アクションでSDKを明示的にインストール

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
- **見守りカメラタブ（設定タブの横に追加）**:
  - **カメラモード（単体 / 配信）**: テザリング／同一LANでの Local WebRTC 映像（＋任意音声）配信、常駐フォアグラウンド通知＋画面上の稼働・録画表示、ナイト省電力表示、外カメLEDフラッシュ（設定に誤点灯防止トグルあり）／内カメ白い画面ライト／暗所ブースト（高露出＋15fps）
  - **クライアントモード（ライブ視聴＆リモコン）**: 外カメ/内カメ切替、画質 (`360p`〜`1080p`)、音声、ライト、暗所ブースト、録画開始/停止を遠隔操作。クライアント画面表示中は音量アップ＝録画、音量ダウン＝ライトに対応。接続中は **フィードタブ長押し中だけライブ映像を確認** 可能。
  - **ハイブリッド耐量子暗号化録画（`.sfenc`）**: 分割 `XChaCha20-Poly1305` ＋ `Argon2id` ＋ `X25519 + ML-KEM-768`（常に4枠構成・ダミー枠は識別不能な正規カプセル化）。録画はギャラリー非表示のアプリ専用領域に保存され、アプリ内で平文をストレージへ書き出さずメモリ上で復号再生できます。
- **フィードタブ長押しでカメラ起動**: 専用CAMERAタブを削除し、FEEDタブ長押しでカメラ画面を表示。カメラバッジはFEEDタブに移動。

## オフライン復元CLI（マスターキー管理）

秘密鍵はアプリ・サーバー・リポジトリには一切置かず、手元のオフライン環境で `:recovery-cli` を使って管理します。

```bash
# 1. X25519 + ML-KEM-768 のマスター鍵ペアをオフライン生成
./gradlew :recovery-cli:run --args="keygen master.pub.b64 master.key.b64"

# 2. 生成した公開鍵 (master.pub.b64 の中身) だけを GitHub Secrets の
#    RECOVERY_MASTER_PUBLIC_KEY_B64 に設定してビルド（秘密鍵はオフライン厳重保管）

# 3. 秘密鍵で .sfenc をオフライン復元
./gradlew :recovery-cli:run --args="decrypt-master master.key.b64 rec_20261223_090000.sfenc recovered.mp4"
```

## ビルド方法

GitHub Actions で自動ビルドされます。Actions タブの最新ランにある **Artifacts** から `ShortsFlow-release-apk` または `ShortsFlow-debug-apk` をダウンロードして Android 端末にインストールできます。

```bash
./gradlew :vault-crypto:test :recovery-cli:compileKotlin testDebugUnitTest assembleDebug
```
