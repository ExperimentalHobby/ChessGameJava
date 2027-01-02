package com.chessgame.swing.ui;

import com.chessgame.ui.shared.UiScheduler;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SwingUiSchedulerTest {

    private final SwingUiScheduler scheduler = new SwingUiScheduler();
    private final List<String> calls = new CopyOnWriteArrayList<>();
    private final CountDownLatch done = new CountDownLatch(1);

    @Test
    void deliversBackgroundResult() throws InterruptedException {
        scheduler.background(() -> "result", value -> {
            calls.add(value);
            done.countDown();
        }, () -> calls.add("failed"));

        assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(calls).containsExactly("result");
    }

    @Test
    void reportsBackgroundFailure() throws InterruptedException {
        scheduler.<String>background(() -> {
            throw new IllegalStateException("boom");
        }, calls::add, () -> {
            calls.add("failed");
            done.countDown();
        });

        assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(calls).containsExactly("failed");
    }

    @Test
    void runsDelayedActionOnce() throws InterruptedException {
        UiScheduler.Task task = scheduler.after(1, () -> {
            calls.add("after");
            done.countDown();
        });

        try {
            assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
            // 繰り返しタイマーなら、この間に2回目が呼ばれる
            Thread.sleep(200);
            SwingUtilities.invokeAndWait(() -> { });
        } catch (java.lang.reflect.InvocationTargetException e) {
            throw new IllegalStateException(e);
        } finally {
            task.cancel();
        }
        assertThat(calls).containsExactly("after");
    }

    // 処理は終わったが結果の受け取りがまだ EDT の待ち行列にある、という隙間でのキャンセル
    @Test
    void callsNothingWhenCancelledAfterTheWorkFinished() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            CountDownLatch finished = new CountDownLatch(1);
            UiScheduler.Task task = scheduler.background(() -> {
                finished.countDown();
                return "stale";
            }, calls::add, () -> calls.add("failed"));
            try {
                finished.await();
                Thread.sleep(200);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            task.cancel();
        });
        Thread.sleep(200);
        SwingUtilities.invokeAndWait(() -> { });

        assertThat(calls).isEmpty();
    }

    @Test
    void callsNothingAfterCancel() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        SwingUtilities.invokeAndWait(() -> {
            UiScheduler.Task task = scheduler.background(() -> {
                try {
                    release.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return "late";
            }, calls::add, () -> calls.add("failed"));
            task.cancel();
        });
        release.countDown();
        // done() は EDT のキューに積まれるため、少し待ってからキューを掃く
        Thread.sleep(200);
        SwingUtilities.invokeAndWait(() -> { });

        assertThat(calls).isEmpty();
    }
}
