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

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link GameTimings} のユニットテスト。
 * Swing版・JavaFX版で同一値の定数が重複していたことを固定するための回帰テスト。
 */
class GameTimingsTest {

    @Test
    void testAiMoveDelayIsEightHundredMillis() {
        assertThat(GameTimings.AI_MOVE_DELAY_MS).isEqualTo(800);
    }

    @Test
    void testClockTickIsTwoHundredMillis() {
        assertThat(GameTimings.CLOCK_TICK_MS).isEqualTo(200);
    }

    /** Issue #339: 待ち時間は AI の持ち時間から引かれるため、時間管理のある対局では待たない。 */
    @Test
    void aiMoveDelayIsSkippedOnlyWithTimeControl() {
        assertThat(GameTimings.aiMoveDelayMs(true)).isZero();
        assertThat(GameTimings.aiMoveDelayMs(false)).isEqualTo(GameTimings.AI_MOVE_DELAY_MS);
    }
}
