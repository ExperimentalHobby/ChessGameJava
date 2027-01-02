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

package com.chessgame.ui.shared;

import com.chessgame.game.core.ChessGame;
import com.chessgame.game.observer.GameObserver;
import com.chessgame.game.player.AIPlayer;
import com.chessgame.gamestate.model.GameState;
import com.chessgame.model.Color;
import com.chessgame.move.model.Move;

/**
 * 画面ツールキットに依存しない対局の進行役。AI の手番、時計の監視、Undo、対局の差し替え、
 * ボタンの有効・無効を受け持つ。Swing版・JavaFX版で同じ進行を重複して持つと挙動が食い違うため、
 * 画面は描画とイベントの配線だけを行う。すべてのメソッドは UI スレッドから呼ぶこと。
 */
public final class GameSession implements GameObserver {

    /** 画面側が実装する窓口。 */
    public interface View {
        /**
         * 表示する対局を差し替える。
         *
         * @param game 新しい対局
         */
        void bindGame(ChessGame game);

        /** 残り時間の表示を更新する。 */
        void refreshClock();

        /** AI の手を盤面に反映した直後に呼ばれる。 */
        default void aiMoveApplied() {
        }

        /**
         * Undo ボタンの有効・無効を切り替える。
         *
         * @param enabled 有効なら true
         */
        void setUndoEnabled(boolean enabled);

        /**
         * 投了ボタンの有効・無効を切り替える。
         *
         * @param enabled 有効なら true
         */
        void setResignEnabled(boolean enabled);
    }

    private final View view;
    private final UiScheduler scheduler;
    private ChessGame game;
    private boolean aiGame;
    /** 予約中または思考中の AI の手番。無ければ null。この間は Undo を塞ぐ。 */
    private UiScheduler.Task pendingAi;
    private UiScheduler.Task clock;

    /**
     * 起動直後の対局を受け持つ進行役を作る。
     *
     * @param view        操作対象の画面
     * @param scheduler   画面ツールキットの時間待ちとバックグラウンド実行
     * @param initialGame 起動直後に表示している2人対戦の対局
     */
    public GameSession(View view, UiScheduler scheduler, ChessGame initialGame) {
        this.view = view;
        this.scheduler = scheduler;
        this.game = initialGame;
        game.addObserver(this);
    }

    /**
     * 選択された対局へ差し替えて開始する。AI が先手なら AI の手番を予約する。
     *
     * @param newGame 開始する対局
     * @param aiGame  AI 対戦なら true
     */
    public void start(ChessGame newGame, boolean aiGame) {
        replaceGame(newGame, aiGame);
        game.startNewGame();
        view.refreshClock();
        startClockIfNeeded();
    }

    /**
     * 読み込んだ対局へ差し替える。保存形式に AI の情報が無いため、2人対戦として扱う。
     *
     * @param loadedGame 読み込んだ対局
     */
    public void load(ChessGame loadedGame) {
        replaceGame(loadedGame, false);
        updateButtons();
        view.refreshClock();
        startClockIfNeeded();
    }

    /**
     * 直前の手を取り消す。AI 対戦では人間の手番まで戻す。
     *
     * @return 取り消せた場合 true
     */
    public boolean undo() {
        if (game.getMoveHistory().isEmpty()) {
            return false;
        }
        cancelAiTurn();
        final boolean undone = GameUndo.undo(game, aiGame);
        // 2手戻す途中の通知で AI の手番が予約されるため、戻し終えた局面で決め直す
        cancelAiTurn();
        scheduleAiTurn();
        updateButtons();
        return undone;
    }

    // 旧対局の予約を残すと、差し替え後の画面に古い結果や時計が反映される
    private void replaceGame(ChessGame newGame, boolean newAiGame) {
        cancelAiTurn();
        stopClock();
        game.removeObserver(this);
        game = newGame;
        aiGame = newAiGame;
        view.bindGame(game);
        // 画面側の observer より後に登録し、表示の更新後にボタン状態を決める
        game.addObserver(this);
    }

    @Override
    public void onGameStateChanged(GameState.GameStatus newStatus) {
        updateButtons();
        scheduleAiTurn();
    }

    @Override
    public void onBoardChanged() {
    }

    @Override
    public void onMoveMade(Move move) {
    }

    @Override
    public void onCheckDetected(Color kingColor) {
    }

    @Override
    public void onGameOver(Color winner) {
        cancelAiTurn();
        stopClock();
    }

    private boolean isAiTurn() {
        return aiGame && !game.isGameOver() && game.getCurrentPlayer() instanceof AIPlayer;
    }

    private void scheduleAiTurn() {
        if (!isAiTurn()) {
            return;
        }
        pendingAi = scheduler.after(GameTimings.aiMoveDelayMs(game.hasTimeControl()), this::think);
        updateButtons();
    }

    // Python サブプロセスを待つ難易度4は数秒以上かかるため、UI スレッドの外で選ばせる
    private void think() {
        if (!isAiTurn()) {
            pendingAi = null;
            updateButtons();
            return;
        }
        ChessGame gameAtStart = game;
        AIPlayer ai = (AIPlayer) game.getCurrentPlayer();
        pendingAi = scheduler.background(() -> ai.selectMove(gameAtStart),
            move -> applyAiMove(gameAtStart, move), () -> applyAiMove(gameAtStart, null));
    }

    private void applyAiMove(ChessGame gameAtStart, Move move) {
        // makeMove の通知で次の状態が評価されるため、先に解除する
        pendingAi = null;
        if (AiMoveApplier.applyAiMoveIfStillValid(gameAtStart, game, move, false)) {
            view.aiMoveApplied();
        }
        updateButtons();
    }

    private void cancelAiTurn() {
        if (pendingAi != null) {
            pendingAi.cancel();
            pendingAi = null;
        }
    }

    // 残り時間の表示と時間切れの検出は、指し手が無くても進むのでポーリングする
    private void startClockIfNeeded() {
        if (!game.hasTimeControl()) {
            return;
        }
        clock = scheduler.every(GameTimings.CLOCK_TICK_MS, () -> {
            if (game.checkTimeout()) {
                stopClock();
            }
            view.refreshClock();
        });
    }

    private void stopClock() {
        if (clock != null) {
            clock.cancel();
            clock = null;
        }
    }

    private void updateButtons() {
        boolean active = !game.isGameOver();
        view.setUndoEnabled(active && pendingAi == null && !game.getMoveHistory().isEmpty());
        view.setResignEnabled(active);
    }
}
