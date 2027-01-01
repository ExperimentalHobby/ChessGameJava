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

import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * {@link GameSession} が必要とする時間待ちとバックグラウンド実行。UI ツールキットごとに実装する。
 * どのコールバックも UI スレッドで呼び、{@link Task#cancel()} した後は一切呼ばないこと。
 */
public interface UiScheduler {

    /** 予約した処理の取り消し口。 */
    interface Task {
        /** 処理を取り消す。完了済みなら何もしない。 */
        void cancel();
    }

    /**
     * 一定間隔で繰り返し実行する。
     *
     * @param millis 間隔（ミリ秒）
     * @param action 実行する処理
     * @return 取り消し口
     */
    Task every(int millis, Runnable action);

    /**
     * 指定時間後に一度だけ実行する。
     *
     * @param millis 遅延（ミリ秒）
     * @param action 実行する処理
     * @return 取り消し口
     */
    Task after(int millis, Runnable action);

    /**
     * 処理を UI スレッドの外で実行し、結果を UI スレッドで受け取る。
     *
     * @param <T>       結果の型
     * @param work      UI スレッドの外で実行する処理
     * @param onSuccess 成功時に結果を受け取る処理
     * @param onFailure {@code work} が例外を投げた場合の処理
     * @return 取り消し口
     */
    <T> Task background(Supplier<T> work, Consumer<T> onSuccess, Runnable onFailure);
}
