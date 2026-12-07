# home-butler-android

Moneytree アプリから書き出した明細ファイル（CSV / Excel）や請求 PDF を、Android の共有メニュー（Share Sheet）から 1 タップで自宅の `home-butler` サーバーへ渡すためのネイティブ Android アプリです。

## 主な機能

- **共有メニューからの 1 タップ送信**: `ACTION_SEND` / `ACTION_SEND_MULTIPLE` で CSV / `.xlsx` / `.xls` / PDF / 画像を受け取り、`POST /api/ingest/file` へ即時送信して突合サマリーを表示します。特別な OS 権限は不要です。
- **オフライン耐性と自動再送**: 圏外や Tailscale 再接続中はアプリ専用キャッシュと SQLite キューに保持し、`WorkManager`（接続復帰＋指数バックオフ）で自動再送します。送信完了後にキャッシュファイルを削除します。
- **決済通知の任意転送（既定 OFF）**: 利用者が設定画面で明示的に有効にした場合のみ、許可パッケージの決済通知を `POST /api/ingest/notification` へ転送します。認証コード・ワンタイムパスワード（OTP）系文面は端末内で破棄します。
- **アプリ内更新**: GitHub Releases の署名済み APK と `SHA256SUMS` を検証して更新します。

## 開発・検証

```bash
./gradlew test lint check assembleRelease
```

## ライセンス

MIT License（[LICENSE](LICENSE)）
