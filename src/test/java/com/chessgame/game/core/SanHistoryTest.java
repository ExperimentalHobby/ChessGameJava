package com.chessgame.game.core;

import com.chessgame.model.Color;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link SanHistory} のユニットテスト。手数番号の付け方と、PGN の組み立てが前提とする末尾の空白を固定する。
 */
class SanHistoryTest {

    @Test
    void numbersOnlyWhiteMovesAndKeepsTrailingSpace() {
        SanHistory history = new SanHistory();
        history.add(1, Color.WHITE, "e4");
        history.add(1, Color.BLACK, "e5");

        assertThat(history.movetext()).isEqualTo("1. e4 e5 ");
    }
}
