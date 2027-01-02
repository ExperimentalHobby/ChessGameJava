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

import com.chessgame.ui.shared.UiScheduler;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Supplier;
import javax.swing.SwingWorker;
import javax.swing.Timer;

/** {@link UiScheduler} の Swing 実装。コールバックは EDT で呼ばれる。 */
final class SwingUiScheduler implements UiScheduler {

    @Override
    public Task every(int millis, Runnable action) {
        Timer timer = new Timer(millis, e -> action.run());
        timer.start();
        return timer::stop;
    }

    @Override
    public Task after(int millis, Runnable action) {
        Timer timer = new Timer(millis, e -> action.run());
        timer.setRepeats(false);
        timer.start();
        return timer::stop;
    }

    @Override
    public <T> Task background(Supplier<T> work, Consumer<T> onSuccess, Runnable onFailure) {
        AtomicBoolean cancelled = new AtomicBoolean();
        SwingWorker<T, Void> worker = new SwingWorker<>() {
            @Override
            protected T doInBackground() {
                return work.get();
            }

            @Override
            protected void done() {
                // SwingWorker はキャンセル後も done() を呼ぶ。また処理が終わった後の cancel() は
                // isCancelled() に反映されないため、自前のフラグで打ち切る
                if (cancelled.get()) {
                    return;
                }
                T result;
                try {
                    result = get();
                } catch (InterruptedException | ExecutionException e) {
                    onFailure.run();
                    return;
                }
                onSuccess.accept(result);
            }
        };
        worker.execute();
        return () -> {
            cancelled.set(true);
            worker.cancel(true);
        };
    }
}
