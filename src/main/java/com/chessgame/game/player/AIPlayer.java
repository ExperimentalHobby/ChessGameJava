/*
 * MIT License
 *
 * Copyright (c) 2026 ChessGame Project
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 */

package com.chessgame.game.player;

import com.chessgame.model.Color;
import com.chessgame.board.model.Position;
import com.chessgame.move.model.Move;
import com.chessgame.notation.rules.FenCodec;
import com.chessgame.piece.model.PieceType;
import com.chessgame.game.core.ChessGame;
import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.lang.System.Logger.Level;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.CodeSource;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;

/**
 * AIプレイヤーの実装クラス。難易度に応じた手選択ロジックを提供する。
 * 難易度1: ランダム選択、難易度2: 駒取り優先、難易度3: 素材価値最大化、
 * 難易度4: minimax + alpha-beta（Python エンジン）。
 *
 * <p>難易度1〜3は Java 実装のみで動作する（Python 側に委譲しても探索の深さ・強さの差が無く、
 * 毎手のプロセス起動コストと二重実装の保守コストだけが増えるため）。難易度4だけが
 * Python スクリプト（{@code ai/chess_ai.py}）へサブプロセス経由で委譲し、盤面を FEN で
 * 渡して minimax 探索（{@code ai/engine.py}）に最善手を求める。Python が利用できない場合や
 * 連携に失敗した場合は難易度3相当の Java 実装に退避するため、Python ランタイムが無い環境でも
 * 動作する。</p>
 *
 * <p>連携先・探索は次のシステムプロパティ／環境変数で上書きできる:</p>
 * <ul>
 *   <li>{@code chess.ai.python} / 環境変数 {@code CHESS_AI_PYTHON} — Python コマンド</li>
 *   <li>{@code chess.ai.script} — AI スクリプトのパス（既定: jar の隣の {@code ai/chess_ai.py}、
 *       無ければ作業ディレクトリ基準の {@code ai/chess_ai.py}）</li>
 *   <li>{@code chess.ai.depth} — 難易度4の探索深さ（既定 3。持ち時間ルールのある対局では時間予算で決まる）</li>
 *   <li>{@code chess.ai.timeout} — 難易度4の思考時間秒（既定 20。持ち時間ルールのある対局では上限。応答はこれに起動の余裕を足した時間まで待つ）</li>
 * </ul>
 */
public class AIPlayer extends Player {
    private static final Random random = new Random();
    private static final System.Logger LOGGER = System.getLogger(AIPlayer.class.getName());

    /** AI スクリプトの既定の相対パス（jar の隣、または作業ディレクトリ基準）。 */
    private static final String DEFAULT_SCRIPT = "ai/chess_ai.py";
    /** Python コマンドの既定候補。先頭から順に試行する。 */
    private static final List<String> DEFAULT_PYTHON_COMMANDS = List.of("py", "python3", "python");
    /** 難易度4の探索深さの上限。 */
    private static final int MAX_ENGINE_DEPTH = 10;
    /** 持ち時間ルールがある対局で、今回の思考に使う AI の残り時間の割合。 */
    private static final double THINK_TIME_FRACTION = 0.03;
    /** 思考時間とは別に、Python の起動・import と応答の受け渡しに見込む余裕（ミリ秒）。 */
    private static final long PROCESS_STARTUP_MARGIN_MILLIS = 2_000;
    /** 打ち切り後に Java 側の手を指せるよう、持ち時間に残しておく時間（ミリ秒）。 */
    private static final long FALLBACK_RESERVE_MILLIS = 200;

    /**
     * 標準出力の1行目読み取りを別スレッドで実行するためのプール。
     * readLine() を呼び出し元スレッドで直接ブロッキング実行すると、1行も出力せずに
     * 固まるスクリプトに対してタイムアウトが機能しない（Issue #167）。daemon スレッドのみ
     * 生成するため、JVM終了を妨げない。
     */
    private static final ExecutorService PYTHON_READ_EXECUTOR = Executors.newCachedThreadPool(runnable -> {
        Thread thread = new Thread(runnable, "ai-python-reader");
        thread.setDaemon(true);
        return thread;
    });

    /** Python 連携の失敗（例外・タイムアウト）を初回のみ警告ログするためのフラグ。 */
    private static final AtomicBoolean pythonFallbackWarningLogged = new AtomicBoolean(false);

    /**
     * 直近に成功した Python コマンド。次回以降の探索でこれを候補の先頭に並べ替えることで、
     * 実行環境に存在しないコマンドへの無駄なタイムアウト待ちを毎回繰り返さないようにする
     * （Issue #178）。あくまで試行順序を最適化するヒントであり、厳密な排他制御は不要なため
     * {@code volatile} で足りる（複数スレッドが異なる値で上書きし合っても、次回の探索が
     * 残りの候補へ自然にフォールバックするため機能的には問題にならない）。
     */
    private static volatile String cachedPythonCommand = null;

    private final int difficulty;

    /**
     * Python 1回の実行結果。失敗の種類を区別するのは、コマンドが存在しない・不正終了なら
     * 別の候補で再試行する価値があるが、探索がタイムアウトした場合は別コマンドでも
     * 同じ局面で同じだけ待たされるだけだから（Issue #271）。
     *
     * @param output   標準出力の1行目。失敗時は null
     * @param timedOut 起動できたが期限内に完了せず打ち切った場合 true
     */
    record PythonRun(String output, boolean timedOut) {
        static final PythonRun FAILED = new PythonRun(null, false);
        static final PythonRun TIMED_OUT = new PythonRun(null, true);
    }

    /**
     * AIプレイヤーを生成する。
     *
     * @param name       プレイヤー名
     * @param color      担当する色
     * @param difficulty 難易度（1=ランダム、2=駒取り優先、3=最善手優先、4=minimax）
     */
    public AIPlayer(String name, Color color, int difficulty) {
        super(color, name, false);
        this.difficulty = difficulty;
    }

    /**
     * 難易度を返す（テスト用）。
     *
     * @return 難易度（1=ランダム、2=駒取り優先、3=最善手優先、4=minimax）
     */
    public int getDifficulty() {
        return difficulty;
    }

    /**
     * 非同期（SwingWorker / JavaFX Task）で選択した手を、UI スレッド側で安全に
     * 適用できるかを判定する。キャンセル済み・手なし・選択時から {@link ChessGame}
     * インスタンスが変わった（New Game）・ゲームが既に終了しているのいずれかに
     * 該当すれば適用不可（false）とする。
     *
     * @param move                非同期に選択された手（null 可）
     * @param gameAtSelectionTime 選択を開始した時点の {@link ChessGame}
     * @param currentGame         適用しようとしている時点の現在の {@link ChessGame}
     * @param cancelled           非同期タスクがキャンセルされていたか
     * @return 適用してよい場合 true
     */
    public static boolean isMoveStillApplicable(Move move, ChessGame gameAtSelectionTime,
                                                 ChessGame currentGame, boolean cancelled) {
        return !cancelled && move != null && gameAtSelectionTime == currentGame
            && !currentGame.isGameOver();
    }

    /**
     * 現在のゲーム状態から難易度に応じた手を選んで返す。
     * 合法手が存在しない場合は null を返す。
     *
     * <p>難易度1〜3は Java 実装で選ぶ。難易度4は Python エンジンへ委譲し、失敗時は Java 実装に退避する。</p>
     *
     * @param game 現在のゲーム
     * @return 選択した {@link Move}、または null
     */
    public Move selectMove(ChessGame game) {
        List<Move> availableMoves = collectAllAvailableMoves(game);

        if (availableMoves.isEmpty()) {
            return null;
        }

        if (difficulty == 4) {
            if (availableMoves.size() == 1) {
                return availableMoves.get(0);
            }
            Move engineMove = trySelectWithEngine(game, availableMoves);
            if (engineMove != null) {
                return engineMove;
            }
            // Python エンジンが使えない場合は難易度3相当（1手読み最善）に退避する
            return selectBestMove(availableMoves);
        }

        return selectMoveWithJava(availableMoves);
    }

    /**
     * 現在の盤面で AI の色の全駒が指せる合法手をまとめて返す。
     * 呼び出し時点で AI の手番であること（{@link ChessGame#getAllAvailableMoves()}
     * が現在の手番の合法手を返す仕様のため）。
     *
     * @param game 現在のゲーム
     * @return 全合法手のリスト
     */
    private List<Move> collectAllAvailableMoves(ChessGame game) {
        return game.getAllAvailableMoves();
    }

    // ----------------------------------------------------------------------
    // 難易度4: Python minimax エンジン（FEN → UCI 最善手）
    // ----------------------------------------------------------------------

    /**
     * 盤面を FEN で Python エンジンに渡し、返ってきた UCI 最善手を {@link Move} に解決する。
     * スクリプト不在・起動失敗・不正な出力・合法手に一致しない場合は null を返す。
     *
     * @param game  現在のゲーム
     * @param moves 合法手のリスト（UCI からの解決に使用）
     * @return 解決した {@link Move}、失敗時は null
     */
    private Move trySelectWithEngine(ChessGame game, List<Move> moves) {
        String scriptPath = aiScriptPath();
        if (!scriptExists(scriptPath)) {
            return null;
        }

        long timeout = engineTimeoutFor(game);
        String requestJson = "{\"difficulty\":4,\"depth\":" + engineDepthFor(game)
            + ",\"timeout\":" + timeout
            + ",\"fen\":\"" + buildFen(game) + "\""
            + ",\"history\":" + toJsonArray(game.getRepetitionHistory()) + "}";
        for (String pythonCommand : pythonCommands()) {
            // 前の候補が失敗するまでに持ち時間が減るため、待ち時間の上限は試行のたびに計算し直す
            long remaining = game.hasTimeControl() ? game.getRemainingMillis(getColor()) : Long.MAX_VALUE;
            long processTimeout = processTimeoutMillis(timeout, remaining);
            if (processTimeout == 0) {
                break;
            }
            PythonRun run = runPython(pythonCommand, scriptPath, requestJson, processTimeout);
            if (run.timedOut()) {
                break;
            }
            String output = run.output();
            if (output != null && !output.isBlank()) {
                Move move = resolveUciMove(output.trim(), moves);
                if (move != null) {
                    return move;
                }
            }
        }
        return null;
    }

    // FEN は引用符やバックスラッシュを含まないため、エスケープせずに並べられる
    private static String toJsonArray(List<String> fens) {
        return fens.stream().map(fen -> "\"" + fen + "\"").collect(Collectors.joining(",", "[", "]"));
    }

    /**
     * 難易度4の今回の思考時間（秒）を返す。持ち時間ルールがある対局では AI の残り時間の約3%を使い、
     * 残りが少ないほど短くなる（最小1秒、上限は {@code chess.ai.timeout}）。無い対局は固定タイムアウト。
     * 持ち時間の少ない局面で固定の20秒を使うと、AI 自身が時間切れになりかねないため。
     *
     * @param game 現在のゲーム
     * @return エンジンに渡すタイムアウト（秒）
     */
    long engineTimeoutFor(ChessGame game) {
        long maxSeconds = engineTimeoutSeconds();
        if (!game.hasTimeControl()) {
            return maxSeconds;
        }
        long budgetSeconds = Math.round(game.getRemainingMillis(getColor()) * THINK_TIME_FRACTION / 1000.0);
        return Math.max(1, Math.min(maxSeconds, budgetSeconds));
    }

    /**
     * Python プロセスの応答を待つ上限を返す。思考時間（Python 側の締切の基準）と同じ値にすると
     * 起動時間のぶんだけ超過して打ち切られるため余裕を足す。ただし持ち時間は超えないようにする。
     *
     * @param thinkSeconds    エンジンに渡す思考時間（秒）
     * @param remainingMillis AI の残り時間（ミリ秒）。時間管理が無ければ {@link Long#MAX_VALUE}
     * @return 待ち時間の上限（ミリ秒）
     */
    static long processTimeoutMillis(long thinkSeconds, long remainingMillis) {
        long wanted = TimeUnit.SECONDS.toMillis(thinkSeconds) + PROCESS_STARTUP_MARGIN_MILLIS;
        return Math.max(0, Math.min(wanted, remainingMillis - FALLBACK_RESERVE_MILLIS));
    }

    /**
     * 難易度4の探索深さの上限を返す。持ち時間ルールがある対局では時間予算が制限になるため
     * 深さは最大まで開放し、反復深化が時間内に到達できた深さの最善手を採用させる。
     *
     * @param game 現在のゲーム
     * @return エンジンに渡す探索深さ
     */
    int engineDepthFor(ChessGame game) {
        return game.hasTimeControl() ? MAX_ENGINE_DEPTH : engineDepth();
    }

    /**
     * 現在の盤面状態を FEN 文字列に変換する。
     * 手番は AI の色、キャスリング権はキング・ルークの移動回数から導出する。
     *
     * <p>整合性テスト（{@code AiEngineParityTest}）など別パッケージのテストから検証するため public。</p>
     *
     * @param game 現在のゲーム
     * @return FEN 文字列
     */
    public String buildFen(ChessGame game) {
        // ハーフムーブクロックは実際の値を渡す（50手ルールの接近をエンジンが把握できるように）。
        // フルムーブ番号は探索に影響しないため固定値（1）を渡す。
        // 千日手の判定に使う過去の局面は、FEN とは別にリクエストの history で渡す
        return FenCodec.encode(
            game.getBoard(),
            getColor(),
            game.hasCastlingRight(Color.WHITE, true),
            game.hasCastlingRight(Color.WHITE, false),
            game.hasCastlingRight(Color.BLACK, true),
            game.hasCastlingRight(Color.BLACK, false),
            game.getEnPassantTarget(),
            game.getHalfmoveClock(),
            1);
    }

    /**
     * UCI 文字列（例 "e2e4" / "e7e8q"）を合法手リスト中の {@link Move} に解決する。
     * 一致する手が無ければ null（→ フォールバック）。
     *
     * @param uci   エンジンが返した UCI 文字列
     * @param moves 合法手のリスト
     * @return 一致する {@link Move}、または null
     */
    Move resolveUciMove(String uci, List<Move> moves) {
        if (uci.length() < 4) {
            return null;
        }
        Position from;
        Position to;
        try {
            from = Position.of(uci.substring(0, 2));
            to = Position.of(uci.substring(2, 4));
        } catch (IllegalArgumentException e) {
            return null;
        }
        PieceType promotion = uci.length() >= 5 ? charToPromotion(uci.charAt(4)) : null;

        Move promotionFallback = null;
        for (Move move : moves) {
            if (!move.getFrom().equals(from) || !move.getTo().equals(to)) {
                continue;
            }
            if (!move.isPromotion()) {
                return move;
            }
            PieceType wanted = (promotion != null) ? promotion : PieceType.QUEEN;
            if (move.getPromotionPiece() == wanted) {
                return move;
            }
            if (promotionFallback == null) {
                promotionFallback = move;
            }
        }
        return promotionFallback;
    }

    /**
     * UCI の昇格文字（q/r/b/n）を {@link PieceType} に変換する。不明な場合は null。
     */
    private PieceType charToPromotion(char c) {
        switch (Character.toLowerCase(c)) {
            case 'q': return PieceType.QUEEN;
            case 'r': return PieceType.ROOK;
            case 'b': return PieceType.BISHOP;
            case 'n': return PieceType.KNIGHT;
            default:  return null;
        }
    }

    // ----------------------------------------------------------------------
    // Python プロセス実行・設定の共通処理
    // ----------------------------------------------------------------------

    /**
     * Python スクリプトを実行し、標準出力の1行目を返す。
     * 起動失敗・タイムアウト・非ゼロ終了の場合は出力なし（{@link PythonRun#output()} が null）で返し、
     * タイムアウトで打ち切った場合は {@link PythonRun#timedOut()} が true になる。
     *
     * <p>標準出力の読み取りは別スレッドで行い、{@code timeoutMillis} 全体（読み取り＋
     * プロセス終了待ち）に期限を掛ける。1行も出力せずに固まるスクリプトに対しても、
     * 呼び出し元スレッドが無期限にブロックされないようにするため（Issue #167）。</p>
     *
     * @param pythonCommand  Python 実行コマンド
     * @param scriptPath     スクリプトのパス
     * @param requestJson    stdin に渡す JSON
     * @param timeoutMillis  実行タイムアウト（ミリ秒）
     * @return 実行結果
     */
    PythonRun runPython(String pythonCommand, String scriptPath, String requestJson, long timeoutMillis) {
        Process process = null;
        Future<String> readTask = null;
        try {
            ProcessBuilder builder = new ProcessBuilder(pythonCommand, scriptPath);
            // stderr（トレースバック等）は読まずに破棄し、パイプ詰まりを防ぐ
            builder.redirectError(ProcessBuilder.Redirect.DISCARD);
            process = builder.start();

            try (OutputStream stdin = process.getOutputStream()) {
                stdin.write(requestJson.getBytes(StandardCharsets.UTF_8));
            }

            Process startedProcess = process;
            readTask = PYTHON_READ_EXECUTOR.submit(() -> readFirstLine(startedProcess));

            long deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis);
            String output;
            try {
                output = readTask.get(timeoutMillis, TimeUnit.MILLISECONDS);
            } catch (TimeoutException e) {
                process.destroyForcibly();
                logPythonFallbackOnce("Python プロセスの応答読み取りがタイムアウトしました: " + pythonCommand, e);
                return PythonRun.TIMED_OUT;
            }

            // 読み取りに要した時間を差し引いた残り期限でプロセス終了を待つ（合計待ち時間を
            // timeoutMillis に収めるため）。既に期限を過ぎていれば即時判定のみ行う。
            long remainingNanos = deadlineNanos - System.nanoTime();
            boolean exited = remainingNanos > 0
                ? process.waitFor(remainingNanos, TimeUnit.NANOSECONDS)
                : process.waitFor(0, TimeUnit.NANOSECONDS);
            if (!exited) {
                process.destroyForcibly();
                logPythonFallbackOnce("Python プロセスの終了待ちがタイムアウトしました: " + pythonCommand);
                return PythonRun.TIMED_OUT;
            }
            if (process.exitValue() != 0) {
                // stderrはパイプ詰まり防止のためDISCARDしており内容は分からないが、
                // 終了コードだけでも記録しないとスクリプト側の例外・構文エラーが完全に
                // 不可視のまま弱いフォールバックが常態化してしまう（Issue #179）
                logPythonFallbackOnce("Python プロセスが非ゼロ終了コードで終了しました: "
                    + pythonCommand + " (exit=" + process.exitValue() + ")");
                return PythonRun.FAILED;
            }
            // このコマンドで正常にプロセスを起動・完走できたため、次回以降の探索で
            // 先頭候補として優先する（Issue #178）
            cachedPythonCommand = pythonCommand;
            return new PythonRun(output, false);
        } catch (IOException | InterruptedException | ExecutionException e) {
            // Python 未インストール・スタブの異常終了など：フォールバックし、初回のみ警告する
            if (readTask != null) {
                readTask.cancel(true);
            }
            if (process != null) {
                process.destroyForcibly();
            }
            logPythonFallbackOnce("Python プロセスの実行に失敗しました: " + pythonCommand, e);
            return PythonRun.FAILED;
        }
    }

    /**
     * プロセスの標準出力から1行目を読み取る。{@link #PYTHON_READ_EXECUTOR} 上で実行され、
     * {@code runPython} 側は {@link Future#get(long, TimeUnit)} で期限を掛けて待つ。
     */
    private static String readFirstLine(Process process) throws IOException {
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            return reader.readLine();
        }
    }

    /**
     * Python 連携の失敗（非ゼロ終了など、例外を伴わないケース）を JVM 起動後1回だけ
     * 警告ログする（Issue #179）。
     */
    private static void logPythonFallbackOnce(String message) {
        if (pythonFallbackWarningLogged.compareAndSet(false, true)) {
            LOGGER.log(Level.WARNING,
                message + "。以降 AI は Java 実装にフォールバックします（このログは初回のみ出力されます）。");
        }
    }

    /**
     * Python 連携の失敗（例外・タイムアウト）を JVM 起動後1回だけ警告ログする。
     */
    private static void logPythonFallbackOnce(String message, Exception cause) {
        if (pythonFallbackWarningLogged.compareAndSet(false, true)) {
            LOGGER.log(Level.WARNING,
                message + "。以降 AI は Java 実装にフォールバックします（このログは初回のみ出力されます）。",
                cause);
        }
    }

    /**
     * 試行する Python コマンドの候補リストを返す。
     * {@code chess.ai.python} / {@code CHESS_AI_PYTHON} が指定されていればそれを優先する。
     * 明示指定が無い場合は、直近に成功したコマンド（あれば）を先頭にした順序で返す。
     *
     * @return Python コマンド候補
     */
    List<String> pythonCommands() {
        String override = System.getProperty("chess.ai.python");
        if (override == null || override.isBlank()) {
            override = System.getenv("CHESS_AI_PYTHON");
        }
        if (override != null && !override.isBlank()) {
            return List.of(override);
        }
        return withCachedCommandFirst(cachedPythonCommand, DEFAULT_PYTHON_COMMANDS);
    }

    /**
     * 既定候補リストを、キャッシュされたコマンド（あれば）を先頭にした順序で返す。
     * キャッシュが無い、または既定候補に含まれない値（override由来等）の場合は既定順のまま返す。
     * 並べ替え後のリストにも残りの候補は全て含まれるため、キャッシュされたコマンドが失敗しても
     * 呼び出し側の既存ループがそのまま残りの候補を試す（通常の探索への自然なフォールバック）。
     *
     * <p>副作用のない静的関数として切り出し、実プロセスを起動せずに単体テストできるようにしている。</p>
     *
     * @param cachedCommand   直近に成功したコマンド（null 可）
     * @param defaultCommands 既定候補リスト
     * @return 並べ替え後の候補リスト
     */
    static List<String> withCachedCommandFirst(String cachedCommand, List<String> defaultCommands) {
        if (cachedCommand == null || !defaultCommands.contains(cachedCommand)) {
            return defaultCommands;
        }
        List<String> reordered = new ArrayList<>(defaultCommands.size());
        reordered.add(cachedCommand);
        for (String candidate : defaultCommands) {
            if (!candidate.equals(cachedCommand)) {
                reordered.add(candidate);
            }
        }
        return reordered;
    }

    /**
     * テスト専用: プロセス間・スレッド間で共有される Python コマンドキャッシュをリセットする。
     * テストが静的状態を汚染して後続のテストに影響しないようにするために使う。
     */
    static void resetCachedPythonCommandForTesting() {
        cachedPythonCommand = null;
    }

    /**
     * テスト専用: 現在キャッシュされている Python コマンドを返す（未キャッシュなら null）。
     */
    static String getCachedPythonCommandForTesting() {
        return cachedPythonCommand;
    }

    /**
     * テスト専用: Python フォールバック警告の「初回のみ」フラグをリセットする。
     * このフラグはJVM起動後1回だけ発火するstatic状態のため、他テストの副作用で
     * 立ったままだと後続テストで警告ログの発火を検証できなくなる。
     */
    static void resetPythonFallbackWarningLoggedForTesting() {
        pythonFallbackWarningLogged.set(false);
    }

    /**
     * AI スクリプトのパスを返す（{@code chess.ai.script} で上書き可能）。
     *
     * @return スクリプトのパス
     */
    private String aiScriptPath() {
        String override = System.getProperty("chess.ai.script");
        return override != null ? override : resolveDefaultScript(codeSourceLocation());
    }

    /**
     * 既定の AI スクリプトのパスを決める。jar で起動された配布版（jpackage の app-image）では
     * 作業ディレクトリに {@code ai/} が無いため、jar の隣の {@code ai/chess_ai.py} を使う。
     * 作業ディレクトリ基準のままだと、配布版では常にスクリプト不在になる上、起動元フォルダに
     * 置かれた意図しないスクリプトを実行してしまう。jar の隣に無い場合（開発時のクラス
     * ディレクトリ起動など）は従来どおり作業ディレクトリ基準の相対パスを返す。
     *
     * @param codeSourceLocation このクラスの配置場所（jar またはクラスディレクトリ）。不明なら null
     * @return スクリプトのパス
     */
    static String resolveDefaultScript(Path codeSourceLocation) {
        if (codeSourceLocation != null && Files.isRegularFile(codeSourceLocation)) {
            Path baseDir = codeSourceLocation.toAbsolutePath().getParent();
            if (baseDir != null) {
                Path candidate = baseDir.resolve(DEFAULT_SCRIPT);
                if (Files.isRegularFile(candidate)) {
                    return candidate.toString();
                }
            }
        }
        return DEFAULT_SCRIPT;
    }

    private static Path codeSourceLocation() {
        try {
            CodeSource source = AIPlayer.class.getProtectionDomain().getCodeSource();
            return source == null ? null : Path.of(source.getLocation().toURI());
        } catch (URISyntaxException | RuntimeException e) {
            return null;
        }
    }

    /**
     * スクリプトの存在を確認する。見つからない場合は Python 連携を諦めて Java 実装に
     * フォールバックするが、難易度4が黙って弱くならないよう初回のみ警告ログを残す。
     */
    private static boolean scriptExists(String scriptPath) {
        File script = new File(scriptPath);
        if (script.isFile()) {
            return true;
        }
        logPythonFallbackOnce("AI スクリプトが見つかりません: " + script.getAbsolutePath());
        return false;
    }

    /**
     * 難易度4の探索深さを返す（{@code chess.ai.depth}、既定3、範囲1〜10）。
     */
    private int engineDepth() {
        return parseBoundedIntProperty("chess.ai.depth", 3, 1, MAX_ENGINE_DEPTH);
    }

    /**
     * 難易度4の実行タイムアウト秒を返す（{@code chess.ai.timeout}、既定20、範囲1〜600）。
     */
    private long engineTimeoutSeconds() {
        return parseBoundedIntProperty("chess.ai.timeout", 20, 1, 600);
    }

    /**
     * 整数システムプロパティを範囲制限付きで読み取る。未設定・不正値は既定値を返す。
     */
    private int parseBoundedIntProperty(String key, int defaultValue, int min, int max) {
        try {
            int value = Integer.parseInt(System.getProperty(key, Integer.toString(defaultValue)).trim());
            return Math.max(min, Math.min(max, value));
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    // ----------------------------------------------------------------------
    // 難易度1〜3の着手選択（Java 実装）。難易度4の Python 退避先でもある
    // ----------------------------------------------------------------------

    /**
     * 難易度1〜3の着手選択。難易度に応じて Java 側で手を選ぶ。
     *
     * @param availableMoves 選択候補の合法手リスト
     * @return 選択した手
     */
    private Move selectMoveWithJava(List<Move> availableMoves) {
        // difficulty 1（default）: ランダム選択
        // difficulty 2: 駒取り優先
        // difficulty 3: 素材価値が最大になる手を選択
        switch (difficulty) {
            case 2:
                return selectMoveWithPreference(availableMoves);
            case 3:
                return selectBestMove(availableMoves);
            default:
                return availableMoves.get(random.nextInt(availableMoves.size()));
        }
    }

    /**
     * 難易度2用。駒を取る手を優先して選択し、なければランダムに選ぶ。
     *
     * @param availableMoves 選択候補の合法手リスト
     * @return 選択した手
     */
    private Move selectMoveWithPreference(List<Move> availableMoves) {
        List<Move> captures = availableMoves.stream()
            .filter(m -> m.getCapturedPieceType() != null)
            .toList();

        if (!captures.isEmpty()) {
            return captures.get(random.nextInt(captures.size()));
        }
        return availableMoves.get(random.nextInt(availableMoves.size()));
    }

    /**
     * 難易度3用。素材の増え方（取る駒の価値と昇格による増分）が最大になる手を選ぶ。最大の手が複数ある
     * （駒を取れず昇格もできない局面では全手が同点）ときは、先頭固定にせずその中からランダムに選ぶ。
     * 先頭固定だと毎回同じ手を指して千日手を招きやすいため。
     *
     * @param availableMoves 選択候補の合法手リスト
     * @return 選択した手
     */
    private Move selectBestMove(List<Move> availableMoves) {
        List<Move> bestMoves = new ArrayList<>();
        int bestScore = Integer.MIN_VALUE;

        for (Move move : availableMoves) {
            int score = materialGain(move);
            if (score > bestScore) {
                bestScore = score;
                bestMoves.clear();
            }
            if (score == bestScore) {
                bestMoves.add(move);
            }
        }
        return bestMoves.get(random.nextInt(bestMoves.size()));
    }

    private int materialGain(Move move) {
        int gain = getPieceValue(move.getCapturedPieceType());
        if (move.isPromotion()) {
            // 昇格するポーンは盤から消えるため、昇格先の価値から差し引く
            gain += getPieceValue(move.getPromotionPiece()) - getPieceValue(PieceType.PAWN);
        }
        return gain;
    }

    /**
     * 指定した駒種の素材価値を返す。null の場合は 0。
     * 価値は {@link com.chessgame.piece.model.PieceType#getMaterialValue()} に集約されている。
     *
     * @param pieceType 価値を調べる駒種（null 可）
     * @return 素材価値（駒がなければ 0）
     */
    private int getPieceValue(PieceType pieceType) {
        if (pieceType == null) {
            return 0;
        }
        return pieceType.getMaterialValue();
    }
}
