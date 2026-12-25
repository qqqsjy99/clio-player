<p align="center">
  <img src="app/src/phone/res/mipmap-xxxhdpi/ic_launcher.png" alt="Clio Player アイコン" width="128">
</p>

<h1 align="center"><strong>Clio Player</strong></h1>

<p align="center">選んだフォルダだけをスキャンするローカル優先の Android 音楽プレイヤー。複数音源、スマート換源、DLNA キャスト、ステータスバー歌詞に対応します。</p>

<p align="center">
  <a href="README.md">简体中文</a> |
  <a href="README_en.md">English</a> |
  <strong>日本語</strong>
</p>

<p align="center">
  <a href="https://github.com/qqqsjy99/clio-player/releases">リリース</a> |
  <a href="https://github.com/qqqsjy99/clio-player/issues">不具合報告</a>
</p>

## 概要

Clio Player は Android 13（API 33）以上を対象に、Compose と Media3 で構築されています。ライブラリはユーザーが指定した音楽フォルダのみを対象とし、端末全体を自動スキャンしません。オンライン機能は Provider モジュールとして分離され、検索・換源・ダウンロードを担当します。

バージョンは [app/build.gradle.kts](app/build.gradle.kts) の `versionName` を基準とし、配布物は [Releases](https://github.com/qqqsjy99/clio-player/releases) に掲載します。

## 機能

- **指定フォルダのライブラリ**：システムのフォルダ選択で音楽フォルダを指定し、その中の音声のみを登録。A–Z インデックスバー、高速ジャンプ、名前 / アーティスト / アルバム / 追加日時での並び替え、キャッシュ即時表示のプル更新に対応。
- **Provider と検索**：`provider-core`、`provider-http`、`local-library`、`folder-scan`、`cast-dlna` を独立モジュールとして実装。NetEase・QQ Music・Kugou・Kuwo を内蔵し、LX 形式の `.js` 音源スクリプトをインポートできます。
- **スマート換源**：再生失敗や地域制限時に、タイトル・アーティスト・アルバム・再生時間から他音源を照合して切り替えます。検索結果や再生画面から手動切替も可能です。
- **ダウンロード**：音源が返す完全な音声を取得し、タイトル・アーティスト・アルバム・カバーと `.lrc` を書き込んで指定フォルダへ保存、自動でライブラリへ反映します。
- **再生と歌詞**：Media3、バックグラウンド再生、通知、倍速、スリープタイマー、キュー並び替え、ステータスバー歌詞、複数音源の歌詞と翻訳。
- **DLNA**：SSDP で LAN 機器を検出し、再生中の曲をキャスト。停止や機器切替にも対応。
- **UI**：Hyper / Material / One の 3 スタイル、ライト・ダーク・システム追従、ダイナミックカラー、統一された画面遷移。

## 要件

| 項目 | 内容 |
| --- | --- |
| 最低バージョン | Android 13（API 33） |
| コンパイル / ターゲット SDK | API 37 |
| ABI | `arm64-v8a` |

## ビルド

JDK 21 と Android SDK 37 が必要です。`local.properties` に `sdk.dir` を設定してから実行します。

```bash
git clone https://github.com/qqqsjy99/clio-player.git
cd clio-player
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest
```

リリースビルドでは、アプリ内の「情報」ページ・不具合報告・更新確認をこのリポジトリに向けるため、リポジトリ指定が必須です。未指定の場合はビルドが失敗し、入口が欠けたパッケージを誤って生成しません。

```bash
./gradlew :app:assembleCraft \
  -PclioOptimizeCraft=true \
  -PclioCraftDebuggable=false \
  -PclioGithubRepository=qqqsjy99/clio-player \
  --max-workers=2
```

APK は `app/build/outputs/apk/craft/app-craft.apk` に出力されます。公開手順と `update.json` の仕様は [RELEASING.md](RELEASING.md) を参照してください。

## フィードバック

[Issues](https://github.com/qqqsjy99/clio-player/issues) へ、端末名・OS バージョン・アプリのバージョン・再現手順を添えて報告してください。クラッシュには Logcat を添付してください。認証情報や音源スクリプト内の秘密鍵などの個人情報は投稿しないでください。

## ライセンス

[GNU AGPL-3.0-or-later](LICENSE) で配布されます。第三者コンポーネント、移植モジュール、上流プロジェクトの著作権表示とライセンスは [NOTICE.md](NOTICE.md) にまとめており、再配布時は完全なソースとともに保持する必要があります。
