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

package com.chessgame.swing.ui;

import com.chessgame.game.core.ChessGame;
import com.chessgame.game.observer.GameObserver;
import com.chessgame.model.Color;
import com.chessgame.gamestate.model.GameState;
import com.chessgame.move.model.Move;
import com.chessgame.swing.board.SwingChessBoardPanel;
import com.chessgame.swing.ui.dialog.GameModeDialog;
import com.chessgame.swing.ui.panel.StatusPanel;
import com.chessgame.swing.ui.panel.ControlPanel;
import com.chessgame.swing.ui.panel.MoveHistoryPanel;
import com.chessgame.swing.ui.panel.ClockPanel;
import com.chessgame.ui.shared.GameSession;
import com.chessgame.ui.shared.PgnLoader;
import com.chessgame.ui.shared.PgnPaths;
import com.chessgame.ui.shared.dialog.GameModeSelection;
import javax.swing.BorderFactory;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.BorderLayout;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;


/**
 * Swing 版チェスゲームのメインウィンドウ。
 * 盤面パネル・ステータス表示・コントロールパネルを組み合わせた UI を提供する。
 * Human vs Human および Human vs AI（難易度4段階）モードを切り替えられる。
 * {@link GameObserver} を実装してゲームイベントを UI に反映する。
 */
public final class SwingChessGameFrame extends JFrame implements GameObserver, GameSession.View {
    private ChessGame game;
    private final SwingChessBoardPanel boardPanel;
    private final StatusPanel statusPanel;
    private final ControlPanel controlPanel;
    private final MoveHistoryPanel moveHistoryPanel;
    private final ClockPanel clockPanel;
    private final GameSession session;

    /**
     * フレームを生成し、デフォルトの2人対戦ゲームを初期化する。
     * 起動時にゲームモード選択ダイアログを表示する。
     */
    public SwingChessGameFrame() {
        setTitle("Chess Game [Swing]");
        setDefaultCloseOperation(EXIT_ON_CLOSE);
        setResizable(false);

        // Create default game first so boardPanel has a valid reference
        this.game = ChessGame.createTwoPlayerGame("White", "Black");
        this.game.addObserver(this);
        this.boardPanel = new SwingChessBoardPanel(this.game);

        this.statusPanel = new StatusPanel(game);
        this.controlPanel = new ControlPanel();
        this.moveHistoryPanel = new MoveHistoryPanel(game);
        this.clockPanel = new ClockPanel(game);

        // Set up control panel callbacks
        controlPanel.setOnNewGame(this::showGameModeDialog);
        controlPanel.setOnUndo(this::undoMove);
        controlPanel.setOnResign(this::resign);
        controlPanel.setOnSavePgn(this::savePgn);
        controlPanel.setOnOpenPgn(this::openPgn);
        controlPanel.setOnCopyFen(this::copyFen);
        controlPanel.setOnQuit(() -> System.exit(0));

        JPanel mainPanel = new JPanel(new BorderLayout(10, 10));
        mainPanel.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));
        mainPanel.add(clockPanel, BorderLayout.NORTH);
        mainPanel.add(boardPanel, BorderLayout.CENTER);
        mainPanel.add(statusPanel, BorderLayout.SOUTH);
        mainPanel.add(controlPanel, BorderLayout.EAST);
        mainPanel.add(moveHistoryPanel, BorderLayout.WEST);

        setContentPane(mainPanel);
        this.session = new GameSession(this, new SwingUiScheduler(), game);
        game.startNewGame(); // pack() 前にステータスラベルを確定させてから preferred size を計算させる
        clockPanel.updateClocks();
        pack();
        setLocationRelativeTo(null);
        // フレームが可視になってからダイアログを表示する。
        // 不可視フレームからモーダルダイアログを開くと OS がフレームを強制リサイズするため、
        // invokeLater で setVisible(true) の後に実行されるよう遅延させる。
        SwingUtilities.invokeLater(this::showGameModeDialog);
    }


    /**
     * 直前の手を取り消す。
     */
    private void undoMove() {
        session.undo();
    }

    /**
     * 確認ダイアログを表示し、承認された場合に人間側のプレイヤーを投了させる。
     * Human vs AI では AI の手番中でも常に人間側を投了させる（2人対戦では現在の手番のまま）。
     */
    private void resign() {
        int result = JOptionPane.showConfirmDialog(this,
            "投了しますか？", "Resign", JOptionPane.YES_NO_OPTION);
        if (result == JOptionPane.YES_OPTION) {
            game.resign(game.getResigningColor());
        }
    }

    /**
     * ファイル選択ダイアログで指定したパスに、現在の対局をPGN形式で保存する。
     * 拡張子 ".pgn" が無ければ自動付与する。
     */
    private void savePgn() {
        JFileChooser chooser = new JFileChooser();
        chooser.setFileFilter(new FileNameExtensionFilter("PGN files (*.pgn)", "pgn"));
        if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) {
            return;
        }

        Path path = PgnPaths.resolvePgnPath(chooser.getSelectedFile().toPath());
        if (PgnPaths.needsOverwriteConfirmation(path) && JOptionPane.showConfirmDialog(this,
                path.getFileName() + " は既に存在します。上書きしますか？", "上書き確認",
                JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE) != JOptionPane.YES_OPTION) {
            return;
        }
        try {
            Files.writeString(path, game.toPgn());
        } catch (IOException e) {
            JOptionPane.showMessageDialog(this,
                "保存に失敗しました: " + e.getMessage(), "エラー", JOptionPane.ERROR_MESSAGE);
        }
    }

    /**
     * ファイル選択ダイアログで指定したPGNファイルを読み込んで対局を復元する。
     * PGNには難易度・AI情報が保存されていないため、読み込み後は常にHuman vs Humanとして
     * 扱う（元がAI対戦でもAIの自動着手を無効化する）。読み込み失敗時は現在の対局を
     * 変更しない。
     */
    private void openPgn() {
        JFileChooser chooser = new JFileChooser();
        chooser.setFileFilter(new FileNameExtensionFilter("PGN files (*.pgn)", "pgn"));
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) {
            return;
        }

        String pgn;
        try {
            pgn = Files.readString(chooser.getSelectedFile().toPath());
        } catch (IOException e) {
            JOptionPane.showMessageDialog(this,
                "読み込みに失敗しました: " + e.getMessage(), "エラー", JOptionPane.ERROR_MESSAGE);
            return;
        }

        PgnLoader.Result result = PgnLoader.load(pgn);
        if (!result.isLoaded()) {
            JOptionPane.showMessageDialog(this, result.errorMessage(), "エラー", JOptionPane.ERROR_MESSAGE);
            return;
        }

        session.load(result.game());
        statusPanel.updateStatus();
    }

    /**
     * 現在の局面のFEN文字列をシステムクリップボードにコピーする。
     */
    private void copyFen() {
        Toolkit.getDefaultToolkit().getSystemClipboard()
            .setContents(new StringSelection(game.toFen()), null);
        JOptionPane.showMessageDialog(this,
            "FENをクリップボードにコピーしました。", "Copy FEN", JOptionPane.INFORMATION_MESSAGE);
    }


    /**
     * 盤面変化の通知。盤面パネルと棋譜パネルを再描画する。
     */
    @Override
    public void onBoardChanged() {
        boardPanel.updateBoard();
        moveHistoryPanel.updateMoveHistory();
    }

    /**
     * 手確定の通知。盤面の更新は onBoardChanged が行うため空実装。
     */
    @Override
    public void onMoveMade(Move move) {}

    /**
     * ゲーム状態変化の通知。ステータスラベルを更新する。
     *
     * @param newStatus 新しい {@link GameState.GameStatus}
     */
    @Override
    public void onGameStateChanged(GameState.GameStatus newStatus) {
        statusPanel.updateStatus();
    }

    /**
     * 王手検出の通知。updateStatus 内で onGameStateChanged 経由の CHECK 処理に統合済みのため空実装。
     *
     * @param kingColor 王手されているキングの色
     */
    @Override
    public void onCheckDetected(Color kingColor) {}

    /**
     * ゲーム終了の通知。ダイアログを表示する。
     *
     * @param winner 勝者の色。引き分けの場合は null
     */
    @Override
    public void onGameOver(Color winner) {
        // ゲーム終了ダイアログは EDT 上で表示する
        SwingUtilities.invokeLater(() -> {
            String msg = (winner != null) ? winner + " の勝ち！" : drawReasonMessage();
            JOptionPane.showMessageDialog(this, msg, "ゲーム終了", JOptionPane.INFORMATION_MESSAGE);
        });
    }

    /**
     * winner が null（引き分け）の場合に、具体的な引き分け理由を含むメッセージを返す。
     */
    private String drawReasonMessage() {
        return switch (game.getGameStatus()) {
            case FIFTY_MOVE_RULE -> "引き分け（50手ルール）！";
            case THREEFOLD_REPETITION -> "引き分け（同一局面3回）！";
            case INSUFFICIENT_MATERIAL -> "引き分け（戦力不足）！";
            case TIMEOUT_VS_INSUFFICIENT_MATERIAL -> "引き分け（時間切れ・相手はキングのみ）！";
            default -> "引き分け（ステールメイト）！";
        };
    }

    /**
     * ゲームモード選択ダイアログ（Human vs Human / AI 難易度4段階）を表示し、選択結果に応じてゲームをセットアップする。
     * ダイアログを閉じた（キャンセル）場合は何もしない。時計・AI・observer の後始末は選択が確定してから行うため、
     * キャンセル時に進行中の対局へ影響しない。
     */
    private void showGameModeDialog() {
        GameModeDialog.showDialog(this).ifPresent(this::startSelectedGame);
    }

    /**
     * 選択されたゲームへ差し替えて開始する。
     *
     * @param selection ダイアログで選択された結果
     */
    private void startSelectedGame(GameModeSelection.Result selection) {
        session.start(selection.game(), selection.aiGame());
        statusPanel.updateStatus();
    }

    @Override
    public void bindGame(ChessGame newGame) {
        game.removeObserver(this);
        game = newGame;
        game.addObserver(this);
        boardPanel.setGame(game);
        statusPanel.setGame(game);
        moveHistoryPanel.setGame(game);
        clockPanel.setGame(game);
    }

    @Override
    public void refreshClock() {
        clockPanel.updateClocks();
    }

    @Override
    public void setUndoEnabled(boolean enabled) {
        controlPanel.setUndoEnabled(enabled);
    }

    @Override
    public void setResignEnabled(boolean enabled) {
        controlPanel.setResignEnabled(enabled);
    }

    /**
     * Swing版チェスゲームのエントリーポイント。
     *
     * @param args コマンドライン引数（未使用）
     */
    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            SwingChessGameFrame frame = new SwingChessGameFrame();
            frame.setVisible(true);
        });
    }
}
