package com.chessgame.game.core;

import com.chessgame.board.model.Position;
import com.chessgame.gamestate.model.GameState;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link PgnReplayer} のユニットテスト。SAN の手順生成と PGN の再生を固定する。
 */
class PgnReplayerTest {

    private static ChessGame newGame() {
        return ChessGame.createTwoPlayerGame("White", "Black");
    }

    @Test
    void movetextNumbersMovesInSan() {
        ChessGame played = newGame();
        played.makeMove(Position.of("e2"), Position.of("e4"));
        played.makeMove(Position.of("e7"), Position.of("e5"));

        String movetext = PgnReplayer.movetext(newGame(), played.getMoveHistory().getAll());

        assertThat(movetext).isEqualTo("1. e4 e5 ");
    }

    @Test
    void replayRejectsUnresolvableMove() {
        assertThatThrownBy(() -> PgnReplayer.replay(newGame(), "1. e5"))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("e5");
    }

    @Test
    void replayContinuesAfterThreefoldRepetition() {
        ChessGame game = newGame();

        PgnReplayer.replay(game, "1. Nf3 Nf6 2. Ng1 Ng8 3. Nf3 Nf6 4. Ng1 Ng8 5. e4");

        assertThat(game.getMoveHistory().size()).isEqualTo(9);
    }

    @Test
    void winningResultIsRestoredAsResignation() {
        ChessGame game = newGame();

        PgnReplayer.applyResult(game, "1-0", null);

        assertThat(game.getGameStatus()).isEqualTo(GameState.GameStatus.BLACK_RESIGNED);
    }
}
