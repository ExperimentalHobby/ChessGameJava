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

package com.chessgame.javafx.ui;

import com.chessgame.game.player.AIPlayer;
import com.chessgame.game.core.ChessGame;
import com.chessgame.game.observer.GameObserver;
import com.chessgame.model.Color;
import com.chessgame.gamestate.model.GameState;
import com.chessgame.move.model.Move;
import com.chessgame.javafx.board.ChessBoardView;
import com.chessgame.javafx.ui.dialog.GameModeDialog;
import com.chessgame.ui.shared.AiMoveApplier;
import com.chessgame.ui.shared.GameTimings;
import com.chessgame.ui.shared.GameUndo;
import com.chessgame.ui.shared.PgnLoader;
import com.chessgame.ui.shared.PgnPaths;
import com.chessgame.ui.shared.dialog.GameModeSelection;
import javafx.animation.KeyFrame;
import javafx.animation.PauseTransition;
import javafx.animation.Timeline;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.concurrent.Task;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.ButtonType;
import javafx.geometry.Insets;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.layout.BorderPane;
import javafx.stage.FileChooser;
import javafx.stage.Stage;
import javafx.util.Duration;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * JavaFX チェスゲームアプリケーションのメインクラス。
 * {@link Application} を継承して JavaFX ウィンドウを構築し、
 * {@link GameObserver} を実装してゲームイベントをUIに反映する。
 */
public class ChessGameApp extends Application implements GameObserver {
    private ChessGame game;
    private ChessBoardView boardView;
    private StatusBar statusBar;
    private ControlPanel controlPanel;
    private MoveHistoryPanel moveHistoryPanel;
    private ClockPanel clockPanel;
    private boolean isAIGame = false;
    private PauseTransition aiDelay;
    private Timeline clockTimeline;
    private Task<Move> aiTask;
    private Stage primaryStage;

    @Override
    public void start(Stage primaryStage) {
        this.primaryStage = primaryStage;
        game = ChessGame.createTwoPlayerGame("White Player", "Black Player");
        game.addObserver(this);

        boardView = new ChessBoardView(game);
        statusBar = new StatusBar();
        controlPanel = new ControlPanel();
        moveHistoryPanel = new MoveHistoryPanel(game);
        clockPanel = new ClockPanel(game);

        controlPanel.setOnNewGame(this::showGameModeDialog);
        controlPanel.setOnUndo(this::undoMove);
        controlPanel.setOnResign(this::resign);
        controlPanel.setOnSavePgn(this::savePgn);
        controlPanel.setOnOpenPgn(this::openPgn);
        controlPanel.setOnCopyFen(this::copyFen);
        controlPanel.setOnQuit(Platform::exit);

        BorderPane root = new BorderPane();
        root.setPadding(new Insets(10));
        root.setTop(clockPanel);
        root.setCenter(boardView);
        root.setBottom(statusBar);
        root.setRight(controlPanel);
        root.setLeft(moveHistoryPanel);

        Scene scene = new Scene(root, 640, 550);
        primaryStage.setTitle("Chess Game [JavaFX]");
        primaryStage.setScene(scene);
        primaryStage.setResizable(false);
        primaryStage.show();

        clockPanel.updateClocks();
        showGameModeDialog();
    }

    /**
     * ゲームモード選択ダイアログを表示し、選択結果に応じてゲームをセットアップする。
     * ダイアログを閉じた（キャンセル）場合は何もしない。時計・AI・observer の後始末は選択が確定してから行うため、
     * キャンセル時に進行中の対局へ影響しない。
     */
    private void showGameModeDialog() {
        GameModeDialog.showDialog(primaryStage).ifPresent(this::startSelectedGame);
    }

    /**
     * 選択されたゲームへ差し替える。旧対局の時計・AI を止めて observer を外し、新しいゲームを開始する。
     *
     * @param selection ダイアログで選択された結果
     */
    private void startSelectedGame(GameModeSelection.Result selection) {
        if (aiDelay != null) {
            aiDelay.stop();
        }
        if (clockTimeline != null) {
            clockTimeline.stop();
        }
        cancelPendingAiTask();

        game.removeObserver(this);
        game = selection.game();
        isAIGame = selection.aiGame();
        game.addObserver(this);
        boardView.setGame(game);
        moveHistoryPanel.setGame(game);
        clockPanel.setGame(game);

        game.startNewGame();
        boardView.resetView();
        statusBar.resetStatus();
        updateStatusBar();
        clockPanel.updateClocks();
        controlPanel.setUndoDisabled(true);
        startClockTimelineIfNeeded();
    }

    /**
     * 持ち時間ルールが設定されている場合、残り時間表示・時間切れ検出を定期的にポーリングする
     * タイムラインを開始する。ルール無しの対局では何もしない。
     */
    private void startClockTimelineIfNeeded() {
        if (!game.hasTimeControl()) {
            return;
        }

        clockTimeline = new Timeline(new KeyFrame(Duration.millis(GameTimings.CLOCK_TICK_MS), e -> {
            if (game.checkTimeout()) {
                clockTimeline.stop();
            }
            clockPanel.updateClocks();
        }));
        clockTimeline.setCycleCount(Timeline.INDEFINITE);
        clockTimeline.play();
    }

    /**
     * ゲーム状態変化時に AI の次の手をスケジュールすべきかを判定する。
     * {@code ChessGameApp} は {@code Application} を継承しヘッドレスCI環境で
     * インスタンス化できないため、判定ロジックを static メソッドとして切り出し、
     * JavaFX Toolkit を介さず単体テストできるようにしている
     * （{@code com.chessgame.swing.ui.SwingChessGameFrame} の同名メソッドと対をなす）。
     */
    static boolean shouldScheduleAiMove(boolean isAIGame, GameState.GameStatus newStatus) {
        return isAIGame
            && (newStatus == GameState.GameStatus.IN_PROGRESS || newStatus == GameState.GameStatus.CHECK);
    }

    /**
     * {@link GameTimings#aiMoveDelayMs} の遅延後に AI の手の選択（バックグラウンド実行）を開始する。
     * AI の番でない場合は何もしない。
     */
    private void scheduleAIMove() {
        if (game.isGameOver()) {
            return;
        }
        if (!(game.getCurrentPlayer() instanceof AIPlayer)) {
            return;
        }

        if (aiDelay != null) {
            aiDelay.stop();
        }
        cancelPendingAiTask();

        // AI の手番中は Undo を無効化する（バックグラウンド思考中に Undo されると
        // 選択結果が古い盤面向けになり不整合を起こすため、手番の間ずっと塞ぐ）
        controlPanel.setUndoDisabled(true);

        aiDelay = new PauseTransition(Duration.millis(GameTimings.aiMoveDelayMs(game.hasTimeControl())));
        aiDelay.setOnFinished(e -> startAiTask());
        aiDelay.play();
    }

    /**
     * AI の手をバックグラウンドスレッドで選択する。{@code selectMove} は Python
     * サブプロセスの起動・待機を伴うため（難易度4は最大20秒）、JavaFX Application
     * Thread 上で同期実行するとウィンドウ全体がフリーズしてしまう。{@link Task} を
     * 別スレッドで実行し、結果の適用は完了コールバック（FX スレッド上で実行される）で行う。
     */
    private void startAiTask() {
        if (game.isGameOver()) {
            return;
        }
        if (!(game.getCurrentPlayer() instanceof AIPlayer)) {
            return;
        }

        // New Game で this.game が差し替わった場合を検知するため、開始時点の参照を保持する
        final ChessGame gameAtStart = game;
        final AIPlayer ai = (AIPlayer) game.getCurrentPlayer();

        Task<Move> task = new Task<>() {
            @Override
            protected Move call() {
                return ai.selectMove(gameAtStart);
            }
        };
        task.setOnSucceeded(e -> applyAiTaskResult(task.getValue(), gameAtStart, false));
        task.setOnCancelled(e -> applyAiTaskResult(null, gameAtStart, true));
        task.setOnFailed(e -> applyAiTaskResult(null, gameAtStart, true));

        aiTask = task;
        Thread thread = new Thread(task, "ai-move-selector");
        thread.setDaemon(true);
        thread.start();
    }

    /**
     * バックグラウンドで選択された AI の手を、適用可能であれば盤面に反映する。
     * 適用しない場合（キャンセル・New Game によるゲーム差し替え等）は、
     * 同じゲームのままであれば無効化した Undo ボタンの状態を戻す。
     */
    private void applyAiTaskResult(Move move, ChessGame gameAtStart, boolean cancelled) {
        boolean applied = AiMoveApplier.applyAiMoveIfStillValid(gameAtStart, game, move, cancelled);
        if (applied) {
            boardView.updateBoardDisplay();
        } else if (game == gameAtStart) {
            controlPanel.setUndoDisabled(game.getMoveHistory().isEmpty());
        }
    }

    /**
     * 思考中の AI task が残っていればキャンセルする。New Game・破棄済みゲームに
     * 対して古い選択結果が適用されるのを防ぐために呼ぶ。
     */
    private void cancelPendingAiTask() {
        if (aiTask != null) {
            aiTask.cancel();
            aiTask = null;
        }
    }

    /**
     * 直前の手を取り消す。AI 対戦中は AI の手も合わせて2手分戻す。
     */
    private void undoMove() {
        if (game.getMoveHistory().isEmpty()) {
            return;
        }
        if (aiDelay != null) {
            aiDelay.stop();
        }
        GameUndo.undo(game, isAIGame);
        boardView.resetView();
        updateStatusBar();
    }

    /**
     * 確認ダイアログを表示し、承認された場合に人間側のプレイヤーを投了させる。
     * Human vs AI では AI の手番中でも常に人間側を投了させる（2人対戦では現在の手番のまま）。
     */
    private void resign() {
        Alert alert = new Alert(Alert.AlertType.CONFIRMATION);
        alert.setTitle("Resign");
        alert.setHeaderText("Resign Game?");
        alert.setContentText("Are you sure you want to resign?");

        alert.showAndWait().ifPresent(response -> {
            if (response == ButtonType.OK) {
                game.resign(game.getResigningColor());
                updateStatusBar();
            }
        });
    }

    /**
     * ファイル選択ダイアログで指定したパスに、現在の対局をPGN形式で保存する。
     * 拡張子 ".pgn" が無ければ自動付与する。
     */
    private void savePgn() {
        FileChooser chooser = new FileChooser();
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("PGN files (*.pgn)", "*.pgn"));
        java.io.File file = chooser.showSaveDialog(primaryStage);
        if (file == null) {
            return;
        }

        Path path = PgnPaths.resolvePgnPath(file.toPath());
        if (PgnPaths.needsOverwriteConfirmation(path) && new Alert(Alert.AlertType.CONFIRMATION,
                path.getFileName() + " は既に存在します。上書きしますか？", ButtonType.YES, ButtonType.NO)
                .showAndWait().filter(button -> button == ButtonType.YES).isEmpty()) {
            return;
        }
        try {
            Files.writeString(path, game.toPgn());
        } catch (IOException e) {
            showErrorAlert("保存に失敗しました: " + e.getMessage());
        }
    }

    /**
     * ファイル選択ダイアログで指定したPGNファイルを読み込んで対局を復元する。
     * PGNには難易度・AI情報が保存されていないため、読み込み後は常にHuman vs Humanとして
     * 扱う（元がAI対戦でもAIの自動着手を無効化する）。読み込み失敗時は現在の対局を
     * 変更しない。
     */
    private void openPgn() {
        FileChooser chooser = new FileChooser();
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("PGN files (*.pgn)", "*.pgn"));
        java.io.File file = chooser.showOpenDialog(primaryStage);
        if (file == null) {
            return;
        }

        String pgn;
        try {
            pgn = Files.readString(file.toPath());
        } catch (IOException e) {
            showErrorAlert("読み込みに失敗しました: " + e.getMessage());
            return;
        }

        PgnLoader.Result result = PgnLoader.load(pgn);
        if (!result.isLoaded()) {
            showErrorAlert(result.errorMessage());
            return;
        }

        if (aiDelay != null) {
            aiDelay.stop();
        }
        if (clockTimeline != null) {
            clockTimeline.stop();
        }
        cancelPendingAiTask();

        game.removeObserver(this);
        game = result.game();
        game.addObserver(this);
        boardView.setGame(game);
        moveHistoryPanel.setGame(game);
        clockPanel.setGame(game);
        isAIGame = false;

        boardView.resetView();
        updateStatusBar();
        clockPanel.updateClocks();
    }

    /**
     * 現在の局面のFEN文字列をシステムクリップボードにコピーする。
     */
    private void copyFen() {
        ClipboardContent content = new ClipboardContent();
        content.putString(game.toFen());
        Clipboard.getSystemClipboard().setContent(content);

        Alert alert = new Alert(Alert.AlertType.INFORMATION);
        alert.setTitle("Copy FEN");
        alert.setHeaderText(null);
        alert.setContentText("FENをクリップボードにコピーしました。");
        alert.showAndWait();
    }

    /**
     * エラーメッセージのアラートを表示する。
     *
     * @param message 表示するメッセージ
     */
    private void showErrorAlert(String message) {
        Alert alert = new Alert(Alert.AlertType.ERROR);
        alert.setTitle("エラー");
        alert.setHeaderText(null);
        alert.setContentText(message);
        alert.showAndWait();
    }

    /**
     * 現在の手番プレイヤー名と手数をステータスバーに反映し、Undo ボタン状態を更新する。
     */
    private void updateStatusBar() {
        statusBar.updateStatus(game.getCurrentPlayer().getName() + " to move");
        statusBar.updateMoveCount(game.getMoveHistory().size());
        controlPanel.setUndoDisabled(game.getMoveHistory().isEmpty());
    }

    /**
     * 盤面変化の通知。着手・undo・New Game のいずれでも発火するため、棋譜パネルと手数の更新に使う。
     * ステータス文言は後続の {@link #onGameStateChanged} が決めるため、ここでは上書きしない。
     */
    @Override
    public void onBoardChanged() {
        moveHistoryPanel.updateMoveHistory();
        statusBar.updateMoveCount(game.getMoveHistory().size());
    }

    /**
     * 手確定の通知。AI の手のスケジュールは onGameStateChanged で行うため空実装。
     * notifyMoveMade は notifyGameStateChanged より先に発火するため、ここでスケジュールすると
     * 直後の onGameStateChanged 側のボタン状態更新に Undo 無効化が上書きされてしまう。
     */
    @Override
    public void onMoveMade(Move move) {}

    /**
     * ゲーム状態変化の通知。ボタン状態を更新した後、AI 対戦中なら次の手をスケジュールする。
     * Undo 無効化（scheduleAIMove 内）を必ずボタン状態更新の後に適用するため、この順序を守る。
     *
     * @param newStatus 新しい {@link GameState.GameStatus}
     */
    @Override
    public void onGameStateChanged(GameState.GameStatus newStatus) {
        switch (newStatus) {
            // 王手: Undo は履歴があれば有効のまま
            case CHECK:
                statusBar.setCheckStatus(game.getCurrentPlayer().getColor().toString());
                controlPanel.setUndoDisabled(game.getMoveHistory().isEmpty());
                break;
            // チェックメイト: 勝者は getCurrentPlayer() の反対側
            case CHECKMATE:
                statusBar.setCheckmateStatus(game.getCurrentPlayer().getColor().opposite().toString());
                controlPanel.setUndoDisabled(true);
                break;
            case STALEMATE:
                statusBar.setStalemateStatus();
                controlPanel.setUndoDisabled(true);
                break;
            case FIFTY_MOVE_RULE:
                statusBar.setDrawStatus("Fifty-move rule");
                controlPanel.setUndoDisabled(true);
                break;
            case THREEFOLD_REPETITION:
                statusBar.setDrawStatus("Threefold repetition");
                controlPanel.setUndoDisabled(true);
                break;
            case INSUFFICIENT_MATERIAL:
                statusBar.setDrawStatus("Insufficient material");
                controlPanel.setUndoDisabled(true);
                break;
            case WHITE_RESIGNED:
                statusBar.setResignStatus("Black");
                controlPanel.setUndoDisabled(true);
                break;
            case BLACK_RESIGNED:
                statusBar.setResignStatus("White");
                controlPanel.setUndoDisabled(true);
                break;
            case WHITE_TIMEOUT:
                statusBar.setTimeoutStatus("Black");
                controlPanel.setUndoDisabled(true);
                break;
            case BLACK_TIMEOUT:
                statusBar.setTimeoutStatus("White");
                controlPanel.setUndoDisabled(true);
                break;
            case TIMEOUT_VS_INSUFFICIENT_MATERIAL:
                statusBar.setDrawStatus("Timeout vs lone king");
                controlPanel.setUndoDisabled(true);
                break;
            default:
                updateStatusBar();
                break;
        }

        if (shouldScheduleAiMove(isAIGame, newStatus)) {
            scheduleAIMove();
        }
    }

    /**
     * 王手検出の通知。
     *
     * @param kingColor 王手されているキングの色
     */
    @Override
    public void onCheckDetected(Color kingColor) {
        statusBar.setCheckStatus(kingColor.toString());
    }

    /**
     * ゲーム終了の通知。時計を停止してから終了ダイアログを表示する。
     *
     * @param winner 勝者の色。引き分けの場合は null
     */
    @Override
    public void onGameOver(Color winner) {
        if (clockTimeline != null) {
            clockTimeline.stop();
        }
        // メッセージは通知時点の状態で確定させる（遅延実行の間に New Game 等で状態が変わっても影響しない）
        String message = winner != null ? winner + " wins!" : drawReasonMessage();
        // 時間切れは clockTimeline の KeyFrame（アニメーション処理中）から通知されるため、
        // showAndWait を直接呼ぶと IllegalStateException になる。処理の外へ遅延させる。
        Platform.runLater(() -> showGameOverDialog(message));
    }

    /**
     * winner が null（引き分け）の場合に、具体的な引き分け理由を含むメッセージを返す。
     */
    private String drawReasonMessage() {
        return switch (game.getGameStatus()) {
            case FIFTY_MOVE_RULE -> "Draw! Fifty-move rule!";
            case THREEFOLD_REPETITION -> "Draw! Threefold repetition!";
            case INSUFFICIENT_MATERIAL -> "Draw! Insufficient material!";
            case TIMEOUT_VS_INSUFFICIENT_MATERIAL -> "Draw! Timeout, but the opponent has only a king!";
            default -> "Draw! Stalemate!";
        };
    }

    private void showGameOverDialog(String message) {
        Alert alert = new Alert(Alert.AlertType.INFORMATION);
        alert.setTitle("Game Over");
        alert.setHeaderText("Game Over");
        alert.setContentText(message);
        alert.showAndWait();
    }

    public static void main(String[] args) {
        launch(args);
    }
}
