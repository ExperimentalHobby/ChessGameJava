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

import com.chessgame.ui.shared.UiScheduler;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Supplier;
import javafx.animation.KeyFrame;
import javafx.animation.PauseTransition;
import javafx.animation.Timeline;
import javafx.application.Platform;
import javafx.util.Duration;

/** {@link UiScheduler} の JavaFX 実装。コールバックは JavaFX Application Thread で呼ばれる。 */
final class FxUiScheduler implements UiScheduler {

    @Override
    public UiScheduler.Task every(int millis, Runnable action) {
        Timeline timeline = new Timeline(new KeyFrame(Duration.millis(millis), e -> action.run()));
        timeline.setCycleCount(Timeline.INDEFINITE);
        timeline.play();
        return timeline::stop;
    }

    @Override
    public UiScheduler.Task after(int millis, Runnable action) {
        // 遅延0の PauseTransition は play() の中で実行されるため、取り消し口を返した後に回す
        if (millis <= 0) {
            AtomicBoolean cancelled = new AtomicBoolean();
            Platform.runLater(() -> {
                if (!cancelled.get()) {
                    action.run();
                }
            });
            return () -> cancelled.set(true);
        }
        PauseTransition delay = new PauseTransition(Duration.millis(millis));
        delay.setOnFinished(e -> action.run());
        delay.play();
        return delay::stop;
    }

    @Override
    public <T> UiScheduler.Task background(Supplier<T> work, Consumer<T> onSuccess, Runnable onFailure) {
        // 同名の UiScheduler.Task が優先されるため、完全修飾名で指定する
        javafx.concurrent.Task<T> task = new javafx.concurrent.Task<>() {
            @Override
            protected T call() {
                return work.get();
            }
        };
        // 処理が終わった後の cancel() は効かず succeeded が通知されるため、自前のフラグで打ち切る
        AtomicBoolean cancelled = new AtomicBoolean();
        task.setOnSucceeded(e -> {
            if (!cancelled.get()) {
                onSuccess.accept(task.getValue());
            }
        });
        task.setOnFailed(e -> {
            if (!cancelled.get()) {
                onFailure.run();
            }
        });
        Thread thread = new Thread(task, "ai-move-selector");
        thread.setDaemon(true);
        thread.start();
        return () -> {
            cancelled.set(true);
            task.cancel();
        };
    }
}
