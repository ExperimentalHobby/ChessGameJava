package com.chessgame.ui.shared;

import com.chessgame.game.core.ChessGame;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link PgnLoader} のユニットテスト。Swing/JavaFX で共有する PGN 読み込みの例外処理方針を固定する。
 */
class PgnLoaderTest {

    @Test
    void loadsValidPgnAsHumanVsHumanGame() {
        PgnLoader.Result result = PgnLoader.load("1. e4 e5 2. Nf3 *");

        assertThat(result.isLoaded()).isTrue();
        assertThat(result.errorMessage()).isNull();
        assertThat(result.game().getMoveHistory().size()).isEqualTo(3);
        assertThat(result.game().getBlackPlayer().isAI()).isFalse();
    }

    @Test
    void restoresPlayerNamesFromTags() {
        PgnLoader.Result result = PgnLoader.load("[White \"Alice\"]\n[Black \"Bob\"]\n\n1. e4 *");

        assertThat(result.game().toPgn()).contains("[White \"Alice\"]").contains("[Black \"Bob\"]");
    }

    @Test
    void usesDefaultNamesWhenTagsAreMissingBlankOrUnknown() {
        for (String pgn : new String[] {
            "1. e4 *",
            "[White \"\"]\n[Black \" \"]\n\n1. e4 *",
            "[White \"?\"]\n[Black \"?\"]\n\n1. e4 *"}) {
            PgnLoader.Result result = PgnLoader.load(pgn);

            assertThat(result.game().toPgn()).contains("[White \"White\"]").contains("[Black \"Black\"]");
        }
    }

    @Test
    void keepsNamesWithQuotesAndBackslashesThroughRoundTrip() {
        String saved = ChessGame.createTwoPlayerGame("A \"Ace\" B", "C\\D").toPgn();

        String resaved = PgnLoader.load(saved).game().toPgn();

        assertThat(resaved).contains("[White \"A \\\"Ace\\\" B\"]").contains("[Black \"C\\\\D\"]");
    }

    @Test
    void ignoresTagLikeTextInsideMoveComments() {
        PgnLoader.Result result = PgnLoader.load(
            "1. e4 { [White \"Comment\"] [FEN \"4k3/8/8/8/8/8/8/4K3 w - - 0 1\"] } *");

        assertThat(result.isLoaded()).isTrue();
        assertThat(result.game().toPgn()).contains("[White \"White\"]").doesNotContain("[FEN ");
    }

    @Test
    void readsTagsAfterVeryLongLeadingBlankLinesAndComments() {
        String filler = " \n".repeat(50_000) + "{c}\n".repeat(50_000);

        PgnLoader.Result result = PgnLoader.load(filler + "[White \"Alice\"]\n\n1. e4 *");

        assertThat(result.game().toPgn()).contains("[White \"Alice\"]");
    }

    @Test
    void reportsInvalidPgnWithItsReason() {
        PgnLoader.Result result = PgnLoader.load("1. Qh8 *");

        assertThat(result.isLoaded()).isFalse();
        assertThat(result.errorMessage()).startsWith("不正なPGN形式です: ").contains("Qh8");
    }

    @Test
    void reportsUnexpectedRuntimeExceptionWithItsTypeInsteadOfCallingItInvalidPgn() {
        // Issue #240 の方針: 想定外の例外を「不正なPGN」に丸めず、型まで出して可視化する
        PgnLoader.Result result = PgnLoader.load(null);

        assertThat(result.isLoaded()).isFalse();
        assertThat(result.errorMessage()).contains("予期しないエラー").contains("NullPointerException");
    }
}
