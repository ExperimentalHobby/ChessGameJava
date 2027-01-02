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

import com.chessgame.game.core.ChessGame;
import com.chessgame.game.observer.GameObserver;
import com.chessgame.model.Color;
import com.chessgame.gamestate.model.GameState;
import com.chessgame.move.model.Move;
import com.chessgame.javafx.board.ChessBoardView;
import com.chessgame.javafx.ui.dialog.GameModeDialog;
import com.chessgame.ui.shared.GameSession;
import com.chessgame.ui.shared.PgnLoader;
import com.chessgame.ui.shared.PgnPaths;
import com.chessgame.ui.shared.dialog.GameModeSelection;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.ButtonType;
import javafx.geometry.Insets;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.layout.BorderPane;
import javafx.stage.FileChooser;
import javafx.stage.Stage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * JavaFX チェスゲームアプリケーションのメインクラス。
 * {@link Application} を継承して JavaFX ウィンドウを構築し、
 * {@link GameObserver} を実装してゲームイベントをUIに反映する。
 */
public class ChessGameApp extends Application implements GameObserver, GameSession.View {
    private ChessGame game;
    private ChessBoardView boardView;
    private StatusBar statusBar;
    private ControlPanel controlPanel;
    private MoveHistoryPanel moveHistoryPanel;
    private ClockPanel clockPanel;
    private GameSession session;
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
        session = new GameSession(this, new FxUiScheduler(), game);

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
     * 選択されたゲームへ差し替えて開始する。
     *
     * @param selection ダイアログで選択された結果
     */
    private void startSelectedGame(GameModeSelection.Result selection) {
        session.start(selection.game(), selection.aiGame());
        boardView.resetView();
        statusBar.resetStatus();
        updateStatusBar();
    }

    @Override
    public void bindGame(ChessGame newGame) {
        game.removeObserver(this);
        game = newGame;
        game.addObserver(this);
        boardView.setGame(game);
        moveHistoryPanel.setGame(game);
        clockPanel.setGame(game);
    }

    @Override
    public void refreshClock() {
        clockPanel.updateClocks();
    }

    @Override
    public void aiMoveApplied() {
        boardView.updateBoardDisplay();
    }

    @Override
    public void setUndoEnabled(boolean enabled) {
        controlPanel.setUndoDisabled(!enabled);
    }

    @Override
    public void setResignEnabled(boolean enabled) {
        // JavaFX版の ControlPanel は投了ボタンを無効化しない
    }

    /**
     * 直前の手を取り消す。
     */
    private void undoMove() {
        if (game.getMoveHistory().isEmpty()) {
            return;
        }
        session.undo();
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

        session.load(result.game());
        boardView.resetView();
        updateStatusBar();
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
     * 現在の手番プレイヤー名と手数をステータスバーに反映する。
     */
    private void updateStatusBar() {
        statusBar.updateStatus(game.getCurrentPlayer().getName() + " to move");
        statusBar.updateMoveCount(game.getMoveHistory().size());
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
     * 手確定の通知。表示の更新は他の通知で行うため空実装。
     */
    @Override
    public void onMoveMade(Move move) {}

    /**
     * ゲーム状態変化の通知。ステータスバーを更新する。
     *
     * @param newStatus 新しい {@link GameState.GameStatus}
     */
    @Override
    public void onGameStateChanged(GameState.GameStatus newStatus) {
        switch (newStatus) {
            // 王手
            case CHECK:
                statusBar.setCheckStatus(game.getCurrentPlayer().getColor().toString());
                break;
            // チェックメイト: 勝者は getCurrentPlayer() の反対側
            case CHECKMATE:
                statusBar.setCheckmateStatus(game.getCurrentPlayer().getColor().opposite().toString());
                break;
            case STALEMATE:
                statusBar.setStalemateStatus();
                break;
            case FIFTY_MOVE_RULE:
                statusBar.setDrawStatus("Fifty-move rule");
                break;
            case THREEFOLD_REPETITION:
                statusBar.setDrawStatus("Threefold repetition");
                break;
            case INSUFFICIENT_MATERIAL:
                statusBar.setDrawStatus("Insufficient material");
                break;
            case WHITE_RESIGNED:
                statusBar.setResignStatus("Black");
                break;
            case BLACK_RESIGNED:
                statusBar.setResignStatus("White");
                break;
            case WHITE_TIMEOUT:
                statusBar.setTimeoutStatus("Black");
                break;
            case BLACK_TIMEOUT:
                statusBar.setTimeoutStatus("White");
                break;
            case TIMEOUT_VS_INSUFFICIENT_MATERIAL:
                statusBar.setDrawStatus("Timeout vs lone king");
                break;
            default:
                updateStatusBar();
                break;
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
     * ゲーム終了の通知。終了ダイアログを表示する。
     *
     * @param winner 勝者の色。引き分けの場合は null
     */
    @Override
    public void onGameOver(Color winner) {
        // メッセージは通知時点の状態で確定させる（遅延実行の間に New Game 等で状態が変わっても影響しない）
        String message = winner != null ? winner + " wins!" : drawReasonMessage();
        // 時間切れは時計の監視（Timeline の KeyFrame、アニメーション処理中）から通知されるため、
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
