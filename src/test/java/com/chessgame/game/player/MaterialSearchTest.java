package com.chessgame.game.player;

import com.chessgame.board.model.Position;
import com.chessgame.game.core.ChessGame;
import com.chessgame.model.Color;
import com.chessgame.move.model.Move;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

class MaterialSearchTest {

    private static ChessGame fromFen(String fen) {
        return ChessGame.fromFen(fen, Player.human(Color.WHITE, "White"), Player.human(Color.BLACK, "Black"));
    }

    /** 時間が尽きていても、候補を空にせず返す。 */
    @Test
    void returnsRootMovesWhenNoTimeLeft() {
        ChessGame game = fromFen("4k3/8/4p3/3p4/8/8/8/3QK3 w - - 0 1");
        List<Move> moves = game.getAllAvailableMoves();

        assertThat(new MaterialSearch(0).bestMoves(game.getBoard(), Color.WHITE, moves)).isEqualTo(moves);
    }

    /** 探索内の盤面更新は、特殊な手でも対局の盤面更新と一致する。 */
    @ParameterizedTest
    @CsvSource({
        "r3k2r/8/8/8/8/8/8/R3K2R w KQkq - 0 1, e1, g1",
        "r3k2r/8/8/8/8/8/8/R3K2R w KQkq - 0 1, e1, c1",
        "4k3/8/8/3pP3/8/8/8/4K3 w - d6 0 1, e5, d6",
        "1r2k3/P7/8/8/8/8/8/4K3 w - - 0 1, a7, b8",
    })
    void playsSpecialMovesLikeTheGame(String fen, String from, String to) {
        ChessGame game = fromFen(fen);
        Move move = game.getAvailableMoves(Position.of(from)).stream()
            .filter(m -> m.getTo().equals(Position.of(to)))
            .findFirst().orElseThrow();
        String searched = MaterialSearch.play(game.getBoard(), move).toString();

        assertThat(game.makeMove(move)).isTrue();

        assertThat(searched).isEqualTo(game.getBoard().toString());
    }
}
