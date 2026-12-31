package com.chessgame.notation.rules;

import com.chessgame.board.model.Board;
import com.chessgame.board.model.Position;
import com.chessgame.model.Color;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link FenCodec} の FEN エンコード・デコードを検証する。
 */
public class FenCodecTest {
    private static final String STARTPOS =
        "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1";

    @Test
    public void testEncodeStartingPosition() {
        Board board = new Board();
        String fen = FenCodec.encode(board, Color.WHITE, true, true, true, true, null, 0, 1);
        assertThat(fen).isEqualTo(STARTPOS);
    }

    @Test
    public void testParseStartingPosition() {
        FenCodec.ParsedFen parsed = FenCodec.parse(STARTPOS);

        assertThat(parsed.board().getPieceAt(Position.of("e1")).getType().getNotation()).isEqualTo('K');
        assertThat(parsed.board().getPieceAt(Position.of("e1")).getColor()).isEqualTo(Color.WHITE);
        assertThat(parsed.board().getPieceAt(Position.of("e8")).getColor()).isEqualTo(Color.BLACK);
        assertThat(parsed.sideToMove()).isEqualTo(Color.WHITE);
        assertThat(parsed.whiteKingside()).isTrue();
        assertThat(parsed.whiteQueenside()).isTrue();
        assertThat(parsed.blackKingside()).isTrue();
        assertThat(parsed.blackQueenside()).isTrue();
        assertThat(parsed.enPassant()).isNull();
        assertThat(parsed.halfmove()).isEqualTo(0);
        assertThat(parsed.fullmove()).isEqualTo(1);
    }

    @Test
    public void testParsePartialCastlingRights() {
        // 白のキングサイドと黒のクイーンサイドのみ権利あり
        FenCodec.ParsedFen parsed = FenCodec.parse(
            "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w Kq - 0 1");

        assertThat(parsed.whiteKingside()).isTrue();
        assertThat(parsed.whiteQueenside()).isFalse();
        assertThat(parsed.blackKingside()).isFalse();
        assertThat(parsed.blackQueenside()).isTrue();
    }

    @Test
    public void testEnPassantFieldRoundTrip() {
        String fen = "rnbqkbnr/ppp1pppp/8/3pP3/8/8/PPPP1PPP/RNBQKBNR w KQkq d6 0 3";
        FenCodec.ParsedFen parsed = FenCodec.parse(fen);

        assertThat(parsed.enPassant()).isEqualTo(Position.of("d6"));

        String reencoded = FenCodec.encode(parsed.board(), parsed.sideToMove(),
            parsed.whiteKingside(), parsed.whiteQueenside(),
            parsed.blackKingside(), parsed.blackQueenside(),
            parsed.enPassant(), parsed.halfmove(), parsed.fullmove());
        assertThat(reencoded).isEqualTo(fen);
    }

    @Test
    public void testEncodeParseRoundTripForMidGamePosition() {
        // Kiwipete（AiEngineParityTest 等で使われる代表的な中盤局面）
        String fen = "r3k2r/p1ppqpb1/bn2pnp1/3PN3/1p2P3/2N2Q1p/PPPBBPPP/R3K2R w KQkq - 0 1";
        FenCodec.ParsedFen parsed = FenCodec.parse(fen);

        String reencoded = FenCodec.encode(parsed.board(), parsed.sideToMove(),
            parsed.whiteKingside(), parsed.whiteQueenside(),
            parsed.blackKingside(), parsed.blackQueenside(),
            parsed.enPassant(), parsed.halfmove(), parsed.fullmove());

        assertThat(reencoded).isEqualTo(fen);
    }

    // ===================== 不正入力 =====================

    @Test
    public void testParseThrowsOnInvalidPieceCharacter() {
        // 'x' は駒種を表さない不正な文字
        String fen = "rnbqkbnx/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1";

        assertThatThrownBy(() -> FenCodec.parse(fen))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("不明な駒種表記");
    }

    @Test
    public void testParseThrowsWhenRankOverflowsBoardWidth() {
        // 1ランク目が空8マス+駒1つで9マス分になる
        String fen = "8p/8/8/8/8/8/8/8 w - - 0 1";

        assertThatThrownBy(() -> FenCodec.parse(fen))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("マス数が8ではありません");
    }

    @Test
    public void testParseThrowsWhenTooManyRanks() {
        // ランクが9個ある
        String fen = "8/8/8/8/8/8/8/8/P7 w - - 0 1";

        assertThatThrownBy(() -> FenCodec.parse(fen))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("ランク数が8ではありません");
    }

    // ===================== 境界値の往復変換 =====================

    @Test
    public void testEncodeParseRoundTripWithNoCastlingRightsAndEmptyRanks() {
        // キング2つのみ：キャスリング権なし・複数の完全に空のランクを含む
        String fen = "4k3/8/8/8/8/8/8/4K3 w - - 0 1";
        FenCodec.ParsedFen parsed = FenCodec.parse(fen);

        assertThat(parsed.whiteKingside()).isFalse();
        assertThat(parsed.whiteQueenside()).isFalse();
        assertThat(parsed.blackKingside()).isFalse();
        assertThat(parsed.blackQueenside()).isFalse();

        String reencoded = FenCodec.encode(parsed.board(), parsed.sideToMove(),
            parsed.whiteKingside(), parsed.whiteQueenside(),
            parsed.blackKingside(), parsed.blackQueenside(),
            parsed.enPassant(), parsed.halfmove(), parsed.fullmove());

        assertThat(reencoded).isEqualTo(fen);
    }

    @Test
    public void testParseAppliesDefaultsWhenTrailingFieldsAreOmitted() {
        // 手数フィールドを省いた4フィールドの FEN（外部ツールが出力することがある）
        FenCodec.ParsedFen parsed = FenCodec.parse("4k3/8/8/8/8/8/8/4K3 b KQkq -");

        assertThat(parsed.sideToMove()).isEqualTo(Color.BLACK);
        assertThat(parsed.halfmove()).isZero();
        assertThat(parsed.fullmove()).isEqualTo(1);
    }

    @Test
    public void testParseRejectsMalformedFenWithIllegalArgumentException() {
        // Issue #241: 妥当性検証が無く、呼び出し側に入力の問題と結びつかない例外
        // （ArrayIndexOutOfBounds / NumberFormatException など）が漏れていた。
        // どの不正入力も IllegalArgumentException に揃え、理由をメッセージに含める
        assertThatThrownBy(() -> FenCodec.parse(""))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("FEN");

        assertThatThrownBy(() -> FenCodec.parse("8/8/8/8/8/8/8 w - - 0 1")) // ランクが7つ
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("ランク数が8ではありません");

        assertThatThrownBy(() -> FenCodec.parse("8/8/8/8/8/8/8/8 w - - x 1")) // 半手数が数値でない
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("ハーフムーブクロックが数値ではありません");

        assertThatThrownBy(() -> FenCodec.parse("8/8/8/8/8/8/8/8 w - - 0 y")) // 手数が数値でない
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("フルムーブ番号が数値ではありません");
    }

    @Test
    public void testParseRejectsInvalidSideToMoveField() {
        // Issue #264: "w" 以外の任意の文字列が White として黙って受理されていた
        assertThatThrownBy(() -> FenCodec.parse("4k3/8/8/8/8/8/8/4K3 x - - 0 1"))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("手番");
    }

    @Test
    public void testEncodeParseRoundTripWithNonZeroHalfmoveClock() {
        String fen = "4k3/8/8/8/8/8/8/4K3 w - - 15 30";
        FenCodec.ParsedFen parsed = FenCodec.parse(fen);

        assertThat(parsed.halfmove()).isEqualTo(15);
        assertThat(parsed.fullmove()).isEqualTo(30);

        String reencoded = FenCodec.encode(parsed.board(), parsed.sideToMove(),
            parsed.whiteKingside(), parsed.whiteQueenside(),
            parsed.blackKingside(), parsed.blackQueenside(),
            parsed.enPassant(), parsed.halfmove(), parsed.fullmove());

        assertThat(reencoded).isEqualTo(fen);
    }

    /** キャスリング欄の誤りを「権利なし」として黙って受け付けない。 */
    @Test
    public void testParseRejectsInvalidCastlingField() {
        assertThatThrownBy(() -> FenCodec.parse("4k3/8/8/8/8/8/8/4K3 w XYZ - 0 1"))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("キャスリング");
        assertThatThrownBy(() -> FenCodec.parse("4k3/8/8/8/8/8/8/4K3 w qk - 0 1"))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("キャスリング");
        assertThatThrownBy(() -> FenCodec.parse("4k3/8/8/8/8/8/8/4K3 w KK - 0 1"))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("キャスリング");
    }

    /** ハーフムーブクロックに負の値は指定できない。 */
    @Test
    public void testParseRejectsNegativeHalfmoveClock() {
        assertThatThrownBy(() -> FenCodec.parse("4k3/8/8/8/8/8/8/4K3 w - - -1 1"))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("ハーフムーブ");
    }

    /** アンパッサンの対象マスは、白番なら6段目、黒番なら3段目に限る。 */
    @Test
    public void testParseRejectsEnPassantTargetOnWrongRank() {
        assertThatThrownBy(() -> FenCodec.parse("4k3/8/8/8/8/8/8/4K3 w - d5 0 1"))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("アンパッサン");
        assertThatThrownBy(() -> FenCodec.parse("4k3/8/8/8/8/8/8/4K3 w - d3 0 1"))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("アンパッサン");
        assertThatThrownBy(() -> FenCodec.parse("4k3/8/8/8/8/8/8/4K3 b - d6 0 1"))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("アンパッサン");
    }
}
