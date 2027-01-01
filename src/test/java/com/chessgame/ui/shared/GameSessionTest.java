package com.chessgame.ui.shared;

import com.chessgame.board.model.Position;
import com.chessgame.game.core.ChessGame;
import com.chessgame.model.Color;
import com.chessgame.move.model.Move;
import com.chessgame.ui.shared.dialog.GameModeSelection;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class GameSessionTest {

    /** 画面の代わりに、最後に指示されたボタン状態を記録する。 */
    private static final class FakeView implements GameSession.View {
        ChessGame bound;
        Boolean undoEnabled;
        Boolean resignEnabled;

        @Override
        public void bindGame(ChessGame game) {
            bound = game;
        }

        @Override
        public void refreshClock() {
        }

        @Override
        public void setUndoEnabled(boolean enabled) {
            undoEnabled = enabled;
        }

        @Override
        public void setResignEnabled(boolean enabled) {
            resignEnabled = enabled;
        }
    }

    private final FakeView view = new FakeView();
    private final FakeUiScheduler scheduler = new FakeUiScheduler();
    private final GameSession session =
        new GameSession(view, scheduler, ChessGame.createTwoPlayerGame("White", "Black"));

    /** 人間が黒を持つ難易度1の AI 対戦（AI が先手）。 */
    private static ChessGame aiFirstGame() {
        return GameModeSelection.resolve(1, 0, Color.BLACK).game();
    }

    /** AI の初手と人間の応手を済ませ、AI の2手目が予約された状態にする。 */
    private ChessGame startAndReachSecondAiTurn() {
        ChessGame game = aiFirstGame();
        session.start(game, true);
        scheduler.delayed.get(0).run();
        scheduler.background.get(0).run();
        Move reply = game.getAvailableMoves(Position.of("e7")).get(0);
        game.makeMove(reply.getFrom(), reply.getTo());
        return game;
    }

    @Test
    void schedulesAiTurnWhenAiPlaysWhite() {
        session.start(aiFirstGame(), true);

        assertThat(scheduler.delayed).singleElement()
            .satisfies(task -> assertThat(task.millis).isEqualTo(GameTimings.AI_MOVE_DELAY_MS));
    }

    @Test
    void disablesUndoWhileAiThinksAndEnablesItAfterTheMove() {
        ChessGame game = startAndReachSecondAiTurn();

        assertThat(view.undoEnabled).isFalse();
        scheduler.delayed.get(1).run();
        scheduler.background.get(1).run();

        assertThat(game.getMoveHistory().size()).isEqualTo(3);
        assertThat(view.undoEnabled).isTrue();
    }

    @Test
    void cancelsThinkingWhenTheGameIsReplaced() {
        ChessGame oldGame = aiFirstGame();
        session.start(oldGame, true);
        scheduler.delayed.get(0).run();

        session.start(ChessGame.createTwoPlayerGame("White", "Black"), false);
        scheduler.background.get(0).run();

        assertThat(scheduler.background.get(0).cancelled).isTrue();
        assertThat(oldGame.getMoveHistory().isEmpty()).isTrue();
    }

    @Test
    void restoresUndoWhenThinkingFails() {
        startAndReachSecondAiTurn();
        scheduler.failBackground = true;

        scheduler.delayed.get(1).run();
        scheduler.background.get(1).run();

        assertThat(view.undoEnabled).isTrue();
    }

    @Test
    void watchesClockUntilTheGameEnds() {
        ChessGame game = GameModeSelection.resolve(0, 1).game();
        session.start(game, false);
        assertThat(scheduler.repeating).singleElement()
            .satisfies(task -> assertThat(task.millis).isEqualTo(GameTimings.CLOCK_TICK_MS));

        game.resign(Color.WHITE);

        assertThat(scheduler.repeating.get(0).cancelled).isTrue();
    }

    @Test
    void undoDiscardsTheScheduledAiTurn() {
        ChessGame game = startAndReachSecondAiTurn();

        assertThat(session.undo()).isTrue();

        assertThat(scheduler.delayed.get(1).cancelled).isTrue();
        assertThat(game.getMoveHistory().size()).isEqualTo(1);
    }

    @Test
    void disablesUndoAndResignWhenAFinishedGameIsLoaded() {
        ChessGame finished = ChessGame.createTwoPlayerGame("White", "Black");
        finished.makeMove(Position.of("f2"), Position.of("f3"));
        finished.makeMove(Position.of("e7"), Position.of("e5"));
        finished.makeMove(Position.of("g2"), Position.of("g4"));
        finished.makeMove(Position.of("d8"), Position.of("h4"));

        session.load(finished);

        assertThat(view.bound).isSameAs(finished);
        assertThat(view.undoEnabled).isFalse();
        assertThat(view.resignEnabled).isFalse();
    }

    // 2手戻しの途中で一時的に AI の手番になるため、そこで予約した手番が残らないことを確かめる
    @Test
    void undoingTwoPliesLeavesNoAiTurnScheduled() {
        final ChessGame game = startAndReachSecondAiTurn();
        scheduler.delayed.get(1).run();
        scheduler.background.get(1).run();

        session.undo();

        assertThat(game.getMoveHistory().size()).isEqualTo(1);
        // 3件目以降は戻す途中で予約されたもの
        assertThat(scheduler.delayed.subList(2, scheduler.delayed.size()))
            .allSatisfy(task -> assertThat(task.cancelled).isTrue());
        assertThat(view.undoEnabled).isTrue();
    }
}
