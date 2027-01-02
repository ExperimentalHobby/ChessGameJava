package com.chessgame.game.player;

import com.chessgame.model.Color;
import com.chessgame.board.model.Position;
import com.chessgame.move.model.Move;
import com.chessgame.piece.model.PieceType;
import com.chessgame.game.core.ChessGame;
import com.chessgame.gamestate.model.TimeControl;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * AIPlayer の着手選択を検証するテスト。
 *
 * <p>Python ブリッジ経由・Java フォールバックのどちらでも成立する「挙動上の性質」を
 * 検証する。Python が利用できない環境（CI 等）でも安定して通るよう、検証結果は
 * RNG のシード列ではなく難易度ごとの選択ロジックに対して行う。</p>
 */
public class AIPlayerTest {

    private ChessGame game;

    @BeforeEach
    public void setUp() {
        game = ChessGame.createTwoPlayerGame("White", "Black");
        game.startNewGame();
    }

    @AfterEach
    public void tearDown() {
        // フォールバック検証で上書きしたシステムプロパティを必ず元に戻す
        System.clearProperty("chess.ai.script");
        System.clearProperty("chess.ai.python");
        System.clearProperty("chess.ai.depth");
        System.clearProperty("chess.ai.timeout");
        // Issue #178: Pythonコマンドキャッシュがテスト間で残らないようにリセットする
        AIPlayer.resetCachedPythonCommandForTesting();
        // Issue #179: フォールバック警告の「初回のみ」フラグもテスト間で残らないようにリセットする
        AIPlayer.resetPythonFallbackWarningLoggedForTesting();
    }

    /** exe 配布版（jar 起動）では、作業ディレクトリではなく jar の隣の ai/ を使う。 */
    @Test
    public void testResolveDefaultScriptPrefersAiFolderNextToJar(@TempDir Path dir) throws IOException {
        Path jar = Files.createFile(dir.resolve("ChessGame.jar"));
        Path script = Files.createFile(Files.createDirectory(dir.resolve("ai")).resolve("chess_ai.py"));

        assertThat(AIPlayer.resolveDefaultScript(jar)).isEqualTo(script.toString());
    }

    /** jar の隣に ai/ が無ければ従来どおり作業ディレクトリ基準の既定パスにする。 */
    @Test
    public void testResolveDefaultScriptFallsBackWhenJarHasNoAiFolder(@TempDir Path dir) throws IOException {
        Path jar = Files.createFile(dir.resolve("ChessGame.jar"));

        assertThat(AIPlayer.resolveDefaultScript(jar)).isEqualTo("ai/chess_ai.py");
    }

    /** 開発時（クラスディレクトリ起動）や場所不明の場合も従来どおりの既定パス。 */
    @Test
    public void testResolveDefaultScriptFallsBackForClassesDirectoryOrUnknownLocation(@TempDir Path dir)
            throws IOException {
        Files.createFile(Files.createDirectory(dir.resolve("ai")).resolve("chess_ai.py"));

        assertThat(AIPlayer.resolveDefaultScript(dir)).isEqualTo("ai/chess_ai.py");
        assertThat(AIPlayer.resolveDefaultScript(null)).isEqualTo("ai/chess_ai.py");
    }

    /**
     * Issue #259: スクリプトが見つからないと難易度4が黙って難易度3相当に落ちていた。
     * 原因が追えるよう、スクリプト不在でも合法手は返しつつ警告ログを出すこと。
     */
    @Test
    public void testLogsWarningWhenScriptIsMissing() {
        System.setProperty("chess.ai.script", "ai/__no_such_script__.py");

        List<LogRecord> records = new ArrayList<>();
        Handler handler = new Handler() {
            @Override
            public void publish(LogRecord record) {
                records.add(record);
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };
        Logger julLogger = Logger.getLogger(AIPlayer.class.getName());
        julLogger.addHandler(handler);
        try {
            Move move = new AIPlayer("AI", Color.WHITE, 4).selectMove(game);

            assertThat(move).isNotNull();
            assertThat(records)
                .anyMatch(r -> r.getLevel() == Level.WARNING
                    && r.getMessage() != null
                    && r.getMessage().contains("AI スクリプトが見つかりません"));
        } finally {
            julLogger.removeHandler(handler);
        }
    }

    /** Python 実行結果を候補コマンドごとに差し込み、実際に試行されたコマンドを記録するテスト用 AI。 */
    private static final class ScriptedPythonAi extends AIPlayer {
        private final List<String> candidates;
        private final java.util.Map<String, AIPlayer.PythonRun> results;
        final List<String> attempted = new ArrayList<>();

        ScriptedPythonAi(int difficulty, List<String> candidates,
                         java.util.Map<String, AIPlayer.PythonRun> results) {
            super("AI", Color.WHITE, difficulty);
            this.candidates = candidates;
            this.results = results;
        }

        @Override
        List<String> pythonCommands() {
            return candidates;
        }

        @Override
        AIPlayer.PythonRun runPython(String pythonCommand, String scriptPath, String requestJson,
                                     long timeoutMillis) {
            attempted.add(pythonCommand);
            return results.get(pythonCommand);
        }
    }

    /**
     * Issue #271: 起動できた Python の探索がタイムアウトしたのに別コマンドで同じ探索を
     * やり直すと、待ち時間が候補数倍（最大60秒）になる。タイムアウトなら即Javaフォールバックへ。
     */
    @Test
    public void testDoesNotRetryOtherPythonCommandsAfterTimeout() {
        ScriptedPythonAi ai = new ScriptedPythonAi(4, List.of("py", "python3", "python"),
            java.util.Map.of("py", AIPlayer.PythonRun.TIMED_OUT,
                "python3", AIPlayer.PythonRun.FAILED, "python", AIPlayer.PythonRun.FAILED));

        Move move = ai.selectMove(game);

        assertThat(ai.attempted).containsExactly("py");
        assertThat(move).isNotNull(); // Java フォールバックで合法手を返す
        assertThat(game.getAvailableMoves(move.getFrom())).contains(move);
    }

    /** 対照: コマンドが存在しない（起動失敗）場合は、次の候補で再試行する。 */
    @Test
    public void testTriesNextPythonCommandWhenLaunchFails() {
        ScriptedPythonAi ai = new ScriptedPythonAi(4, List.of("py", "python3"),
            java.util.Map.of("py", AIPlayer.PythonRun.FAILED,
                "python3", new AIPlayer.PythonRun("e2e4", false)));

        Move move = ai.selectMove(game);

        assertThat(ai.attempted).containsExactly("py", "python3");
        assertThat(move.getFrom()).isEqualTo(Position.of("e2")); // 応答の UCI（e2e4）の手が選ばれる
        assertThat(move.getTo()).isEqualTo(Position.of("e4"));
    }

    /** Issue #280: 難易度1〜3は Python を一切起動せず、Java 実装だけで合法手を返す。 */
    @ParameterizedTest(name = "difficulty={0}")
    @org.junit.jupiter.params.provider.ValueSource(ints = {1, 2, 3})
    public void testDifficulty1To3NeverLaunchPython(int difficulty) {
        ScriptedPythonAi ai = new ScriptedPythonAi(difficulty, List.of("py", "python3", "python"), java.util.Map.of());

        Move move = ai.selectMove(game);

        assertThat(ai.attempted).isEmpty();
        assertThat(move).isNotNull();
        assertThat(game.getAvailableMoves(move.getFrom())).contains(move);
    }

    /** 詰み局面では合法手が0のため、各難易度とも selectMove は null を返す。 */
    @Test
    public void testSelectMoveReturnsNullOnCheckmate() {
        ChessGame checkmateGame = ChessGame.fromFen("R5k1/5ppp/8/8/8/8/8/4K3 b - - 0 1",
            Player.human(Color.WHITE, "W"), Player.human(Color.BLACK, "B"));

        for (int difficulty = 1; difficulty <= 4; difficulty++) {
            AIPlayer ai = new AIPlayer("AI", Color.BLACK, difficulty);
            assertThat(ai.selectMove(checkmateGame)).as("difficulty %d", difficulty).isNull();
        }
    }

    /** ステイルメイト局面では合法手が0のため、各難易度とも selectMove は null を返す。 */
    @Test
    public void testSelectMoveReturnsNullOnStalemate() {
        ChessGame stalemateGame = ChessGame.fromFen("k7/8/8/8/8/8/5q2/7K w - - 0 1",
            Player.human(Color.WHITE, "W"), Player.human(Color.BLACK, "B"));

        for (int difficulty = 1; difficulty <= 4; difficulty++) {
            AIPlayer ai = new AIPlayer("AI", Color.WHITE, difficulty);
            assertThat(ai.selectMove(stalemateGame)).as("difficulty %d", difficulty).isNull();
        }
    }

    /**
     * Issue #277: 駒を取れない局面で難易度3が常に先頭の手を選ぶと、毎回同じ手を指す。
     * 複数回試行すれば異なる手が選ばれる。
     */
    @Test
    public void testDifficulty3VariesAmongTiedMovesInJavaFallback() {
        AIPlayer ai = new AIPlayer("AI", Color.WHITE, 3);

        java.util.Set<Move> picked = new java.util.HashSet<>();
        for (int i = 0; i < 100; i++) {
            Move move = ai.selectMove(game);
            assertThat(move.getCapturedPieceType()).isNull(); // 初期局面に取れる駒は無い
            picked.add(move);
        }

        assertThat(picked.size()).isGreaterThan(1);
    }

    /** 初期局面では各難易度とも合法手（白の手）を 1 つ返す。 */
    @Test
    public void testSelectsLegalMoveFromInitialPosition() {
        for (int difficulty = 1; difficulty <= 3; difficulty++) {
            AIPlayer ai = new AIPlayer("AI", Color.WHITE, difficulty);
            Move move = ai.selectMove(game);
            assertThat(move).as("difficulty %d", difficulty).isNotNull();
            assertThat(game.getAvailableMoves(move.getFrom())).contains(move);
        }
    }

    /**
     * 難易度2〜4は、唯一のcaptureが存在する局面で確実にそれを選ぶ（駒得優先ロジック）。
     * 難易度2・3は Java 実装のみ。難易度4は Python 連携が正常・スクリプト欠如・不正応答の
     * いずれの状態でも同じ結果になるべきなので、意味のある組み合わせをパラメータ化して検証する。
     */
    @ParameterizedTest(name = "difficulty={0}, pythonState={1}")
    @MethodSource("capturePreferenceScenarios")
    public void selectMovePrefersCaptureAcrossDifficultyAndPythonState(
            int difficulty, String pythonState, String scriptOverride, String depthOverride) {
        if (scriptOverride != null) {
            System.setProperty("chess.ai.script", scriptOverride);
        }
        if (depthOverride != null) {
            System.setProperty("chess.ai.depth", depthOverride);
        }
        playMovesToOfferBlackACapture();

        AIPlayer ai = new AIPlayer("AI", Color.BLACK, difficulty);
        Move move = ai.selectMove(game);

        assertThat(move).isNotNull();
        assertThat(move.getCapturedPieceType()).isNotNull();
        assertThat(move.getTo()).isEqualTo(Position.of("d5"));
    }

    private static Stream<Arguments> capturePreferenceScenarios() {
        return Stream.of(
            Arguments.of(2, "normal", null, null),
            Arguments.of(3, "normal", null, null),
            Arguments.of(4, "normal", null, "2"),
            Arguments.of(4, "script missing", "ai/__no_such_script__.py", "2"),
            Arguments.of(4, "invalid engine response", "ai/invalid_bestmove_stub.py", "2")
        );
    }

    /** 難易度4は合法手を返す（Python エンジン経由、または難易度3フォールバック）。 */
    @Test
    public void testDifficulty4ReturnsLegalMove() {
        System.setProperty("chess.ai.depth", "2"); // テスト高速化のため浅め
        AIPlayer ai = new AIPlayer("AI", Color.WHITE, 4);

        Move move = ai.selectMove(game);

        assertThat(move).isNotNull();
        assertThat(game.getAvailableMoves(move.getFrom())).contains(move);
    }

    /**
     * Pythonプロセスがタイムアウトした場合、強制終了(destroyForcibly)してJava
     * （難易度3相当）にフォールバックする。runPythonは難易度1〜3・4共通の処理のため、
     * タイムアウトを短縮できる難易度4で検証する（難易度1〜3は固定5秒でテストが遅くなる）。
     */
    @Test
    public void testFallsBackToJavaWhenPythonProcessTimesOut() {
        System.setProperty("chess.ai.script", "ai/hanging_stub.py");
        System.setProperty("chess.ai.depth", "2");
        System.setProperty("chess.ai.timeout", "1"); // タイムアウトを短縮してテストを高速化
        playMovesToOfferBlackACapture();

        AIPlayer ai = new AIPlayer("AI", Color.BLACK, 4);
        Move move = ai.selectMove(game);

        assertThat(move).isNotNull();
        assertThat(move.getCapturedPieceType()).isNotNull();
        assertThat(move.getTo()).isEqualTo(Position.of("d5"));
    }

    /**
     * Issue #167: 1行も出力せずに固まるスクリプトでも、期限内にJavaフォールバックへ
     * 切り替わらなければならない。runPython が readLine() を先にブロッキング実行して
     * いると、この種のスタブでは無期限にハングしてタイムアウト処理へ到達できない。
     * chess.ai.timeout=1 に対し @Timeout(5) は十分な安全マージンを持たせている。
     */
    @Test
    @Timeout(value = 5, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    public void testFallsBackToJavaWhenPythonProducesNoOutputAndHangs() {
        System.setProperty("chess.ai.script", "ai/silent_hang_stub.py");
        System.setProperty("chess.ai.depth", "2");
        System.setProperty("chess.ai.timeout", "1"); // タイムアウトを短縮してテストを高速化
        playMovesToOfferBlackACapture();

        AIPlayer ai = new AIPlayer("AI", Color.BLACK, 4);
        Move move = ai.selectMove(game);

        assertThat(move).isNotNull();
        assertThat(move.getCapturedPieceType()).isNotNull();
        assertThat(move.getTo()).isEqualTo(Position.of("d5"));
    }

    /** Python コマンドが不正でも Java フォールバックに切り替わる。 */
    @Test
    public void testFallsBackToJavaWhenPythonCommandInvalid() {
        System.setProperty("chess.ai.python", "definitely-not-a-real-python-command");
        AIPlayer ai = new AIPlayer("AI", Color.WHITE, 4);

        Move move = ai.selectMove(game);

        assertThat(move).isNotNull();
        assertThat(game.getAvailableMoves(move.getFrom())).contains(move);
    }

    /**
     * Issue #179: Python プロセスが非ゼロ終了コードで終了した場合、stderr は
     * DISCARD で破棄されるため、警告ログを出さないと原因不明のまま弱いフォールバックが
     * 常態化してしまう。初回のみ警告ログが出ることと、Java 実装へ正しくフォールバック
     * して合法手を返すことの両方を検証する。
     */
    @Test
    public void testLogsWarningWhenPythonExitsWithNonZeroCode() {
        // 候補コマンド(py/python3/python)を複数試す既定ロジックだと、環境によっては
        // 前段の候補が起動失敗(IOException)で先に「初回のみ」枠を消費してしまい、
        // 本テストが検証したい非ゼロ終了時のログが観測できなくなる。
        // 実インタプリタ名を決め打ちせず、既定スクリプトへの正常な呼び出しを1回行って
        // 動作するコマンドをキャッシュ（Issue #178）させ、次の呼び出しではキャッシュされた
        // （＝この環境で確実に動く）コマンドが候補の先頭に来るようにする
        System.setProperty("chess.ai.depth", "2");
        new AIPlayer("AI", Color.WHITE, 4).selectMove(game);
        assumeTrue(AIPlayer.getCachedPythonCommandForTesting() != null, "Python が実行できないためスキップ");
        AIPlayer.resetPythonFallbackWarningLoggedForTesting();

        System.setProperty("chess.ai.script", "ai/nonzero_exit_stub.py");

        List<LogRecord> records = new ArrayList<>();
        Handler handler = new Handler() {
            @Override
            public void publish(LogRecord record) {
                records.add(record);
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };
        Logger julLogger = Logger.getLogger(AIPlayer.class.getName());
        julLogger.addHandler(handler);
        try {
            AIPlayer ai = new AIPlayer("AI", Color.WHITE, 4);
            Move move = ai.selectMove(game);

            assertThat(move).isNotNull();
            assertThat(game.getAvailableMoves(move.getFrom())).contains(move);
            assertThat(records)
                .as("非ゼロ終了時に警告ログが出ること")
                .anyMatch(r -> r.getLevel() == Level.WARNING
                    && r.getMessage() != null
                    && r.getMessage().contains("非ゼロ終了"));
        } finally {
            julLogger.removeHandler(handler);
        }
    }

    /**
     * Issue #178: キャッシュされたコマンドが候補リストの先頭に来ることを検証する
     * {@code withCachedCommandFirst} のテスト。副作用のない純粋関数のためここで単体テストする。
     */
    @Test
    public void testWithCachedCommandFirstPutsCachedCommandAtFront() {
        List<String> result = AIPlayer.withCachedCommandFirst("python3", List.of("py", "python3", "python"));

        assertThat(result).containsExactly("python3", "py", "python");
    }

    /** キャッシュが無い（null）場合は既定の候補順のまま。 */
    @Test
    public void testWithCachedCommandFirstReturnsDefaultOrderWhenCacheIsNull() {
        List<String> result = AIPlayer.withCachedCommandFirst(null, List.of("py", "python3", "python"));

        assertThat(result).containsExactly("py", "python3", "python");
    }

    /** キャッシュされた値が既定候補に含まれない場合（override由来等）は既定順のまま。 */
    @Test
    public void testWithCachedCommandFirstIgnoresCacheNotInDefaultList() {
        List<String> result = AIPlayer.withCachedCommandFirst("custom-python", List.of("py", "python3", "python"));

        assertThat(result).containsExactly("py", "python3", "python");
    }

    /**
     * Issue #178: Python連携が成功すると、そのコマンドが以降の探索でキャッシュされ、
     * 2回目の呼び出し以降も同じコマンドが再利用され続けることを検証する。
     * 実行環境に有効な Python インタプリタが必要なため、無い場合はスキップする
     * （{@code AiEngineParityTest} と同じ {@code assumeTrue} パターン）。
     */
    @Test
    public void testSuccessfulPythonCommandIsCachedAcrossCalls() {
        System.setProperty("chess.ai.depth", "2");
        AIPlayer ai = new AIPlayer("AI", Color.WHITE, 4);
        assumeTrue(ai.selectMove(game) != null, "Python が実行できないためスキップ");
        assumeTrue(AIPlayer.getCachedPythonCommandForTesting() != null,
            "Python が実行できないためスキップ（Javaフォールバックで着手された）");

        String cachedAfterFirstCall = AIPlayer.getCachedPythonCommandForTesting();

        game.startNewGame();
        ai.selectMove(game);

        assertThat(AIPlayer.getCachedPythonCommandForTesting()).isEqualTo(cachedAfterFirstCall);
    }

    /**
     * 非同期（SwingWorker/JavaFX Task）で選択した手を安全に適用できるかを判定する
     * {@code isMoveStillApplicable} のテスト。GUI を介さない純粋な判定ロジックのため
     * ここで単体テストする。
     */
    @Test
    public void testIsMoveStillApplicableTrueWhenNothingChanged() {
        Move move = Move.normal(Position.of("e2"), Position.of("e4"));

        boolean result = AIPlayer.isMoveStillApplicable(move, game, game, false);

        assertThat(result).isTrue();
    }

    /** タスクがキャンセル済みの場合は適用しない。 */
    @Test
    public void testIsMoveStillApplicableFalseWhenCancelled() {
        Move move = Move.normal(Position.of("e2"), Position.of("e4"));

        boolean result = AIPlayer.isMoveStillApplicable(move, game, game, true);

        assertThat(result).isFalse();
    }

    /** 選択された手が null（合法手なし等）の場合は適用しない。 */
    @Test
    public void testIsMoveStillApplicableFalseWhenMoveIsNull() {
        boolean result = AIPlayer.isMoveStillApplicable(null, game, game, false);

        assertThat(result).isFalse();
    }

    /** New Game 等で選択時と別の ChessGame インスタンスに切り替わっていた場合は適用しない。 */
    @Test
    public void testIsMoveStillApplicableFalseWhenGameInstanceChanged() {
        Move move = Move.normal(Position.of("e2"), Position.of("e4"));
        ChessGame differentGame = ChessGame.createTwoPlayerGame("White", "Black");
        differentGame.startNewGame();

        boolean result = AIPlayer.isMoveStillApplicable(move, game, differentGame, false);

        assertThat(result).isFalse();
    }

    /** ゲームが既に終了している（投了・チェックメイト等）場合は適用しない。 */
    @Test
    public void testIsMoveStillApplicableFalseWhenGameIsOver() {
        Move move = Move.normal(Position.of("e2"), Position.of("e4"));
        game.resign(Color.WHITE);

        boolean result = AIPlayer.isMoveStillApplicable(move, game, game, false);

        assertThat(result).isFalse();
    }

    /** 初期局面の buildFen 出力が標準開始局面の FEN と一致する。 */
    @Test
    public void testBuildFenStartingPosition() {
        AIPlayer ai = new AIPlayer("AI", Color.WHITE, 4);

        String fen = ai.buildFen(game);

        assertThat(fen).isEqualTo("rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1");
    }

    // ===================== 持ち時間連動の思考時間（Issue #279） =====================

    private static ChessGame timedGame(long initialMillis) {
        return new ChessGame(Player.human(Color.WHITE, "You"), new AIPlayer("AI", Color.BLACK, 4),
            new TimeControl(initialMillis, 0L));
    }

    @Test
    public void testEngineSearchStaysFixedWhenThereIsNoTimeControl() {
        AIPlayer ai = new AIPlayer("AI", Color.BLACK, 4);

        assertThat(ai.engineTimeoutFor(game)).isEqualTo(20L);
        assertThat(ai.engineDepthFor(game)).isEqualTo(3);
    }

    @Test
    public void testEngineThinkTimeIsAboutThreePercentOfRemainingTime() {
        AIPlayer ai = new AIPlayer("AI", Color.BLACK, 4);

        // 10分(600秒)の3% = 18秒
        assertThat(ai.engineTimeoutFor(timedGame(600_000L))).isEqualTo(18L);
    }

    @Test
    public void testEngineThinkTimeShrinksAsRemainingTimeDecreases() {
        AIPlayer ai = new AIPlayer("AI", Color.BLACK, 4);

        long plenty = ai.engineTimeoutFor(timedGame(600_000L));
        long some = ai.engineTimeoutFor(timedGame(300_000L));
        long little = ai.engineTimeoutFor(timedGame(100_000L));

        assertThat(plenty).isGreaterThan(some);
        assertThat(some).isGreaterThan(little);
    }

    @Test
    public void testEngineThinkTimeHasOneSecondFloorWhenAlmostOutOfTime() {
        AIPlayer ai = new AIPlayer("AI", Color.BLACK, 4);

        assertThat(ai.engineTimeoutFor(timedGame(5_000L))).isEqualTo(1L);
    }

    @Test
    public void testEngineThinkTimeIsCappedByConfiguredTimeout() {
        AIPlayer ai = new AIPlayer("AI", Color.BLACK, 4);
        ChessGame classical = timedGame(3_600_000L); // 60分の3% = 108秒

        assertThat(ai.engineTimeoutFor(classical)).isEqualTo(20L);
        System.setProperty("chess.ai.timeout", "5");
        assertThat(ai.engineTimeoutFor(classical)).isEqualTo(5L);
    }

    @Test
    public void testEngineSearchDepthIsOpenedUpWhenTimeBudgetIsTheLimit() {
        // 時間ベースでは固定深さ(既定3)で打ち切らず、反復深化が時間内に到達できる深さまで探索させる
        AIPlayer ai = new AIPlayer("AI", Color.BLACK, 4);

        assertThat(ai.engineDepthFor(timedGame(600_000L))).isGreaterThan(ai.engineDepthFor(game));
    }

    /** Issue #278: 50手ルールの接近をエンジンが把握できるよう、実際のハーフムーブクロックを FEN に含める。 */
    @Test
    public void testBuildFenReflectsHalfmoveClock() {
        assertThat(game.makeMove(Position.of("g1"), Position.of("f3"))).isTrue();
        assertThat(game.makeMove(Position.of("g8"), Position.of("f6"))).isTrue();
        assertThat(game.makeMove(Position.of("f3"), Position.of("g1"))).isTrue();
        assertThat(game.getHalfmoveClock()).isEqualTo(3);

        String fen = new AIPlayer("AI", Color.BLACK, 4).buildFen(game);

        // 駒取りもポーン移動も無い3手を指した直後なので、ハーフムーブクロックは 3
        assertThat(fen.split(" ")[4]).isEqualTo("3");
    }

    /** キャスリング権の一部喪失・アンパッサン対象ありの局面で buildFen が正しい FEN を返す。 */
    @Test
    public void testBuildFenReflectsCastlingRightsAndEnPassant() {
        assertThat(game.makeMove(Position.of("a2"), Position.of("a4"))).isTrue();
        assertThat(game.makeMove(Position.of("a7"), Position.of("a5"))).isTrue();
        // 白のルークを動かして白のクイーンサイドキャスリング権を喪失させる
        assertThat(game.makeMove(Position.of("a1"), Position.of("a3"))).isTrue();
        assertThat(game.makeMove(Position.of("b7"), Position.of("b6"))).isTrue();
        // 黒の2マス前進でアンパッサン対象を発生させる
        assertThat(game.makeMove(Position.of("e2"), Position.of("e4"))).isTrue();
        assertThat(game.makeMove(Position.of("f7"), Position.of("f5"))).isTrue();

        AIPlayer ai = new AIPlayer("AI", Color.WHITE, 4);
        String fen = ai.buildFen(game);

        assertThat(fen).isEqualTo("rnbqkbnr/2ppp1pp/1p6/p4p2/P3P3/R7/1PPP1PPP/1NBQKBNR w Kkq f6 0 1");
    }

    /**
     * 1. e4 d5 2. exd5 と進め、黒に唯一の capture（Qd8xd5）を提示する局面を作る。
     * 実行後の手番は黒。
     */
    private void playMovesToOfferBlackACapture() {
        assertThat(game.makeMove(Position.of("e2"), Position.of("e4"))).isTrue();
        assertThat(game.makeMove(Position.of("d7"), Position.of("d5"))).isTrue();
        assertThat(game.makeMove(Position.of("e4"), Position.of("d5"))).isTrue();
        assertThat(game.getCurrentPlayer().getColor()).isEqualTo(Color.BLACK);
    }

    /** resolveUciMove は4文字に満たないUCI文字列を解決できず null を返す（→フォールバック）。 */
    @Test
    public void testResolveUciMoveReturnsNullForTooShortInput() {
        AIPlayer ai = new AIPlayer("AI", Color.WHITE, 4);

        assertThat(ai.resolveUciMove("e7e", promotionCandidates())).isNull();
        assertThat(ai.resolveUciMove("", promotionCandidates())).isNull();
    }

    /**
     * resolveUciMove は、指定された昇格先が候補に無い場合でも、同じ移動元・移動先の
     * 昇格手（最初に見つかったもの）にフォールバックする。
     */
    @Test
    public void testResolveUciMoveFallsBackWhenRequestedPromotionIsMissing() {
        AIPlayer ai = new AIPlayer("AI", Color.WHITE, 4);
        Position from = Position.of("e7");
        Position to = Position.of("e8");
        // ナイト昇格だけを候補にし、クイーン昇格を要求する
        List<Move> knightOnly = List.of(Move.promotion(from, to, PieceType.KNIGHT));

        Move resolved = ai.resolveUciMove("e7e8q", knightOnly);

        assertThat(resolved).isNotNull();
        assertThat(resolved.getPromotionPiece()).isEqualTo(PieceType.KNIGHT);
    }

    /** resolveUciMove は "e7e8q" のような昇格付きUCIを、昇格先が一致する Move に解決する。 */
    @Test
    public void testResolveUciMoveSelectsQueenPromotion() {
        AIPlayer ai = new AIPlayer("AI", Color.WHITE, 4);
        List<Move> moves = promotionCandidates();

        Move resolved = ai.resolveUciMove("e7e8q", moves);

        assertThat(resolved).isNotNull();
        assertThat(resolved.getPromotionPiece()).isEqualTo(PieceType.QUEEN);
    }

    /** resolveUciMove は "e7e8r" を ROOK 昇格の Move に解決する。 */
    @Test
    public void testResolveUciMoveSelectsRookPromotion() {
        AIPlayer ai = new AIPlayer("AI", Color.WHITE, 4);
        List<Move> moves = promotionCandidates();

        Move resolved = ai.resolveUciMove("e7e8r", moves);

        assertThat(resolved).isNotNull();
        assertThat(resolved.getPromotionPiece()).isEqualTo(PieceType.ROOK);
    }

    /** resolveUciMove は "e7e8b" を BISHOP 昇格の Move に解決する。 */
    @Test
    public void testResolveUciMoveSelectsBishopPromotion() {
        AIPlayer ai = new AIPlayer("AI", Color.WHITE, 4);
        List<Move> moves = promotionCandidates();

        Move resolved = ai.resolveUciMove("e7e8b", moves);

        assertThat(resolved).isNotNull();
        assertThat(resolved.getPromotionPiece()).isEqualTo(PieceType.BISHOP);
    }

    /** resolveUciMove は "e7e8n" を KNIGHT 昇格の Move に解決する。 */
    @Test
    public void testResolveUciMoveSelectsKnightPromotion() {
        AIPlayer ai = new AIPlayer("AI", Color.WHITE, 4);
        List<Move> moves = promotionCandidates();

        Move resolved = ai.resolveUciMove("e7e8n", moves);

        assertThat(resolved).isNotNull();
        assertThat(resolved.getPromotionPiece()).isEqualTo(PieceType.KNIGHT);
    }

    /** resolveUciMove は不正な昇格文字（q/r/b/n 以外）を QUEEN 昇格にフォールバックする。 */
    @Test
    public void testResolveUciMoveFallsBackToQueenOnInvalidPromotionChar() {
        AIPlayer ai = new AIPlayer("AI", Color.WHITE, 4);
        List<Move> moves = promotionCandidates();

        Move resolved = ai.resolveUciMove("e7e8z", moves);

        assertThat(resolved).isNotNull();
        assertThat(resolved.getPromotionPiece()).isEqualTo(PieceType.QUEEN);
    }

    /** e7e8/e8 への4種の昇格先すべてを候補として持つ合法手リストを返す。 */
    private List<Move> promotionCandidates() {
        Position from = Position.of("e7");
        Position to = Position.of("e8");
        return List.of(
            Move.promotion(from, to, PieceType.QUEEN),
            Move.promotion(from, to, PieceType.ROOK),
            Move.promotion(from, to, PieceType.BISHOP),
            Move.promotion(from, to, PieceType.KNIGHT)
        );
    }

    /** Issue #339: 思考時間と同じ上限で打ち切ると、Python の起動時間ぶんだけ超過してしまう。 */
    @Test
    public void testProcessTimeoutAllowsStartupMarginOverThinkTime() {
        assertThat(AIPlayer.processTimeoutMillis(1, Long.MAX_VALUE)).isEqualTo(3_000);
    }

    /** 残り時間から退避用の時間を引いた値が上限になり、残りが少なければ待たない。 */
    @Test
    public void testProcessTimeoutDoesNotExceedRemainingTime() {
        assertThat(AIPlayer.processTimeoutMillis(1, 2_000)).isEqualTo(1_800);
        assertThat(AIPlayer.processTimeoutMillis(1, 100)).isZero();
    }

    /** Issue #339: 思考時間を少し超えて返った手も、打ち切らずに採用する。 */
    @Test
    @Timeout(value = 10, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    public void testAcceptsMoveReturnedSlightlyAfterThinkTime() {
        AIPlayer probe = new AIPlayer("AI", Color.BLACK, 4);
        assumeTrue(probe.pythonCommands().stream().anyMatch(
            c -> probe.runPython(c, "ai/invalid_bestmove_stub.py", "{}", 10_000).output() != null),
            "Python が使えない環境では検証できない");
        System.setProperty("chess.ai.script", "ai/late_stub.py");
        System.setProperty("chess.ai.timeout", "1");
        playMovesToOfferBlackACapture();

        Move move = new AIPlayer("AI", Color.BLACK, 4).selectMove(game);

        assertThat(move.getFrom()).isEqualTo(Position.of("a7"));
        assertThat(move.getTo()).isEqualTo(Position.of("a6"));
    }

    /** Issue #339: 指せる手が1つなら探索しても結果は変わらないため、時間を使わない。 */
    @Test
    public void testDoesNotLaunchPythonWhenOnlyOneLegalMove() {
        ChessGame forced = ChessGame.fromFen("7k/8/8/8/8/8/1q6/K7 w - - 0 1",
            Player.human(Color.WHITE, "White"), Player.human(Color.BLACK, "Black"));
        ScriptedPythonAi ai = new ScriptedPythonAi(4, List.of("py"),
            java.util.Map.of("py", AIPlayer.PythonRun.FAILED));

        Move move = ai.selectMove(forced);

        assertThat(move.getTo()).isEqualTo(Position.of("b2"));
        assertThat(ai.attempted).isEmpty();
    }

    /** 起動に失敗して次の候補を試すときは、それまでに経過した時間を差し引いた上限で待つ。 */
    @Test
    public void testRecalculatesProcessTimeoutForEachPythonCommand() {
        ChessGame timed = ChessGame.fromFen("4k3/8/8/8/8/8/4P3/4K3 w - - 0 1",
            Player.human(Color.WHITE, "White"), Player.human(Color.BLACK, "Black"),
            new TimeControl(2_000, 0));
        List<Long> timeouts = new ArrayList<>();
        AIPlayer ai = new AIPlayer("AI", Color.WHITE, 4) {
            @Override
            List<String> pythonCommands() {
                return List.of("py", "python3");
            }

            @Override
            PythonRun runPython(String pythonCommand, String scriptPath, String requestJson,
                                long timeoutMillis) {
                timeouts.add(timeoutMillis);
                try {
                    Thread.sleep(500);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return PythonRun.FAILED;
            }
        };

        ai.selectMove(timed);

        assertThat(timeouts).hasSize(2);
        assertThat(timeouts.get(1)).isLessThanOrEqualTo(timeouts.get(0) - 400);
    }

    /** エンジンへのリクエストには、千日手の判定に使う過去の局面が入る。 */
    @Test
    public void testEngineRequestContainsRepetitionHistory() {
        ChessGame played = ChessGame.createTwoPlayerGame("White", "Black");
        final String start = played.toFen();
        played.makeMove(Position.of("g1"), Position.of("f3"));
        final String afterFirst = played.toFen();
        played.makeMove(Position.of("g8"), Position.of("f6"));
        List<String> requests = new ArrayList<>();
        AIPlayer ai = new AIPlayer("AI", Color.WHITE, 4) {
            @Override
            List<String> pythonCommands() {
                return List.of("py");
            }

            @Override
            PythonRun runPython(String pythonCommand, String scriptPath, String requestJson,
                                long timeoutMillis) {
                requests.add(requestJson);
                return PythonRun.FAILED;
            }
        };

        ai.selectMove(played);

        assertThat(requests).hasSize(1);
        assertThat(requests.get(0)).contains("\"history\":[\"" + start + "\",\"" + afterFirst + "\"]");
    }

    /** Hard は取れる駒が無くても、昇格できるならクイーンに昇格する。 */
    @Test
    public void testHardPromotesToQueenWhenNothingCanBeCaptured() {
        assertAlwaysPromotesToQueen(3, "8/P7/8/8/8/8/8/k1K5 w - - 0 1");
    }

    /** 昇格の増分（8点）は、ルークを取る手（5点）より優先する。 */
    @Test
    public void testHardPrefersPromotionOverCapturingRook() {
        assertAlwaysPromotesToQueen(3, "4k3/P7/8/7r/8/8/8/4K2R w - - 0 1");
    }

    /** Python が使えず退避した Expert も、Hard と同じく昇格を評価する。 */
    @Test
    public void testExpertFallbackPromotesToQueen() {
        System.setProperty("chess.ai.script", "ai/__no_such_script__.py");

        assertAlwaysPromotesToQueen(4, "8/P7/8/8/8/8/8/k1K5 w - - 0 1");
    }

    /** 取れる駒が無くても、1手で詰ませられるなら詰ませる。 */
    @Test
    public void testHardPlaysMateInOne() {
        ChessGame mating = ChessGame.fromFen("6k1/5ppp/8/8/8/8/8/R5K1 w - - 0 1",
            Player.human(Color.WHITE, "White"), Player.human(Color.BLACK, "Black"));
        AIPlayer ai = new AIPlayer("AI", Color.WHITE, 3);

        for (int i = 0; i < 20; i++) {
            assertThat(ai.selectMove(mating).getTo()).isEqualTo(Position.of("a8"));
        }
    }

    /**
     * 読みの末端が王手のときは逃げる手まで読み、その先の駒得を見落とさない。
     * クイーンで c5 を取ると、その後の王手で a8 のルークも取れる。
     */
    @Test
    public void testHardSeesMaterialWonAfterCheckAtSearchHorizon() {
        ChessGame checking = ChessGame.fromFen("r7/2Q5/8/2q4K/3k4/8/8/2R5 w - - 0 1",
            Player.human(Color.WHITE, "White"), Player.human(Color.BLACK, "Black"));
        AIPlayer ai = new AIPlayer("AI", Color.WHITE, 3);

        for (int i = 0; i < 20; i++) {
            Move move = ai.selectMove(checking);

            assertThat(move.getFrom()).isEqualTo(Position.of("c7"));
            assertThat(move.getTo()).isEqualTo(Position.of("c5"));
        }
    }

    /** 先読みは盤面のコピーで行い、対局中の盤面は変えない。 */
    @Test
    public void testHardDoesNotChangeBoardWhileSearching() {
        String before = game.getBoard().toString();
        String fen = game.toFen();

        new AIPlayer("AI", Color.WHITE, 3).selectMove(game);

        assertThat(game.getBoard().toString()).isEqualTo(before);
        assertThat(game.toFen()).isEqualTo(fen);
    }

    /** 取り返されて損になる駒は取らない。 */
    @Test
    public void testHardDoesNotTakeDefendedPawnWithQueen() {
        ChessGame defended = ChessGame.fromFen("4k3/8/4p3/3p4/8/8/8/3QK3 w - - 0 1",
            Player.human(Color.WHITE, "White"), Player.human(Color.BLACK, "Black"));
        AIPlayer ai = new AIPlayer("AI", Color.WHITE, 3);

        for (int i = 0; i < 20; i++) {
            assertThat(ai.selectMove(defended).getTo()).isNotEqualTo(Position.of("d5"));
        }
    }

    /** 同点の手はランダムに選ぶため、繰り返し選ばせて常にクイーン昇格になることを確かめる。 */
    private void assertAlwaysPromotesToQueen(int difficulty, String fen) {
        ChessGame promoting = ChessGame.fromFen(fen,
            Player.human(Color.WHITE, "White"), Player.human(Color.BLACK, "Black"));
        AIPlayer ai = new AIPlayer("AI", Color.WHITE, difficulty);

        for (int i = 0; i < 100; i++) {
            Move move = ai.selectMove(promoting);

            assertThat(move.getPromotionPiece()).as("選んだ手: %s", move).isEqualTo(PieceType.QUEEN);
        }
    }
}
