package com.chessgame.ui.shared;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** 予約した処理をテストから手動で実行する {@link UiScheduler}。 */
class FakeUiScheduler implements UiScheduler {

    /** 予約1件。 */
    static final class Scheduled implements Task {
        final int millis;
        private final Runnable action;
        boolean cancelled;

        Scheduled(int millis, Runnable action) {
            this.millis = millis;
            this.action = action;
        }

        @Override
        public void cancel() {
            cancelled = true;
        }

        void run() {
            if (!cancelled) {
                action.run();
            }
        }
    }

    final List<Scheduled> repeating = new ArrayList<>();
    final List<Scheduled> delayed = new ArrayList<>();
    final List<Scheduled> background = new ArrayList<>();
    boolean failBackground;

    @Override
    public Task every(int millis, Runnable action) {
        return add(repeating, new Scheduled(millis, action));
    }

    @Override
    public Task after(int millis, Runnable action) {
        return add(delayed, new Scheduled(millis, action));
    }

    @Override
    public <T> Task background(Supplier<T> work, Consumer<T> onSuccess, Runnable onFailure) {
        return add(background, new Scheduled(0, () -> {
            if (failBackground) {
                onFailure.run();
            } else {
                onSuccess.accept(work.get());
            }
        }));
    }

    private static Task add(List<Scheduled> list, Scheduled scheduled) {
        list.add(scheduled);
        return scheduled;
    }
}
