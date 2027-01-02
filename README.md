# Java Chess Game

完全に機能するチェスゲーム（Swing GUI・JavaFX GUI・コンソール対応）

## ゲーム概要

Java で実装された完全なチェスゲームです。標準チェスルールに準拠し、Swing GUI / JavaFX GUI / コンソールでプレイできます。Human vs Human および Human vs AI（難易度4段階）モードをサポートします。

## 機能

- 完全なチェスルール実装（標準ルール準拠）
- 2人対戦モード
- AI 対戦モード（Easy / Medium / Hard / Expert の4段階。Expert は minimax + alpha-beta + 静止探索）
- すべてのピース移動対応
- チェック / チェックメイト / ステールメイト検出
- 引き分け判定（50手ルール・千日手・戦力不足）
- 移動やり直し機能
- ゲーム履歴追跡・直前の手のハイライト表示・棋譜パネル表示
- ポーン昇格対応
- キャスリング対応
- アンパッサン対応
- SAN記譜によるPGNのインポート/エクスポート・ファイル保存/読み込み（`ChessGame` API。GUI（Swing/JavaFX）・コンソールから直接操作可能）
- FENによる局面の保存・読み込み・コピー（`ChessGame` API。GUI（Swing/JavaFX）・コンソールから直接操作可能）
- 持ち時間管理（Blitz/Rapid/Classical プリセット + 無制限、対局中の残り時間表示）

## 必要環境

- Java 25 以上（[Eclipse Temurin](https://adoptium.net/) OpenJDK 25+ 推奨）
- Maven Wrapper 同梱（`mvnw.cmd` / `mvnw`）— 別途インストール不要
- Python 3（任意）— AI の着手選択に使用。未導入でも Java フォールバックで動作するが、難易度4（minimax）を使うには必要（標準ライブラリのみ・pip 不要）

## ビルド方法

```cmd
REM Swing 版（デフォルト・Maven 不要）
build.bat

REM JavaFX 版（Maven 使用）
build.bat --javafx
```

Unix の場合:

```bash
./build.sh           # Swing のみ
./build.sh --javafx  # JavaFX も含む
```

ビルドの自動処理（3ステップ）:

| ステップ | 処理 |
|--------|------|
| 1 | メインソース（Swing + モデル）をコンパイル → `target\classes` |
| 2 | JUnit テストをコンパイル（Maven がない環境はスキップ） → `target\test-classes` |
| 3 | exe にパッケージング → `bin\ChessGame\`（Swing）/ `bin\ChessGameFX\`（`--javafx` 指定時） |

生成物:

| ターゲット | 実行ファイル | 配布フォルダ |
|-----------|------------|------------|
| Swing | `bin\ChessGame\ChessGame.exe` | `bin\ChessGame\` |
| JavaFX | `bin\ChessGameFX\ChessGameFX.exe` | `bin\ChessGameFX\` |

各フォルダをそのまま配布すれば、Java がない PC でも動作します。

> **注意**: `build.sh`（Unix）はコンパイルのみです。exe 生成は Windows の `build.bat` でのみサポートされています。

## ゲーム実行方法

### exe から起動（推奨）

```cmd
bin\ChessGame\ChessGame.exe
```

### ソースから直接起動

```cmd
REM GUI モード（Swing）
java -cp target\classes com.chessgame.Main

REM コンソール対話モード
java -cp target\classes com.chessgame.InteractiveGame

REM JavaFX GUI
mvnw.cmd javafx:run
```

### コンソールモードのコマンド

```
e2e4      移動入力（e2 から e4 へ）
board(b)  現在のボード表示
moves(m)  移動履歴表示
undo(u)   最後の移動を取り消し
resign(r) ゲーム降参
new(n)    新ゲーム開始
help(?)   ヘルプ表示
quit(q)   ゲーム終了
```

## Linux/Ubuntu での実行

### JDK 25 のインストール

Ubuntu 標準の apt リポジトリには Java 25 がまだ収録されていない可能性が高いため、Adoptium 公式の apt リポジトリを登録してインストールする。

```bash
# 1. 前提パッケージ
sudo apt update
sudo apt install -y wget apt-transport-https gpg

# 2. Adoptium の署名鍵を登録
wget -qO - https://packages.adoptium.net/artifactory/api/gpg/key/public | \
  gpg --dearmor | sudo tee /etc/apt/trusted.gpg.d/adoptium.gpg > /dev/null

# 3. リポジトリを登録（現在の Ubuntu コードネームを自動取得）
echo "deb https://packages.adoptium.net/artifactory/deb $(awk -F= '/^VERSION_CODENAME/{print $2}' /etc/os-release) main" | \
  sudo tee /etc/apt/sources.list.d/adoptium.list

# 4. インストール
sudo apt update
sudo apt install temurin-25-jdk

# 5. 確認
java -version
```

参考: https://adoptium.net/installation/linux/

複数バージョンの JDK が混在する環境では `sudo update-alternatives --config java` で Temurin 25 を選択するか、`JAVA_HOME` を明示的に設定する。

### ビルド・実行（デスクトップ環境がある場合）

```bash
# Swing 版
./build.sh
java -cp target/classes com.chessgame.Main

# JavaFX 版（javafx-maven-plugin が Linux 用ネイティブ依存を自動解決するため pom.xml の変更は不要）
./mvnw javafx:run
```

### ディスプレイがない環境（サーバー/WSL/SSH 接続先など）

- X11 フォワーディング（`ssh -X`）、または Xvfb による仮想ディスプレイが必要。
- ディスプレイなしで Swing を起動すると `HeadlessException` になる。
- GUI にこだわらないなら `InteractiveGame`（コンソール版）が代替になる（[ゲーム実行方法](#ゲーム実行方法)参照）。

### 最小構成の Ubuntu で追加インストールが必要になりうるパッケージ

| 用途 | パッケージ |
|------|-----------|
| Swing (AWT) | `libx11-6 libxext6 libxrender1 libxtst6 fontconfig fonts-dejavu` |
| JavaFX | `libgtk-3-0`（無いと起動時に「Could not find required GTK version」エラーになる。JavaFX の Glass ツールキットが Linux では GTK3 に依存するため） |

### AI 連携（Python、任意）

`AIPlayer` は `py` → `python3` → `python` の順で試すため、Ubuntu 標準の `python3` があれば追加設定不要（pip 不要）。

### 既知の制限

- `build.sh` はコンパイルのみで、`build.bat` のような exe パッケージング（jpackage）は Linux 向けには用意されていない。
- CI（Linux ジョブ）はコンパイル・テストのみで GUI 自体を起動していないため、「CI が通る」ことと「実機の Ubuntu GUI 環境で動く」ことは別に確認が必要。

## Visual Studio Code での開発環境構築

### 必要なもの

| ツール | バージョン | 入手先 |
|--------|-----------|--------|
| VS Code | 最新版 | [code.visualstudio.com](https://code.visualstudio.com/) |
| JDK | 25 以上 | [Eclipse Temurin](https://adoptium.net/) |
| Extension Pack for Java | 最新版 | VS Code 拡張機能マーケットプレイス |
| Python 3（任意） | 3.x | [python.org](https://www.python.org/) — AI 難易度4・Python テスト用 |

### 手順

**1. JDK 25 のインストール**

[Eclipse Temurin](https://adoptium.net/) から JDK 25 をダウンロードしてインストールし、`JAVA_HOME` を設定します。

```cmd
REM インストール確認
java -version
```

**2. 拡張機能のインストール**

VS Code の拡張機能ビュー（`Ctrl+Shift+X`）で **Extension Pack for Java** を検索してインストールします。

以下の拡張機能が一括で導入されます:

| 拡張機能 | 役割 |
|---------|------|
| Language Support for Java | コード補完・リファクタリング |
| Debugger for Java | ブレークポイント・ステップ実行 |
| Test Runner for Java | JUnit テストの実行・デバッグ |
| Maven for Java | Maven ライフサイクル操作 |
| Project Manager for Java | プロジェクト管理 |

**3. プロジェクトを開く**

```cmd
code d:\git\github\JavaTest\ChessGame
```

または VS Code の「フォルダーを開く」からリポジトリルートを選択します。  
初回起動時に Language Server が依存関係を解析するため、数十秒かかる場合があります。

### 既存の設定ファイル

以下は開発時にローカルで使用している VS Code 用の設定です。`.gitignore` 対象のためリポジトリには含まれません。開発時は同じ内容でローカルに作成してください。

**`.vscode/settings.json`** — ソースパスと除外ディレクトリの設定:

```json
{
  "java.project.sourcePaths": ["src/main/java", "src/test/java"],
  "files.watcherExclude": { "**/target/**": true, ... }
}
```

**`.settings/org.eclipse.jdt.core.prefs`** — Eclipse JDT Language Server に Java 25 を認識させる設定（自動で読み込まれます）。

**`.vscode/tasks.json`** — VS Code タスク設定。ビルド・テスト実行を Ctrl+Shift+B で実行可能。

### ビルド・実行（VS Code UI から）

**タスク実行** (`Ctrl+Shift+P` → "タスク: タスクを実行"）:

| タスク名 | 説明 |
|---------|------|
| Maven: compile | クイックコンパイル |
| Maven: clean compile | キャッシュクリア後コンパイル |
| Maven: test | JUnit テスト実行 |
| Maven: clean test | キャッシュクリア後テスト実行 |
| Python: run AI tests | Python AI テスト実行 |
| Build: Swing (bin) | Swing exe ビルド |
| Build: JavaFX (bin) | JavaFX exe ビルド |
| Build: Both (Swing + JavaFX to bin) | 両方同時ビルド |

その他の操作:

- **テスト**は `src/test/java` を開いてクラス左の `▶` アイコンをクリック
- **デバッグ**は `F5`、またはメインクラス（`Main.java` / `InteractiveGame.java`）を右クリック → "Debug"

### 注意事項

- Eclipse JDT Language Server は `instanceof` パターンマッチング（Java 16+）の一部でエラーを誤検知する場合があります。実際のビルド正否は `mvnw.cmd test` で確認してください。
- JavaFX モジュール関連のクラス（`com.chessgame.javafx`）は Maven ビルド（`--javafx`）でのみコンパイルされるため、IDE 上で赤波線が表示される場合があります。

### UI 統一（Swing と JavaFX）

Swing（安定版）と JavaFX（開発版）の UI を統一しました。

| 項目 | Swing | JavaFX |
|-----|-------|--------|
| ゲームモード選択 | 複数ボタンダイアログ | 複数ボタンダイアログ（カスタム） |
| ウィンドウサイズ | 自動（`pack()`、リサイズ不可） | 640 × 550（固定、リサイズ不可） |
| ボード色 | RGB(240,217,181) / RGB(181,136,99) | #F0D9B5 / #B58863 |
| ハイライト色 | RGB(255,215,0,160) | #FFD700（透明度63%） |
| コントロール | 右側に配置、固定サイズ | 右側に配置、自動サイズ |

どちらのバージョンでも同じゲーム体験が得られます。JavaFX は Maven ビルド（`build.bat --javafx`）で完全にサポートされています。

## テスト

```cmd
REM Maven 経由で JUnit テストを実行（Windows）
mvnw.cmd test

REM Unix
./mvnw test
```

JUnit テスト一覧（計529件）:

| テストクラス | 対象 | 件数 |
|------------|------|------|
| `ChessGameTest` | ゲームフロー全般・ポーン昇格・引き分け・FEN/PGN・持ち時間・Undo可否 | 87 |
| `CheckDetectorTest` | 王手検出・ブロッカー動作・キング不在 | 9 |
| `CheckmateDetectorTest` | チェックメイト・ステールメイト判定 | 12 |
| `DrawDetectorTest` | 50手ルール・千日手・戦力不足の判定 | 11 |
| `MoveValidatorTest` | 全駒種の擬似合法手生成・キャスリング・アンパッサン | 31 |
| `MoveHistoryTest` | 移動履歴の追加・Undo・棋譜フォーマット | 9 |
| `PositionTest` | 座標変換・DSL | 9 |
| `BoardTest` | 盤面操作・クローン・キング位置管理 | 15 |
| `MoveTest` | 移動オブジェクト・型判定 | 9 |
| `PieceTypeTest` | 駒種の素材値・記法文字 | 2 |
| `PieceTest` | 駒共通の状態管理（位置・移動回数・toString） | 4 |
| `PawnTest` | ポーンの駒種・攻撃マス・clone() | 5 |
| `KnightTest` | ナイトの駒種・攻撃マス・clone() | 5 |
| `BishopTest` | ビショップの駒種・攻撃マス・clone() | 4 |
| `RookTest` | ルークの駒種・攻撃マス・clone() | 4 |
| `QueenTest` | クイーンの駒種・攻撃マス・clone() | 4 |
| `KingTest` | キングの駒種・攻撃マス・clone() | 5 |
| `GameStateTest` | 手番・チェック状態・持ち時間などのゲーム状態管理 | 10 |
| `TimeControlTest` | 持ち時間管理(TimeControl)のコアロジック | 2 |
| `TimeControlPresetTest` | 持ち時間プリセット（Blitz/Rapid/Classical） | 3 |
| `PlayerTest` | プレイヤーファクトリ・属性・同値性 | 7 |
| `AIPlayerTest` | AI 着手選択（難易度1〜4・Python フォールバック） | 34 |
| `AiEngineParityTest` | Java ルールと Python エンジンの合法手一致 | 1 |
| `FenCodecTest` | FEN文字列とBoard/局面情報の相互変換・構造検証 | 12 |
| `SanCodecTest` | 手とSAN記譜の相互変換・注釈付きSANの解決 | 23 |
| `PgnCodecTest` | PGN文字列とゲーム履歴の相互変換 | 22 |
| `StatusPanelTest`（Swing） | Swing UI ステータス表示パネル | 12 |
| `ControlPanelTest`（Swing） | Swing UI コントロールパネル（PGN保存/読込・FENコピー含む） | 11 |
| `MoveHistoryPanelTest`（Swing） | Swing UI 棋譜表示パネル | 2 |
| `ClockPanelTest`（Swing） | Swing UI 持ち時間表示パネル | 3 |
| `GameModeDialogTest`（Swing） | Swing UI ゲームモード選択ダイアログ | 12 |
| `PieceImageGeneratorTest`（Swing） | Swing 駒画像生成（Unicode描画・フォント非依存の代替描画） | 14 |
| `GameModeDialogTest`（JavaFX） | JavaFX UI ゲームモード選択ダイアログ | 10 |
| `AiMoveApplierTest` | AI着手適用の共通ロジック。Swing/JavaFX間で重複していたテストを統合 | 4 |
| `PieceGlyphsTest` | 駒のグリフ選択ロジック（共有）。Swing/JavaFX間の重複を統合 | 6 |
| `PiecePaletteTest` | 駒色のRGB値（共有）。Swing/JavaFX間の重複を統合 | 7 |
| `BoardSelectionControllerTest` | 盤面の選択・移動・昇格ロジック（Swing/JavaFX共有の結合テスト） | 10 |
| `ClockFormatTest` | 持ち時間の表示フォーマット（共有）。Swing/JavaFX間の重複を統合 | 1 |
| `GameModeSelectionTest` | ゲームモード選択の解決ロジック（共有）。Swing/JavaFX間の重複を統合 | 13 |
| `GameTimingsTest` | 対局時計の定数（共有）。Swing/JavaFX間の重複を統合 | 2 |
| `PgnPathsTest` | PGNファイルパス解決（共有）。Swing/JavaFX/コンソールで共通 | 4 |
| `InteractiveGameTest` | コンソールUI（InteractiveGame）の結合テスト | 58 |
| `SwingChessBoardPanelTest` | Swing 盤面パネルの結合テスト・描画色 | 13 |
| `SwingChessGameFrameTest` | Swing メインフレームの結合テスト | 4 |
| `ChessGameAppTest`（JavaFX） | JavaFX UIとゲームロジックの結合テスト | 4 |

Python 側ロジック（chess_ai の入出力・難易度4 エンジンの perft / 評価 / 探索）のテストは
標準ライブラリ `unittest` で、pip 不要で実行できる:

```cmd
py -m unittest discover -s ai -p "test_*.py" -v
```

### カバレッジ

JaCoCo で行カバレッジを計測し、`mvnw test` の中で **90%** を下回るとビルドが失敗します。
レポートは `target/site/jacoco/index.html` に出力されます。

開発中（WIP）の JavaFX UI（`com.chessgame.javafx.**`）は計測対象から除外しています。
JavaFX Toolkit の起動には実ディスプレイが必要で、ヘッドレスの Linux CI では
インスタンス化できないためです（`build.bat` / `build.sh` のコンパイル対象からも除外済み）。
一方、同じくヘッドレスで生成できない `SwingChessGameFrame`（`JFrame`）は除外せず、
未カバーのまま分母に含めています。

## CI（継続的インテグレーション）

GitHub Actions（[`.github/workflows/ci.yml`](.github/workflows/ci.yml)）で以下を自動実行しています。

| ジョブ | 内容 | トリガー |
|--------|------|---------|
| Linux | `./mvnw test`（Javaテスト）、Swing/JavaFX のコンパイル確認、Pythonテスト | push / PR（main） |
| Windows | `mvnw.cmd`（コンパイル・テスト）、exe パッケージング確認 | push / PR（main） |
| Static Analysis | Checkstyle・PMD・Ruff・Bandit・Gitleaks（各ステップ `continue-on-error: true` のため情報提供目的。マージのブロックはしない） | push / PR（main） |
| CodeQL | Java/Kotlin の静的セキュリティ解析（GitHub CodeQL） | push / PR（main） |
| Weekly Dependency & Secret Audit | Trivy による依存関係脆弱性スキャン、Gitleaks | 毎週月曜 JST 9:00 |

Weekly Dependency & Secret Audit 以外の全ジョブは手動実行（`workflow_dispatch`）でも起動できる。また毎週月曜 JST 9:00 の定期実行（`schedule`）では Weekly Dependency & Secret Audit に加え、他の全ジョブも併走する。

## プロジェクト構造

```
ChessGame/
├── src/
│   ├── main/java/com/chessgame/
│   │   ├── board/
│   │   │   ├── model/          (Board, Position, Square)
│   │   ├── piece/
│   │   │   ├── model/          (Piece 抽象クラス、6 種の具象クラス、PieceType)
│   │   │   └── rules/          (CheckDetector)
│   │   ├── move/
│   │   │   └── model/          (Move, MoveHistory, MoveType)
│   │   ├── gamestate/
│   │   │   └── model/          (GameState, TimeControl, TimeControlPreset)
│   │   ├── detection/
│   │   │   └── rules/          (CheckmateDetector, DrawDetector)
│   │   ├── notation/
│   │   │   └── rules/          (FenCodec, SanCodec)
│   │   ├── rules/              # MoveValidator（コンポーネント非依存のルール検証）
│   │   │   └── MoveValidator.java
│   │   ├── model/
│   │   │   └── Color.java      # 広く依存されるため独立配置
│   │   ├── game/               # ゲームコントローラー層
│   │   │   ├── core/           (ChessGame)
│   │   │   ├── player/         (Player, AIPlayer ― 難易度1〜4／Python ブリッジ＋Java フォールバック)
│   │   │   └── observer/       (GameObserver)
│   │   ├── swing/              # Swing GUI 層（安定版・コンポーネント分割）
│   │   │   ├── ui/             (SwingChessGameFrame)
│   │   │   │   ├── dialog/     (GameModeDialog)
│   │   │   │   └── panel/      (StatusPanel, ControlPanel, MoveHistoryPanel, ClockPanel)
│   │   │   ├── board/          (SwingChessBoardPanel)
│   │   │   └── asset/          (PieceImageGenerator)
│   │   ├── javafx/             # JavaFX GUI 層（開発版・コンポーネント分割）
│   │   │   ├── ui/             (FXLauncher, ChessGameApp, ControlPanel, StatusBar, MoveHistoryPanel, ClockPanel)
│   │   │   │   └── dialog/     (GameModeDialog, PromotionDialog)
│   │   │   ├── board/          (ChessBoardView, SquareView)
│   │   │   └── asset/          (PieceRenderer, PieceImageLoader)
│   │   ├── ui/shared/          # Swing/JavaFX共通ロジック（UIツールキット非依存）
│   │   │   ├── asset/          (PieceGlyphs, PiecePalette)
│   │   │   ├── board/          (BoardSelectionController, ClickOutcome)
│   │   │   ├── dialog/         (GameModeSelection)
│   │   │   └── (AiMoveApplier, ClockFormat, GameTimings, PgnPaths)
│   │   ├── InteractiveGame.java
│   │   └── Main.java
│   └── test/java/com/chessgame/
│       ├── InteractiveGameTest.java        # コンソールUIの結合テスト
│       ├── board/ (BoardTest, PositionTest)
│       ├── piece/ (PieceTypeTest, CheckDetectorTest)
│       ├── move/ (MoveTest, MoveHistoryTest)
│       ├── rules/MoveValidatorTest.java
│       ├── detection/ (CheckmateDetectorTest, DrawDetectorTest)
│       ├── notation/rules/ (FenCodecTest, SanCodecTest)
│       ├── gamestate/ (GameStateTest, TimeControlTest, TimeControlPresetTest)
│       ├── game/core/ (ChessGameTest, AiEngineParityTest)
│       ├── game/player/ (PlayerTest, AIPlayerTest)
│       ├── swing/board/SwingChessBoardPanelTest.java   # Swing 盤面パネルの結合テスト
│       ├── swing/ui/SwingChessGameFrameTest.java       # Swing メインフレームの結合テスト
│       ├── swing/ui/{dialog,panel}/ (GameModeDialogTest, StatusPanelTest, ControlPanelTest, MoveHistoryPanelTest, ClockPanelTest)
│       ├── ui/shared/ (AiMoveApplierTest, ClockFormatTest, GameTimingsTest, PgnPathsTest, asset/{PieceGlyphsTest,PiecePaletteTest}, board/{BoardSelectionControllerTest,ClickOutcomeTest}, dialog/GameModeSelectionTest)
│       └── javafx/ui/ (ChessGameAppTest, dialog/GameModeDialogTest)  # ChessGameAppTest はゲームロジックとの結合テスト
├── ai/                     # AI 着手選択（Python サブプロセス連携）
│   ├── chess_ai.py         # 難易度4の着手選択ディスパッチ（engine への委譲・movegen）
│   ├── engine.py           # 難易度4: minimax + αβ エンジン（FEN・move-gen・評価）
│   ├── invalid_bestmove_stub.py # 不正なUCI応答を返すスタブ（Javaフォールバックの結合テスト用）
│   ├── test_chess_ai.py    # chess_ai.main の入出力のテスト（pip 不要）
│   ├── test_engine.py      # 評価・探索（詰み/ただ取り/αβ一致）のテスト
│   └── test_engine_perft.py # move-gen の perft 検証テスト
├── target\classes\         # コンパイル済みクラス
├── target\test-classes\    # コンパイル済みテスト・デモクラス
├── target\ChessGame.jar    # 実行可能 JAR（build.bat 生成）
├── bin\ChessGame\          # Swing パッケージ済み exe（生成物）
├── bin\ChessGameFX\        # JavaFX パッケージ済み exe（生成物）
├── build.bat               # コンパイル → exe 生成（Windows）
├── build.sh                # コンパイルのみ（Unix）
├── .github\workflows\
│   └── ci.yml              # CI（ビルド・テスト・静的解析・週次依存監査）
├── LICENSE
└── README.md
```

## アーキテクチャ

MVC の4層構造。

| 層 | パッケージ | 役割 |
|----|-----------|------|
| Model | `com.chessgame.{board,piece,move,gamestate}.model` / `com.chessgame.model.Color` | 値オブジェクト群（`Piece` を除き不変） |
| Rules | `com.chessgame.rules` / `com.chessgame.piece.rules` / `com.chessgame.detection.rules` / `com.chessgame.notation.rules` | 副作用のない純粋なルールロジック（棋譜・FEN変換を含む） |
| Controller | `com.chessgame.game.{core,player,observer}` | ゲーム状態管理・API |
| View | `com.chessgame.swing` / `com.chessgame.javafx` | GUI 実装 |

### AI 難易度

AI の着手選択ロジック・Java↔Pythonプロトコル・エンジン内部（探索・評価・置換表等）の詳細仕様は [`AI.md`](AI.md) を参照。

| 難易度 | 選択肢 | 戦略 |
|--------|--------|------|
| 1 (Easy) | Human vs AI（Easy） | ランダムな合法手 |
| 2 (Medium) | Human vs AI（Medium） | 駒取りを優先、次いでランダム |
| 3 (Hard) | Human vs AI（Hard） | 駒の価値で評価する alpha-beta 探索（最大3手先 + 駒取りの延長） |
| 4 (Expert) | Human vs AI（Expert） | minimax + alpha-beta + 静止探索 + 反復深化 + 置換表（既定深さ3、マテリアル + PST 評価。水平線効果を静止探索で緩和） |

#### AI の着手選択（Python ブリッジ）

難易度1〜3は Java 実装（`AIPlayer`）のみで動作する。難易度4だけが Python プロセス（stdin/stdout）へ委譲し、
Python が利用できない／連携に失敗した場合は難易度3相当の Java 実装に**自動で退避**するため、
Python が無い環境でもそのまま動作する。

- **難易度1〜3** — Java 実装のみ（Python は使わない）。
- **難易度4** — [`ai/engine.py`](ai/engine.py): 盤面を FEN で渡し、minimax（negamax） + alpha-beta + 静止探索に反復深化（iterative deepening）と置換表（transposition table、Zobrist ハッシュ）を組み合わせた自己完結エンジンから、最善手を UCI（例 `e2e4`）で受け取る。フォールバックは難易度3相当の Java 探索。move-gen の正しさは perft、Java ルールとの整合性は `AiEngineParityTest` で担保する。

| 設定（システムプロパティ / 環境変数） | 既定値 | 用途 |
|---|---|---|
| `chess.ai.python` / `CHESS_AI_PYTHON` | `py` → `python3` → `python` を順に試行 | Python 実行コマンド |
| `chess.ai.script` | jar の隣の `ai/chess_ai.py`（無ければ作業ディレクトリ基準の `ai/chess_ai.py`） | AI スクリプトのパス |
| `chess.ai.depth` | `3` | 難易度4の探索深さ（持ち時間ルールのある対局では時間予算で決まる） |
| `chess.ai.timeout` | `20` | 難易度4の思考時間（秒）。持ち時間ルールのある対局では AI の残り時間の約3%（最小1秒）を、この値を上限として使う。応答は起動の余裕として思考時間＋2秒まで待つ（残り時間は超えない） |

Python 側ロジックのテスト（move-gen の perft・評価・探索を含む）:

```bat
py -m unittest discover -s ai -p "test_*.py" -v
```

## 既知の制限

- ネットワークマルチプレイは未実装

## アーキテクチャドキュメント

### パッケージ責任分離

各パッケージは単一責任の原則に従い、段階的なリファクタリングで整理されました。Phase 1-7 は `.claude/Refactor-Phase1〜7-*.md` にドキュメント化されています（Phase 8-10 の UI 細分化は個別ドキュメントを作成せず、下表と実装のみで管理）：

| フェーズ | パッケージ | 説明 |
|---------|-----------|------|
| Phase 1-2 | `board.model` / `piece.model` + `piece.rules` | 値オブジェクト（盤面：不変、駒：可変）、CheckDetector を piece に統合 |
| Phase 3-4 | `move.model` / `gamestate.model` | 移動履歴・ゲーム状態表現（`Color` は依存が広いため `model` 直下に据え置き） |
| Phase 5-6 | `detection.rules` / `game.{core,player,observer}` | チェックメイト検出の独立化、ゲームコントローラーの内部構造化 |
| Phase 7-8 | `swing.{ui,board,asset}` / `javafx.{ui,board,asset}` | Swing / JavaFX UI 責任分離 |
| Phase 9-10 | `swing.ui.{dialog,panel}` / `javafx.ui.dialog` | Swing・JavaFX UI さらなる細分化 |

なお `MoveValidator` は Phase 1 でコンポーネント統合を見送り、`com.chessgame.rules` に据え置かれている。

### Swing UI コンポーネント構造（Phase 9）

```
SwingChessGameFrame
├── GameModeDialog    # ゲームモード選択
│   └── ChessGame 生成
├── StatusPanel       # ステータス表示
│   ├── 手番・手数表示
│   └── ゲーム状態表示（王手・チェックメイト・引き分け等）
├── MoveHistoryPanel  # 棋譜（指し手履歴）表示
└── ControlPanel      # ボタン制御
    ├── NewGame ボタン
    ├── Undo ボタン
    ├── Resign ボタン
    └── Quit ボタン
```

### 設計パターン

- **Observer** — `GameObserver`: ゲーム状態変化を UI に通知
- **Strategy** — `MoveValidator`: 駒種ごとの移動ルール
- **Factory** — `ChessGame.createTwoPlayerGame()`: ゲーム生成
- **Callback** — `ControlPanel.setOnXXX()`: ボタン動作設定
- **Immutable** — `Position`, `Move`: 状態の一貫性担保（`Piece` は可変オブジェクトのため除く）

## 今後の拡張

- ネットワークマルチプレイ対応（上記「既知の制限」の解消）

## ライセンス

MIT License — 詳細は [LICENSE](LICENSE) を参照してください。

---

**更新日**: 2026年9月21日（駒クラス7種への直接ユニットテスト追加、Linux/Ubuntuでの実行ガイド追加、テスト一覧を計424件に更新）
