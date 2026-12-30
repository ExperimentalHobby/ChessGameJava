package com.chessgame.game.core;

import com.chessgame.board.model.Position;
import com.chessgame.gamestate.model.GameState;
import com.chessgame.model.Color;
import com.chessgame.notation.rules.FenCodec;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link StartingPosition} のユニットテスト。開始局面の復元と FEN 局面の検証を固定する。
 */
class StartingPositionTest {

    @Test
    void withoutFenRestoresStandardPosition() {
        GameState state = new GameState();
        state.setCurrentPlayerColor(Color.BLACK);
        state.setHalfmoveClock(7);

        FenCodec.ParsedFen parsed = StartingPosition.applyTo(state, null);

        assertThat(parsed).isNull();
        assertThat(state.getCurrentPlayerColor()).isEqualTo(Color.WHITE);
        assertThat(state.getHalfmoveClock()).isZero();
        assertThat(state.getBoard().getPieceAt(Position.of("e2"))).isNotNull();
    }

    @Test
    void fenWithoutCastlingRightsMarksRooksAsMoved() {
        GameState state = new GameState();

        StartingPosition.applyTo(state, "r3k2r/8/8/8/8/8/8/R3K2R b Kq - 0 1");

        assertThat(state.getCurrentPlayerColor()).isEqualTo(Color.BLACK);
        assertThat(state.getBoard().getPieceAt(Position.of("h1")).getMoveCount()).isZero();
        assertThat(state.getBoard().getPieceAt(Position.of("a1")).getMoveCount()).isPositive();
        assertThat(state.getBoard().getPieceAt(Position.of("h8")).getMoveCount()).isPositive();
        assertThat(state.getBoard().getPieceAt(Position.of("a8")).getMoveCount()).isZero();
    }

    @Test
    void validateRejectsMissingKing() {
        FenCodec.ParsedFen parsed = FenCodec.parse("8/8/8/8/8/8/8/4K3 w - - 0 1");

        assertThatThrownBy(() -> StartingPosition.validate(parsed))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("キング");
    }

    @Test
    void validateRejectsCheckOnSideNotToMove() {
        FenCodec.ParsedFen parsed = FenCodec.parse("4k3/8/8/8/8/8/8/4R1K1 w - - 0 1");

        assertThatThrownBy(() -> StartingPosition.validate(parsed))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("王手");
    }
}
