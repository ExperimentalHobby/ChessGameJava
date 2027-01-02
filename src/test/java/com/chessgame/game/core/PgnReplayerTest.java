package com.chessgame.game.core;

import com.chessgame.gamestate.model.GameState;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link PgnReplayer} のユニットテスト。PGN の再生と結果の反映を固定する。
 */
class PgnReplayerTest {

    private static ChessGame newGame() {
        return ChessGame.createTwoPlayerGame("White", "Black");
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
