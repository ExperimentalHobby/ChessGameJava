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

package com.chessgame.game.core;

import com.chessgame.model.Color;
import com.chessgame.gamestate.model.GameState;
import com.chessgame.gamestate.model.TimeControl;
import com.chessgame.gamestate.model.TimeControlPreset;
import com.chessgame.board.model.Board;
import com.chessgame.board.model.Position;
import com.chessgame.move.model.Move;
import com.chessgame.piece.model.PieceType;
import com.chessgame.game.observer.GameObserver;
import com.chessgame.game.player.Player;
import com.chessgame.notation.rules.PgnCodec;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link ChessGame} の主要API（着手・履歴・持ち時間・状態通知等）を検証する。
 */
public class ChessGameTest {
    private ChessGame game;

    @BeforeEach
    public void setUp() {
        game = ChessGame.createTwoPlayerGame("White", "Black");
        game.startNewGame();
    }

    @Test
    public void testGameInitialization() {
        assertThat(game.getCurrentPlayer().getColor()).isEqualTo(Color.WHITE);
        assertThat(game.getGameStatus()).isEqualTo(GameState.GameStatus.IN_PROGRESS);
        assertThat(game.isGameOver()).isFalse();
    }

    @Test
    public void testGetAllAvailableMovesReturnsAllOwnLegalMoves() {
        // 初期局面の白は合法手20（ポーン2種×8 + ナイト2種×2）
        assertThat(game.getAllAvailableMoves()).hasSize(20);
    }

    // ===================== FEN =====================

    @Test
    public void testToFenOnFreshGame() {
        assertThat(game.toFen()).isEqualTo("rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1");
    }

    @Test
    public void testToFenAfterAMove() {
        assertThat(game.makeMove(Position.of("e2"), Position.of("e4"))).isTrue();
        assertThat(game.toFen()).isEqualTo("rnbqkbnr/pppppppp/8/8/4P3/8/PPPP1PPP/RNBQKBNR b KQkq e3 0 1");
    }

    @Test
    public void testFromFenToFenRoundTrip() {
        String fen = "r3k2r/p1ppqpb1/bn2pnp1/3PN3/1p2P3/2N2Q1p/PPPBBPPP/R3K2R w KQkq - 0 1";
        ChessGame loaded = ChessGame.fromFen(fen,
            Player.human(Color.WHITE, "W"), Player.human(Color.BLACK, "B"));

        assertThat(loaded.toFen()).isEqualTo(fen);
    }

    @Test
    public void testFromFenDoesNotOfferCastlingFromNonHomeRank() {
        // Issue #232: FEN 由来の駒は moveCount=0 のため、キングが原位置以外にいても
        // キャスリング手が合法手として UI に提示されてしまっていた
        ChessGame loaded = ChessGame.fromFen("k7/8/8/8/4K2R/8/8/8 w - - 0 1",
            Player.human(Color.WHITE, "W"), Player.human(Color.BLACK, "B"));

        assertThat(loaded.getAvailableMoves(Position.of("e4"))).noneMatch(Move::isCastling);
    }

    @Test
    public void testFromFenRespectsLimitedCastlingRights() {
        // 白のキングサイドのみ権利あり
        String fen = "r3k2r/8/8/8/8/8/8/R3K2R w K - 0 1";
        ChessGame loaded = ChessGame.fromFen(fen,
            Player.human(Color.WHITE, "W"), Player.human(Color.BLACK, "B"));

        assertThat(loaded.hasCastlingRight(Color.WHITE, true)).isTrue();
        assertThat(loaded.hasCastlingRight(Color.WHITE, false)).isFalse();
    }

    @Test
    public void testFromFenComputesCheckStatusImmediately() {
        // 黒ルークがe1のキングに王手をかけている局面。makeMove を呼ばずとも
        // 読み込み直後にCHECKであることが分かるはず
        String fen = "1k2r3/8/8/8/8/8/8/R3K2R w KQ - 0 1";
        ChessGame loaded = ChessGame.fromFen(fen,
            Player.human(Color.WHITE, "W"), Player.human(Color.BLACK, "B"));

        assertThat(loaded.getGameStatus()).isEqualTo(GameState.GameStatus.CHECK);
    }

    @Test
    public void testFromFenComputesCheckmateStatusImmediately() {
        // 白ルークによるバックランクメイト。黒番で読み込んだ直後にCHECKMATEであるはず
        String fen = "R5k1/5ppp/8/8/8/8/8/4K3 b - - 0 1";
        ChessGame loaded = ChessGame.fromFen(fen,
            Player.human(Color.WHITE, "W"), Player.human(Color.BLACK, "B"));

        assertThat(loaded.getGameStatus()).isEqualTo(GameState.GameStatus.CHECKMATE);
        assertThat(loaded.isGameOver()).isTrue();
    }

    @Test
    public void testFromFenRejectsPositionWhereSideNotToMoveIsInCheck() {
        // Issue #264: 手番でない黒キングが白ルークに王手されている（直前の手で自玉を
        // 王手に晒したことになり合法局面ではない）。受理するとキングを直接取れてしまう
        assertThatThrownBy(() -> ChessGame.fromFen("4k3/8/8/8/8/8/8/4R2K w - - 0 1",
                Player.human(Color.WHITE, "W"), Player.human(Color.BLACK, "B")))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("王手");
    }

    @Test
    public void testFromFenRejectsPositionWithoutExactlyOneKingPerSide() {
        Player w = Player.human(Color.WHITE, "W");
        Player b = Player.human(Color.BLACK, "B");

        assertThatThrownBy(() -> ChessGame.fromFen("8/8/8/8/8/8/8/4K3 w - - 0 1", w, b))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("キング");
        assertThatThrownBy(() -> ChessGame.fromFen("4k3/8/8/8/8/8/8/3KK3 w - - 0 1", w, b))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("キング");
    }

    @Test
    public void testFromFenAcceptsPositionWhereSideToMoveIsInCheck() {
        // 手番側が王手されている局面は合法（検証は「手番でない側」のみ対象）
        ChessGame fenGame = ChessGame.fromFen("4k3/8/8/8/8/8/8/4RK2 b - - 0 1",
            Player.human(Color.WHITE, "W"), Player.human(Color.BLACK, "B"));

        assertThat(fenGame.getGameStatus()).isEqualTo(GameState.GameStatus.CHECK);
    }

    @Test
    public void testFromFenThenMoveWorksNormally() {
        String fen = "r3k2r/p1ppqpb1/bn2pnp1/3PN3/1p2P3/2N2Q1p/PPPBBPPP/R3K2R w KQkq - 0 1";
        ChessGame loaded = ChessGame.fromFen(fen,
            Player.human(Color.WHITE, "W"), Player.human(Color.BLACK, "B"));

        assertThat(loaded.makeMove(Position.of("e1"), Position.of("g1"))).isTrue(); // キングサイドキャスリング
        assertThat(loaded.getCurrentPlayer().getColor()).isEqualTo(Color.BLACK);
    }

    // ===================== PGN =====================

    @Test
    public void testGetSanMovetextListsMovesInSanWithMoveNumbers() {
        // Issue #276: 棋譜パネルは座標記法(e2e4)ではなく SAN(e4)で手順を表示する
        assertThat(game.getSanMovetext()).isEmpty();

        assertThat(game.makeMove(Position.of("e2"), Position.of("e4"))).isTrue();
        assertThat(game.getSanMovetext()).isEqualTo("1. e4");
        assertThat(game.makeMove(Position.of("e7"), Position.of("e5"))).isTrue();
        assertThat(game.makeMove(Position.of("g1"), Position.of("f3"))).isTrue();

        assertThat(game.getSanMovetext()).isEqualTo("1. e4 e5 2. Nf3");
    }

    @Test
    public void testGetSanMovetextUsesEllipsisWhenBlackMovesFirst() {
        ChessGame fenGame = ChessGame.fromFen("rnbqkbnr/pppppppp/8/8/4P3/8/PPPP1PPP/RNBQKBNR b KQkq - 0 1",
            Player.human(Color.WHITE, "W"), Player.human(Color.BLACK, "B"));
        assertThat(fenGame.makeMove(Position.of("e7"), Position.of("e5"))).isTrue();

        assertThat(fenGame.getSanMovetext()).isEqualTo("1... e5");
    }

    @Test
    public void testGetSanMovetextShowsCaptureAndCheckSymbols() {
        for (String[] m : new String[][] {{"e2", "e4"}, {"d7", "d5"}, {"e4", "d5"}, {"d8", "d5"}}) {
            assertThat(game.makeMove(Position.of(m[0]), Position.of(m[1]))).isTrue();
        }

        assertThat(game.getSanMovetext()).isEqualTo("1. e4 d5 2. exd5 Qxd5");
    }

    @Test
    public void testToPgnContainsExpectedMovetext() {
        assertThat(game.makeMove(Position.of("e2"), Position.of("e4"))).isTrue();
        assertThat(game.makeMove(Position.of("e7"), Position.of("e5"))).isTrue();
        assertThat(game.makeMove(Position.of("g1"), Position.of("f3"))).isTrue();
        assertThat(game.makeMove(Position.of("b8"), Position.of("c6"))).isTrue();

        String pgn = game.toPgn();

        assertThat(pgn).contains("1. e4 e5 2. Nf3 Nc6");
        assertThat(pgn).contains("[White \"White\"]");
        assertThat(pgn).contains("[Black \"Black\"]");
        assertThat(pgn).contains("[Result \"*\"]");
    }

    @Test
    public void testToPgnResultTagForWhiteAndBlackTimeout() {
        long[] fakeNow = {1_000_000L};
        ChessGame whiteTimedOut = new ChessGame(
            Player.human(Color.WHITE, "W"), Player.human(Color.BLACK, "B"),
            new TimeControl(180_000L, 0L),
            () -> fakeNow[0]);
        fakeNow[0] += 200_000L;
        assertThat(whiteTimedOut.checkTimeout()).isTrue();
        assertThat(whiteTimedOut.toPgn()).contains("[Result \"0-1\"]");

        long[] fakeNow2 = {1_000_000L};
        ChessGame blackTimedOut = new ChessGame(
            Player.human(Color.WHITE, "W"), Player.human(Color.BLACK, "B"),
            new TimeControl(180_000L, 0L),
            () -> fakeNow2[0]);
        assertThat(blackTimedOut.makeMove(Position.of("e2"), Position.of("e4"))).isTrue();
        fakeNow2[0] += 200_000L;
        assertThat(blackTimedOut.checkTimeout()).isTrue();
        assertThat(blackTimedOut.toPgn()).contains("[Result \"1-0\"]");
    }

    @Test
    public void testFromPgnReproducesFinalPosition() {
        assertThat(game.makeMove(Position.of("e2"), Position.of("e4"))).isTrue();
        assertThat(game.makeMove(Position.of("e7"), Position.of("e5"))).isTrue();
        assertThat(game.makeMove(Position.of("g1"), Position.of("f3"))).isTrue();
        assertThat(game.makeMove(Position.of("b8"), Position.of("c6"))).isTrue();
        String pgn = game.toPgn();

        ChessGame reloaded = ChessGame.fromPgn(pgn,
            Player.human(Color.WHITE, "W2"), Player.human(Color.BLACK, "B2"));

        assertThat(reloaded.toFen()).isEqualTo(game.toFen());
    }

    @Test
    public void testFromFenToPgnToFenRoundTrip() {
        String fen = "r3k2r/p1ppqpb1/bn2pnp1/3PN3/1p2P3/2N2Q1p/PPPBBPPP/R3K2R w KQkq - 0 1";
        ChessGame loaded = ChessGame.fromFen(fen,
            Player.human(Color.WHITE, "W"), Player.human(Color.BLACK, "B"));
        assertThat(loaded.makeMove(Position.of("e1"), Position.of("g1"))).isTrue(); // O-O
        assertThat(loaded.makeMove(Position.of("e8"), Position.of("g8"))).isTrue(); // O-O

        String pgn = loaded.toPgn();
        ChessGame reloaded = ChessGame.fromPgn(pgn,
            Player.human(Color.WHITE, "W3"), Player.human(Color.BLACK, "B3"));

        assertThat(reloaded.toFen()).isEqualTo(loaded.toFen());
    }

    @Test
    public void testFromPgnSkipsComments() {
        String pgn = "1. e4 {good move} e5 2. Nf3 Nc6";

        ChessGame reloaded = ChessGame.fromPgn(pgn,
            Player.human(Color.WHITE, "W4"), Player.human(Color.BLACK, "B4"));

        assertThat(reloaded.toFen())
            .isEqualTo("r1bqkbnr/pppp1ppp/2n5/4p3/4P3/5N2/PPPP1PPP/RNBQKB1R w KQkq - 2 3");
    }

    @Test
    public void testFromPgnAcceptsEvaluationAnnotations() {
        // Issue #245: 外部ツールの PGN によく含まれる評価記号を剥がせず、
        // 「PGN内の手を解決できません」で読み込みに失敗していた
        String pgn = "1. e4! e5?! 2. Nf3!? Nc6??";

        ChessGame reloaded = ChessGame.fromPgn(pgn,
            Player.human(Color.WHITE, "W"), Player.human(Color.BLACK, "B"));

        assertThat(reloaded.toFen())
            .isEqualTo("r1bqkbnr/pppp1ppp/2n5/4p3/4P3/5N2/PPPP1PPP/RNBQKB1R w KQkq - 2 3");
    }

    @Test
    public void testFromPgnSkipsNag() {
        String pgn = "1. e4 $1 e5 2. Nf3 Nc6";

        ChessGame reloaded = ChessGame.fromPgn(pgn,
            Player.human(Color.WHITE, "W6"), Player.human(Color.BLACK, "B6"));

        assertThat(reloaded.toFen())
            .isEqualTo("r1bqkbnr/pppp1ppp/2n5/4p3/4P3/5N2/PPPP1PPP/RNBQKB1R w KQkq - 2 3");
    }

    @Test
    public void testFromPgnSkipsVariations() {
        String pgn = "1. e4 e5 (1... c5 2. Nf3 d6) 2. Nf3 Nc6";

        ChessGame reloaded = ChessGame.fromPgn(pgn,
            Player.human(Color.WHITE, "W5"), Player.human(Color.BLACK, "B5"));

        assertThat(reloaded.toFen())
            .isEqualTo("r1bqkbnr/pppp1ppp/2n5/4p3/4P3/5N2/PPPP1PPP/RNBQKB1R w KQkq - 2 3");
    }

    @Test
    public void testFromPgnSkipsCommentsVariationsAndNagTogether() {
        String pgn = "1. e4 $1 {good move} e5 (1... c5 2. Nf3 (2. Nc3 d6) d6) 2. Nf3 Nc6";

        ChessGame reloaded = ChessGame.fromPgn(pgn,
            Player.human(Color.WHITE, "W7"), Player.human(Color.BLACK, "B7"));

        assertThat(reloaded.toFen())
            .isEqualTo("r1bqkbnr/pppp1ppp/2n5/4p3/4P3/5N2/PPPP1PPP/RNBQKB1R w KQkq - 2 3");
    }

    // ===================== アンパッサン（既存バグ修正の回帰テスト） =====================

    @Test
    public void testEnPassantCaptureIsAvailableImmediatelyAfterTwoSquarePawnMove() {
        // 1. e4 a6 2. e5 d5 の直後、白は exd6（アンパッサン）が指せるはず
        assertThat(game.makeMove(Position.of("e2"), Position.of("e4"))).isTrue();
        assertThat(game.makeMove(Position.of("a7"), Position.of("a6"))).isTrue();
        assertThat(game.makeMove(Position.of("e4"), Position.of("e5"))).isTrue();
        assertThat(game.makeMove(Position.of("d7"), Position.of("d5"))).isTrue();

        assertThat(game.getEnPassantTarget()).isEqualTo(Position.of("d6"));
        assertThat(game.getAvailableMoves(Position.of("e5")))
            .anyMatch(m -> m.getTo().equals(Position.of("d6")) && m.isEnPassant());
    }

    @Test
    public void testEnPassantTargetExpiresAfterOneMove() {
        // アンパッサン対象は1手限り。直後にそれを使わず別の手を指したら消える
        assertThat(game.makeMove(Position.of("e2"), Position.of("e4"))).isTrue();
        assertThat(game.makeMove(Position.of("a7"), Position.of("a6"))).isTrue();
        assertThat(game.makeMove(Position.of("e4"), Position.of("e5"))).isTrue();
        assertThat(game.makeMove(Position.of("d7"), Position.of("d5"))).isTrue();
        assertThat(game.makeMove(Position.of("b1"), Position.of("c3"))).isTrue();

        assertThat(game.getEnPassantTarget()).isNull();
    }

    @Test
    public void testWhitePawnMove() {
        boolean moved = game.makeMove(Position.of("e2"), Position.of("e4"));
        assertThat(moved).isTrue();
        assertThat(game.getCurrentPlayer().getColor()).isEqualTo(Color.BLACK);
    }

    @Test
    public void testInvalidMove() {
        boolean moved = game.makeMove(Position.of("e4"), Position.of("e5"));
        assertThat(moved).isFalse();
        assertThat(game.getCurrentPlayer().getColor()).isEqualTo(Color.WHITE);
    }

    @Test
    public void testSimpleGame() {
        // 1. e4
        assertThat(game.makeMove(Position.of("e2"), Position.of("e4"))).isTrue();
        // 1... e5
        assertThat(game.makeMove(Position.of("e7"), Position.of("e5"))).isTrue();
        // 2. Nf3
        assertThat(game.makeMove(Position.of("g1"), Position.of("f3"))).isTrue();
        // 2... Nc6
        assertThat(game.makeMove(Position.of("b8"), Position.of("c6"))).isTrue();

        assertThat(game.getGameStatus()).isEqualTo(GameState.GameStatus.IN_PROGRESS);
        assertThat(game.isGameOver()).isFalse();
    }

    @Test
    public void testGetAvailableMovesDelegatesToMoveValidator() {
        // 駒種ごとの詳細な合法手生成ロジックはMoveValidatorTestで検証済み。
        // ここではMoveValidatorへの委譲が行われることのみを確認する
        var moves = game.getAvailableMoves(Position.of("e2"));

        assertThat(moves).isNotEmpty();
        assertThat(moves).allMatch(m -> m.getFrom().equals(Position.of("e2")));
    }

    @Test
    public void testPlayerSwitching() {
        assertThat(game.getCurrentPlayer().getColor()).isEqualTo(Color.WHITE);
        game.makeMove(Position.of("e2"), Position.of("e4"));
        assertThat(game.getCurrentPlayer().getColor()).isEqualTo(Color.BLACK);
        game.makeMove(Position.of("e7"), Position.of("e5"));
        assertThat(game.getCurrentPlayer().getColor()).isEqualTo(Color.WHITE);
    }

    @Test
    public void testGameObserver() {
        TestGameObserver observer = new TestGameObserver();
        game.addObserver(observer);

        game.makeMove(Position.of("e2"), Position.of("e4"));

        assertThat(observer.moveMadeCount).isEqualTo(1);
        assertThat(observer.boardChangedCount).isEqualTo(1);
    }

    @Test
    public void testPawnAutoPromotesToQueen() {
        // 昇格先を指定しない makeMove(from, to) はクイーンへ自動昇格する。
        // 連続した捕獲でポーンを a8 まで進めて昇格させる。
        assertThat(game.makeMove(Position.of("e2"), Position.of("e4"))).isTrue();
        assertThat(game.makeMove(Position.of("d7"), Position.of("d5"))).isTrue();
        assertThat(game.makeMove(Position.of("e4"), Position.of("d5"))).isTrue(); // exd5
        assertThat(game.makeMove(Position.of("c7"), Position.of("c6"))).isTrue();
        assertThat(game.makeMove(Position.of("d5"), Position.of("c6"))).isTrue(); // dxc6
        assertThat(game.makeMove(Position.of("a7"), Position.of("a6"))).isTrue();
        assertThat(game.makeMove(Position.of("c6"), Position.of("b7"))).isTrue(); // cxb7
        assertThat(game.makeMove(Position.of("a6"), Position.of("a5"))).isTrue();
        assertThat(game.makeMove(Position.of("b7"), Position.of("a8"))).isTrue(); // bxa8=Q

        var promoted = game.getBoard().getPieceAt(Position.of("a8"));
        assertThat(promoted).isNotNull();
        assertThat(promoted.getType()).isEqualTo(PieceType.QUEEN);
        assertThat(promoted.getColor()).isEqualTo(Color.WHITE);
    }

    @Test
    public void testPawnPromotesToSpecifiedPiece() {
        // 昇格先を明示した場合はその駒種に昇格する。
        assertThat(game.makeMove(Position.of("e2"), Position.of("e4"))).isTrue();
        assertThat(game.makeMove(Position.of("d7"), Position.of("d5"))).isTrue();
        assertThat(game.makeMove(Position.of("e4"), Position.of("d5"))).isTrue();
        assertThat(game.makeMove(Position.of("c7"), Position.of("c6"))).isTrue();
        assertThat(game.makeMove(Position.of("d5"), Position.of("c6"))).isTrue();
        assertThat(game.makeMove(Position.of("a7"), Position.of("a6"))).isTrue();
        assertThat(game.makeMove(Position.of("c6"), Position.of("b7"))).isTrue();
        assertThat(game.makeMove(Position.of("a6"), Position.of("a5"))).isTrue();
        assertThat(game.makeMove(Position.of("b7"), Position.of("a8"), PieceType.KNIGHT)).isTrue();

        var promoted = game.getBoard().getPieceAt(Position.of("a8"));
        assertThat(promoted).isNotNull();
        assertThat(promoted.getType()).isEqualTo(PieceType.KNIGHT);
    }

    @Test
    public void testMakeMoveRejectsInvalidPromotionPieceType() {
        // Issue #266: 昇格先に KING/PAWN を渡すと、エラーにならず QUEEN への昇格として成立していた
        ChessGame promoGame = ChessGame.fromFen("8/4P3/8/8/8/8/k7/4K3 w - - 0 1",
            Player.human(Color.WHITE, "W"), Player.human(Color.BLACK, "B"));

        assertThat(promoGame.makeMove(Position.of("e7"), Position.of("e8"), PieceType.KING)).isFalse();
        assertThat(promoGame.makeMove(Position.of("e7"), Position.of("e8"), PieceType.PAWN)).isFalse();

        assertThat(promoGame.getBoard().getPieceAt(Position.of("e7")).getType()).isEqualTo(PieceType.PAWN);
        assertThat(promoGame.getBoard().getPieceAt(Position.of("e8"))).isNull();
        assertThat(promoGame.getCurrentPlayer().getColor()).isEqualTo(Color.WHITE);
        assertThat(promoGame.getMoveHistory().isEmpty()).isTrue();
    }

    @Test
    public void testMakeMoveWithMoveObjectAppliesItsOwnPromotionChoice() {
        // makeMove(Move) は Move 自身が保持する昇格先をそのまま適用する（呼び出し側でクイーンに落ちないこと）。
        assertThat(game.makeMove(Position.of("e2"), Position.of("e4"))).isTrue();
        assertThat(game.makeMove(Position.of("d7"), Position.of("d5"))).isTrue();
        assertThat(game.makeMove(Position.of("e4"), Position.of("d5"))).isTrue();
        assertThat(game.makeMove(Position.of("c7"), Position.of("c6"))).isTrue();
        assertThat(game.makeMove(Position.of("d5"), Position.of("c6"))).isTrue();
        assertThat(game.makeMove(Position.of("a7"), Position.of("a6"))).isTrue();
        assertThat(game.makeMove(Position.of("c6"), Position.of("b7"))).isTrue();
        assertThat(game.makeMove(Position.of("a6"), Position.of("a5"))).isTrue();

        Move knightPromotion = game.getAvailableMoves(Position.of("b7")).stream()
            .filter(m -> m.getTo().equals(Position.of("a8")) && m.getPromotionPiece() == PieceType.KNIGHT)
            .findFirst()
            .orElseThrow();

        assertThat(game.makeMove(knightPromotion)).isTrue();

        var promoted = game.getBoard().getPieceAt(Position.of("a8"));
        assertThat(promoted).isNotNull();
        assertThat(promoted.getType()).isEqualTo(PieceType.KNIGHT);
    }

    @Test
    public void testUndoAfterBothPlayersMoved() {
        // White と Black が1手ずつ指した後 undo すると Black の番に戻る
        game.makeMove(Position.of("e2"), Position.of("e4"));
        game.makeMove(Position.of("e7"), Position.of("e5"));
        game.undo();
        assertThat(game.getCurrentPlayer().getColor()).isEqualTo(Color.BLACK);
    }

    @Test
    public void testUndoTwiceRestoresWhiteTurn() {
        // 2手進めて2回 undo すると White の番に戻る
        game.makeMove(Position.of("e2"), Position.of("e4"));
        game.makeMove(Position.of("e7"), Position.of("e5"));
        game.undo();
        game.undo();
        assertThat(game.getCurrentPlayer().getColor()).isEqualTo(Color.WHITE);
    }

    @Test
    public void testUndoAfterOnlyWhiteMoved() {
        // White だけが指した後 undo すると White の番に戻る
        game.makeMove(Position.of("e2"), Position.of("e4"));
        game.undo();
        assertThat(game.getCurrentPlayer().getColor()).isEqualTo(Color.WHITE);
        assertThat(game.getMoveHistory().isEmpty()).isTrue();
    }

    @Test
    public void testUndoReturnsFalseWhenHistoryIsEmpty() {
        // 対局開始直後（1手も指していない）に undo すると false が返り、状態も変化しない
        assertThat(game.undo()).isFalse();
        assertThat(game.getCurrentPlayer().getColor()).isEqualTo(Color.WHITE);
        assertThat(game.getMoveHistory().isEmpty()).isTrue();
    }

    @Test
    public void testUndoAfterFromFenRestoresOriginalFen() {
        // 黒番開始・キャスリング権制限あり・ハーフムーブクロック非ゼロの非標準局面
        String fen = "r3k2r/8/8/8/8/8/8/R3K2R b Kq - 3 5";
        ChessGame loaded = ChessGame.fromFen(fen,
            Player.human(Color.WHITE, "W"), Player.human(Color.BLACK, "B"));

        assertThat(loaded.makeMove(Position.of("a8"), Position.of("b8"))).isTrue();
        assertThat(loaded.undo()).isTrue();

        // undo は標準初期配置ではなく、fromFen で読み込んだ元の局面に戻るべき
        assertThat(loaded.toFen()).isEqualTo(fen);
    }

    @Test
    public void testUndoTwiceAfterFromFenRestoresBlackTurn() {
        // 黒番開始FENで2手指して2回 undo すると Black の番に戻る（White 直書きが直っていることの確認）
        String fen = "r3k2r/8/8/8/8/8/8/R3K2R b Kq - 3 5";
        ChessGame loaded = ChessGame.fromFen(fen,
            Player.human(Color.WHITE, "W"), Player.human(Color.BLACK, "B"));

        assertThat(loaded.makeMove(Position.of("a8"), Position.of("b8"))).isTrue();
        assertThat(loaded.makeMove(Position.of("a1"), Position.of("b1"))).isTrue();
        loaded.undo();
        loaded.undo();

        assertThat(loaded.getCurrentPlayer().getColor()).isEqualTo(Color.BLACK);
        assertThat(loaded.getMoveHistory().isEmpty()).isTrue();
        assertThat(loaded.toFen()).isEqualTo(fen);
    }

    @Test
    public void testResign() {
        assertThat(game.isGameOver()).isFalse();
        game.resign(Color.WHITE);
        assertThat(game.isGameOver()).isTrue();
        assertThat(game.getGameStatus()).isEqualTo(GameState.GameStatus.WHITE_RESIGNED);
    }

    // ===================== 投了する側の色の判定（Issue #70） =====================

    @Test
    public void testGetHumanColorReturnsWhiteWhenWhiteIsHumanAndBlackIsAi() {
        ChessGame aiGame = new ChessGame(
            Player.human(Color.WHITE, "You"), new Player(Color.BLACK, "AI", false));

        assertThat(aiGame.getHumanColor()).isEqualTo(Color.WHITE);
    }

    @Test
    public void testGetHumanColorReturnsBlackWhenBlackIsHumanAndWhiteIsAi() {
        ChessGame aiGame = new ChessGame(
            new Player(Color.WHITE, "AI", false), Player.human(Color.BLACK, "You"));

        assertThat(aiGame.getHumanColor()).isEqualTo(Color.BLACK);
    }

    @Test
    public void testGetHumanColorReturnsNullWhenBothPlayersAreHuman() {
        assertThat(game.getHumanColor()).isNull();
    }

    @Test
    public void testGetResigningColorReturnsHumanColorEvenDuringAiTurn() {
        // Issue #70: AI（黒）の手番中でも Resign は人間（白）を投了させるべき
        ChessGame aiGame = new ChessGame(
            Player.human(Color.WHITE, "You"), new Player(Color.BLACK, "AI", false));
        aiGame.startNewGame();
        assertThat(aiGame.makeMove(Position.of("e2"), Position.of("e4"))).isTrue(); // 手番をAI(黒)に渡す
        assertThat(aiGame.getCurrentPlayer().getColor()).isEqualTo(Color.BLACK);

        assertThat(aiGame.getResigningColor()).isEqualTo(Color.WHITE);
    }

    @Test
    public void testGetResigningColorReturnsCurrentPlayerColorInTwoPlayerGame() {
        // 2人対戦（両者human）では従来通り現在の手番側を投了させる
        assertThat(game.makeMove(Position.of("e2"), Position.of("e4"))).isTrue(); // 手番をBlackに渡す
        assertThat(game.getCurrentPlayer().getColor()).isEqualTo(Color.BLACK);

        assertThat(game.getResigningColor()).isEqualTo(Color.BLACK);
    }

    // ===================== 引き分けルール =====================

    @Test
    public void testHalfmoveClockResetsOnPawnMove() {
        assertThat(game.makeMove(Position.of("e2"), Position.of("e4"))).isTrue();
        assertThat(game.getHalfmoveClock()).isEqualTo(0);
    }

    @Test
    public void testHalfmoveClockResetsOnCapture() {
        assertThat(game.makeMove(Position.of("e2"), Position.of("e4"))).isTrue();
        assertThat(game.makeMove(Position.of("d7"), Position.of("d5"))).isTrue();
        assertThat(game.makeMove(Position.of("e4"), Position.of("d5"))).isTrue(); // exd5 (capture)
        assertThat(game.getHalfmoveClock()).isEqualTo(0);
    }

    @Test
    public void testHalfmoveClockIncrementsOnQuietMove() {
        assertThat(game.makeMove(Position.of("b1"), Position.of("c3"))).isTrue(); // ナイト移動（駒取り無し）
        assertThat(game.getHalfmoveClock()).isEqualTo(1);
        assertThat(game.makeMove(Position.of("b8"), Position.of("c6"))).isTrue();
        assertThat(game.getHalfmoveClock()).isEqualTo(2);
    }

    @Test
    public void testThreefoldRepetitionDraw() {
        // ナイトの往復を2往復（計8手）させて同一局面を3回出現させる
        for (int i = 0; i < 2; i++) {
            assertThat(game.makeMove(Position.of("b1"), Position.of("c3"))).isTrue();
            assertThat(game.makeMove(Position.of("b8"), Position.of("c6"))).isTrue();
            assertThat(game.makeMove(Position.of("c3"), Position.of("b1"))).isTrue();
            assertThat(game.makeMove(Position.of("c6"), Position.of("b8"))).isTrue();
        }
        assertThat(game.getGameStatus()).isEqualTo(GameState.GameStatus.THREEFOLD_REPETITION);
        assertThat(game.isGameOver()).isTrue();
    }

    @Test
    public void testThreefoldRepetitionIgnoresEnPassantTargetThatCannotBeCaptured() {
        // Issue #265: 1.e4 直後の黒にはアンパッサンを指せるポーンが居ないため、この局面の
        // アンパッサン対象 e3 は千日手判定では区別しない（FIDE 9.2.3）。
        // 区別してしまうと、ナイトを往復して同一局面に戻っても出現回数が1少なく数えられる
        String[][] moves = {{"e2", "e4"}, {"g8", "f6"}, {"g1", "f3"}, {"f6", "g8"}, {"f3", "g1"},
                            {"g8", "f6"}, {"g1", "f3"}, {"f6", "g8"}, {"f3", "g1"}};
        for (String[] move : moves) {
            assertThat(game.makeMove(Position.of(move[0]), Position.of(move[1]))).isTrue();
        }

        assertThat(game.getGameStatus()).isEqualTo(GameState.GameStatus.THREEFOLD_REPETITION);
    }

    @Test
    public void testThreefoldRepetitionStillDistinguishesCapturableEnPassantTarget() {
        // 対照: 黒ポーン d4 が居るので 1.e4 直後はアンパッサン(dxe3)が実際に可能であり、
        // その局面は「アンパッサン不可の同一配置」とは別の局面として数える。
        // 区別を誤って潰すと、後者が2回しか出ていないのに3回目と数えて千日手になってしまう
        ChessGame fenGame = ChessGame.fromFen("4k3/8/8/8/3p4/8/4P3/4K3 w - - 0 1",
            Player.human(Color.WHITE, "W"), Player.human(Color.BLACK, "B"));
        String[][] moves = {{"e2", "e4"}, {"e8", "d8"}, {"e1", "d1"}, {"d8", "e8"}, {"d1", "e1"},
                            {"e8", "d8"}, {"e1", "d1"}, {"d8", "e8"}, {"d1", "e1"}};
        for (String[] move : moves) {
            assertThat(fenGame.makeMove(Position.of(move[0]), Position.of(move[1]))).isTrue();
        }

        assertThat(fenGame.getGameStatus()).isEqualTo(GameState.GameStatus.IN_PROGRESS);
    }

    @Test
    public void testPgnRoundTripPreservesThreefoldRepetition() {
        // Issue #230: fromPgn() が開始局面を局面カウントに記録しておらず、千日手で終局した
        // 対局を自身が出力した PGN から読み直すと IN_PROGRESS に戻ってしまっていた
        for (int i = 0; i < 2; i++) {
            assertThat(game.makeMove(Position.of("b1"), Position.of("c3"))).isTrue();
            assertThat(game.makeMove(Position.of("b8"), Position.of("c6"))).isTrue();
            assertThat(game.makeMove(Position.of("c3"), Position.of("b1"))).isTrue();
            assertThat(game.makeMove(Position.of("c6"), Position.of("b8"))).isTrue();
        }
        assertThat(game.getGameStatus()).isEqualTo(GameState.GameStatus.THREEFOLD_REPETITION);

        ChessGame reloaded = ChessGame.fromPgn(game.toPgn(),
            Player.human(Color.WHITE, "W"), Player.human(Color.BLACK, "B"));

        assertThat(reloaded.getGameStatus()).isEqualTo(GameState.GameStatus.THREEFOLD_REPETITION);
        assertThat(reloaded.isGameOver()).isTrue();
    }

    @Test
    public void testConstructorRecordsStartingPositionExactlyOnce() {
        // 開始局面が二重計上されていれば、ナイトの往復1往復（初期局面2回目）で
        // 千日手が成立してしまう。1往復では成立せず2往復で成立することを確認する
        ChessGame freshGame = ChessGame.createTwoPlayerGame("White", "Black");

        assertThat(freshGame.makeMove(Position.of("b1"), Position.of("c3"))).isTrue();
        assertThat(freshGame.makeMove(Position.of("b8"), Position.of("c6"))).isTrue();
        assertThat(freshGame.makeMove(Position.of("c3"), Position.of("b1"))).isTrue();
        assertThat(freshGame.makeMove(Position.of("c6"), Position.of("b8"))).isTrue();

        assertThat(freshGame.getGameStatus()).isEqualTo(GameState.GameStatus.IN_PROGRESS);
    }

    @Test
    public void testFromFenDoesNotInheritStandardStartingPositionCount() {
        // fromFen() は標準初期配置で組んだゲームを作り直してから局面を差し替える。
        // コンストラクタが記録した標準初期配置ぶんを捨てていないと、標準初期配置と
        // 同じ FEN を読み込んだときに出現回数が2から始まり、1往復で千日手になってしまう
        ChessGame fenGame = ChessGame.fromFen("rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1",
            Player.human(Color.WHITE, "W"), Player.human(Color.BLACK, "B"));

        assertThat(fenGame.makeMove(Position.of("b1"), Position.of("c3"))).isTrue();
        assertThat(fenGame.makeMove(Position.of("b8"), Position.of("c6"))).isTrue();
        assertThat(fenGame.makeMove(Position.of("c3"), Position.of("b1"))).isTrue();
        assertThat(fenGame.makeMove(Position.of("c6"), Position.of("b8"))).isTrue();

        assertThat(fenGame.getGameStatus()).isEqualTo(GameState.GameStatus.IN_PROGRESS);
    }

    @Test
    public void testInsufficientMaterialDraw() {
        // 盤面を両キングのみに操作してから1手指し、computeGameState を走らせる
        Board board = game.getBoard();
        for (int row = 0; row < 8; row++) {
            for (int col = 0; col < 8; col++) {
                Position pos = Position.of(row, col);
                var piece = board.getPieceAt(pos);
                if (piece != null && piece.getType() != PieceType.KING) {
                    board.removePiece(pos);
                }
            }
        }

        assertThat(game.makeMove(Position.of("e1"), Position.of("e2"))).isTrue();
        assertThat(game.getGameStatus()).isEqualTo(GameState.GameStatus.INSUFFICIENT_MATERIAL);
        assertThat(game.isGameOver()).isTrue();
    }

    /** 指し手を待たず、読み込んだ時点で引き分けになることを確かめる。 */
    @Test
    public void testFromFenWithSameColorBishopsOnlyIsInsufficientMaterial() {
        ChessGame fenGame = ChessGame.fromFen("8/8/8/8/8/8/8/k1K1B1B1 w - - 0 1",
            Player.human(Color.WHITE, "White"), Player.human(Color.BLACK, "Black"));

        assertThat(fenGame.getGameStatus()).isEqualTo(GameState.GameStatus.INSUFFICIENT_MATERIAL);
    }

    @Test
    public void testNoMoveAllowedAfterDraw() {
        game.resign(Color.WHITE); // 任意の終局状態を作る（投了）
        assertThat(game.makeMove(Position.of("e7"), Position.of("e5"))).isFalse();
    }

    @Test
    public void testUndoRestoresHalfmoveClock() {
        assertThat(game.makeMove(Position.of("b1"), Position.of("c3"))).isTrue(); // clock=1
        assertThat(game.makeMove(Position.of("d7"), Position.of("d5"))).isTrue(); // clock=0（ポーン移動）
        assertThat(game.getHalfmoveClock()).isEqualTo(0);

        game.undo(); // d7d5 を取り消す -> clock は c3 の直後の状態（1）に戻るはず
        assertThat(game.getHalfmoveClock()).isEqualTo(1);
    }

    // ===================== 特殊手の実行結果・undo(結合テスト) =====================

    @Test
    public void testKingsideCastlingMovesKingAndRook() {
        assertThat(game.makeMove(Position.of("e2"), Position.of("e4"))).isTrue();
        assertThat(game.makeMove(Position.of("e7"), Position.of("e5"))).isTrue();
        assertThat(game.makeMove(Position.of("g1"), Position.of("f3"))).isTrue();
        assertThat(game.makeMove(Position.of("b8"), Position.of("c6"))).isTrue();
        assertThat(game.makeMove(Position.of("f1"), Position.of("c4"))).isTrue();
        assertThat(game.makeMove(Position.of("g8"), Position.of("f6"))).isTrue();

        assertThat(game.makeMove(Position.of("e1"), Position.of("g1"))).isTrue();

        assertThat(game.getBoard().getPieceAt(Position.of("g1")).getType()).isEqualTo(PieceType.KING);
        assertThat(game.getBoard().getPieceAt(Position.of("f1")).getType()).isEqualTo(PieceType.ROOK);
        assertThat(game.getBoard().getPieceAt(Position.of("e1"))).isNull();
        assertThat(game.getBoard().getPieceAt(Position.of("h1"))).isNull();
    }

    @Test
    public void testQueensideCastlingMovesKingAndRook() {
        assertThat(game.makeMove(Position.of("d2"), Position.of("d4"))).isTrue();
        assertThat(game.makeMove(Position.of("d7"), Position.of("d5"))).isTrue();
        assertThat(game.makeMove(Position.of("b1"), Position.of("c3"))).isTrue();
        assertThat(game.makeMove(Position.of("b8"), Position.of("c6"))).isTrue();
        assertThat(game.makeMove(Position.of("c1"), Position.of("f4"))).isTrue();
        assertThat(game.makeMove(Position.of("c8"), Position.of("f5"))).isTrue();
        assertThat(game.makeMove(Position.of("d1"), Position.of("d3"))).isTrue();
        assertThat(game.makeMove(Position.of("d8"), Position.of("d7"))).isTrue();

        assertThat(game.makeMove(Position.of("e1"), Position.of("c1"))).isTrue();

        assertThat(game.getBoard().getPieceAt(Position.of("c1")).getType()).isEqualTo(PieceType.KING);
        assertThat(game.getBoard().getPieceAt(Position.of("d1")).getType()).isEqualTo(PieceType.ROOK);
        assertThat(game.getBoard().getPieceAt(Position.of("e1"))).isNull();
        assertThat(game.getBoard().getPieceAt(Position.of("a1"))).isNull();
    }

    @Test
    public void testEnPassantCaptureRemovesCapturedPawn() {
        assertThat(game.makeMove(Position.of("e2"), Position.of("e4"))).isTrue();
        assertThat(game.makeMove(Position.of("a7"), Position.of("a6"))).isTrue();
        assertThat(game.makeMove(Position.of("e4"), Position.of("e5"))).isTrue();
        assertThat(game.makeMove(Position.of("d7"), Position.of("d5"))).isTrue(); // 2マス進み、e5にアンパッサン対象を提供

        assertThat(game.makeMove(Position.of("e5"), Position.of("d6"))).isTrue(); // exd6 en passant

        assertThat(game.getBoard().getPieceAt(Position.of("d6")).getType()).isEqualTo(PieceType.PAWN);
        assertThat(game.getBoard().getPieceAt(Position.of("d5"))).isNull(); // 取られた黒ポーンが除去されている
    }

    @Test
    public void testUndoAfterCastlingRestoresKingAndRookPosition() {
        assertThat(game.makeMove(Position.of("e2"), Position.of("e4"))).isTrue();
        assertThat(game.makeMove(Position.of("e7"), Position.of("e5"))).isTrue();
        assertThat(game.makeMove(Position.of("g1"), Position.of("f3"))).isTrue();
        assertThat(game.makeMove(Position.of("b8"), Position.of("c6"))).isTrue();
        assertThat(game.makeMove(Position.of("f1"), Position.of("c4"))).isTrue();
        assertThat(game.makeMove(Position.of("g8"), Position.of("f6"))).isTrue();
        assertThat(game.makeMove(Position.of("e1"), Position.of("g1"))).isTrue();

        game.undo(); // キャスリングを取り消す

        assertThat(game.getBoard().getPieceAt(Position.of("e1")).getType()).isEqualTo(PieceType.KING);
        assertThat(game.getBoard().getPieceAt(Position.of("h1")).getType()).isEqualTo(PieceType.ROOK);
        assertThat(game.getBoard().getPieceAt(Position.of("f1"))).isNull();
        assertThat(game.getBoard().getPieceAt(Position.of("g1"))).isNull();
        // moveCount も復元され、再度キャスリング権があること
        assertThat(game.hasCastlingRight(Color.WHITE, true)).isTrue();
    }

    @Test
    public void testUndoAfterEnPassantRestoresCapturedPawn() {
        assertThat(game.makeMove(Position.of("e2"), Position.of("e4"))).isTrue();
        assertThat(game.makeMove(Position.of("a7"), Position.of("a6"))).isTrue();
        assertThat(game.makeMove(Position.of("e4"), Position.of("e5"))).isTrue();
        assertThat(game.makeMove(Position.of("d7"), Position.of("d5"))).isTrue();
        assertThat(game.makeMove(Position.of("e5"), Position.of("d6"))).isTrue(); // exd6 en passant

        game.undo();

        var restoredPawn = game.getBoard().getPieceAt(Position.of("d5"));
        assertThat(restoredPawn).isNotNull();
        assertThat(restoredPawn.getType()).isEqualTo(PieceType.PAWN);
        assertThat(restoredPawn.getColor()).isEqualTo(Color.BLACK);
        assertThat(game.getBoard().getPieceAt(Position.of("e5")).getType()).isEqualTo(PieceType.PAWN); // 白ポーンもe5に戻る
        assertThat(game.getBoard().getPieceAt(Position.of("d6"))).isNull();
    }

    @Test
    public void testUndoAfterPromotionRestoresPawn() {
        assertThat(game.makeMove(Position.of("e2"), Position.of("e4"))).isTrue();
        assertThat(game.makeMove(Position.of("d7"), Position.of("d5"))).isTrue();
        assertThat(game.makeMove(Position.of("e4"), Position.of("d5"))).isTrue();
        assertThat(game.makeMove(Position.of("c7"), Position.of("c6"))).isTrue();
        assertThat(game.makeMove(Position.of("d5"), Position.of("c6"))).isTrue();
        assertThat(game.makeMove(Position.of("a7"), Position.of("a6"))).isTrue();
        assertThat(game.makeMove(Position.of("c6"), Position.of("b7"))).isTrue();
        assertThat(game.makeMove(Position.of("a6"), Position.of("a5"))).isTrue();
        assertThat(game.makeMove(Position.of("b7"), Position.of("a8"))).isTrue(); // bxa8=Q

        game.undo();

        var restoredPawn = game.getBoard().getPieceAt(Position.of("b7"));
        assertThat(restoredPawn).isNotNull();
        assertThat(restoredPawn.getType()).isEqualTo(PieceType.PAWN);
        assertThat(restoredPawn.getColor()).isEqualTo(Color.WHITE);
        assertThat(game.getBoard().getPieceAt(Position.of("a8")).getType()).isEqualTo(PieceType.ROOK); // 取られた黒ルークが復元
    }

    @Test
    public void testCastlingRejectedWhenPassingSquareIsAttacked() {
        // 黒の a6 ビショップが f1(キングの経由マス)を直接睨む局面を作る。
        // キング・ルークは未移動、f1/g1 は空、キング自身も王手されていないが、
        // 経由マス f1 が攻撃されているためキャスリングは不可のはず。
        assertThat(game.makeMove(Position.of("e2"), Position.of("e4"))).isTrue();
        assertThat(game.makeMove(Position.of("b7"), Position.of("b6"))).isTrue();
        assertThat(game.makeMove(Position.of("g2"), Position.of("g3"))).isTrue();
        assertThat(game.makeMove(Position.of("c8"), Position.of("a6"))).isTrue();
        assertThat(game.makeMove(Position.of("g1"), Position.of("f3"))).isTrue();
        assertThat(game.makeMove(Position.of("h7"), Position.of("h6"))).isTrue();
        assertThat(game.makeMove(Position.of("f1"), Position.of("g2"))).isTrue();
        assertThat(game.makeMove(Position.of("h6"), Position.of("h5"))).isTrue();

        assertThat(game.getAvailableMoves(Position.of("e1")))
            .noneMatch(m -> m.getTo().equals(Position.of("g1")));
        assertThat(game.makeMove(Position.of("e1"), Position.of("g1"))).isFalse();
    }

    // ===================== GameObserverコールバック(結合テスト) =====================

    @Test
    public void testOnMoveMadeNotifiesCastlingMove() {
        TestGameObserver observer = new TestGameObserver();
        game.addObserver(observer);

        assertThat(game.makeMove(Position.of("e2"), Position.of("e4"))).isTrue();
        assertThat(game.makeMove(Position.of("e7"), Position.of("e5"))).isTrue();
        assertThat(game.makeMove(Position.of("g1"), Position.of("f3"))).isTrue();
        assertThat(game.makeMove(Position.of("b8"), Position.of("c6"))).isTrue();
        assertThat(game.makeMove(Position.of("f1"), Position.of("c4"))).isTrue();
        assertThat(game.makeMove(Position.of("g8"), Position.of("f6"))).isTrue();

        assertThat(game.makeMove(Position.of("e1"), Position.of("g1"))).isTrue(); // キャスリング

        assertThat(observer.lastMove).isNotNull();
        assertThat(observer.lastMove.isCastling()).isTrue();
        assertThat(observer.lastMove.getFrom()).isEqualTo(Position.of("e1"));
        assertThat(observer.lastMove.getTo()).isEqualTo(Position.of("g1"));
    }

    @Test
    public void testOnMoveMadeNotifiesEnPassantMove() {
        TestGameObserver observer = new TestGameObserver();
        game.addObserver(observer);

        assertThat(game.makeMove(Position.of("e2"), Position.of("e4"))).isTrue();
        assertThat(game.makeMove(Position.of("a7"), Position.of("a6"))).isTrue();
        assertThat(game.makeMove(Position.of("e4"), Position.of("e5"))).isTrue();
        assertThat(game.makeMove(Position.of("d7"), Position.of("d5"))).isTrue();

        assertThat(game.makeMove(Position.of("e5"), Position.of("d6"))).isTrue(); // exd6 en passant

        assertThat(observer.lastMove).isNotNull();
        assertThat(observer.lastMove.isEnPassant()).isTrue();
        assertThat(observer.lastMove.getFrom()).isEqualTo(Position.of("e5"));
        assertThat(observer.lastMove.getTo()).isEqualTo(Position.of("d6"));
    }

    @Test
    public void testOnMoveMadeNotifiesPromotionMove() {
        TestGameObserver observer = new TestGameObserver();
        game.addObserver(observer);

        assertThat(game.makeMove(Position.of("e2"), Position.of("e4"))).isTrue();
        assertThat(game.makeMove(Position.of("d7"), Position.of("d5"))).isTrue();
        assertThat(game.makeMove(Position.of("e4"), Position.of("d5"))).isTrue();
        assertThat(game.makeMove(Position.of("c7"), Position.of("c6"))).isTrue();
        assertThat(game.makeMove(Position.of("d5"), Position.of("c6"))).isTrue();
        assertThat(game.makeMove(Position.of("a7"), Position.of("a6"))).isTrue();
        assertThat(game.makeMove(Position.of("c6"), Position.of("b7"))).isTrue();
        assertThat(game.makeMove(Position.of("a6"), Position.of("a5"))).isTrue();

        assertThat(game.makeMove(Position.of("b7"), Position.of("a8"), PieceType.KNIGHT)).isTrue(); // bxa8=N

        assertThat(observer.lastMove).isNotNull();
        assertThat(observer.lastMove.isPromotion()).isTrue();
        assertThat(observer.lastMove.getPromotionPiece()).isEqualTo(PieceType.KNIGHT);
        assertThat(observer.lastMove.getFrom()).isEqualTo(Position.of("b7"));
        assertThat(observer.lastMove.getTo()).isEqualTo(Position.of("a8"));
    }

    @Test
    public void testOnCheckDetectedCalledWithAttackedKingColor() {
        ChessGame fenGame = ChessGame.fromFen("3k4/8/8/8/8/8/4Q3/4K3 w - - 0 1",
            Player.human(Color.WHITE, "W"), Player.human(Color.BLACK, "B"));
        TestGameObserver observer = new TestGameObserver();
        fenGame.addObserver(observer);

        assertThat(fenGame.makeMove(Position.of("e2"), Position.of("e7"))).isTrue(); // Qe7+

        assertThat(fenGame.getGameStatus()).isEqualTo(GameState.GameStatus.CHECK);
        assertThat(observer.checkDetectedCount).isEqualTo(1);
        assertThat(observer.lastCheckedKingColor).isEqualTo(Color.BLACK);
        assertThat(observer.lastGameStatus).isEqualTo(GameState.GameStatus.CHECK);
    }

    @Test
    public void testOnGameOverCalledWithWinnerOnCheckmate() {
        TestGameObserver observer = new TestGameObserver();
        game.addObserver(observer);

        assertThat(game.makeMove(Position.of("f2"), Position.of("f3"))).isTrue();
        assertThat(game.makeMove(Position.of("e7"), Position.of("e5"))).isTrue();
        assertThat(game.makeMove(Position.of("g2"), Position.of("g4"))).isTrue();
        assertThat(game.makeMove(Position.of("d8"), Position.of("h4"))).isTrue(); // Qh4# フールズメイト

        assertThat(game.getGameStatus()).isEqualTo(GameState.GameStatus.CHECKMATE);
        assertThat(observer.gameOverCount).isEqualTo(1);
        assertThat(observer.lastGameOverWinner).isEqualTo(Color.BLACK);
    }

    @Test
    public void testOnGameOverCalledWithNullWinnerOnStalemate() {
        ChessGame fenGame = ChessGame.fromFen("7k/5K2/8/8/4Q3/8/8/8 w - - 0 1",
            Player.human(Color.WHITE, "W"), Player.human(Color.BLACK, "B"));
        TestGameObserver observer = new TestGameObserver();
        fenGame.addObserver(observer);

        assertThat(fenGame.makeMove(Position.of("e4"), Position.of("g6"))).isTrue(); // Qg6 ステールメイト

        assertThat(fenGame.getGameStatus()).isEqualTo(GameState.GameStatus.STALEMATE);
        assertThat(observer.gameOverCount).isEqualTo(1);
        assertThat(observer.lastGameOverWinner).isNull();
    }

    @Test
    public void testOnGameOverCalledWithOpponentColorOnResign() {
        TestGameObserver observer = new TestGameObserver();
        game.addObserver(observer);

        assertThat(game.resign(Color.WHITE)).isTrue();

        assertThat(observer.gameOverCount).isEqualTo(1);
        assertThat(observer.lastGameOverWinner).isEqualTo(Color.BLACK);
    }

    // ===================== 複合シナリオ(チェック・キャスリング・アンパッサン・昇格の結合テスト) =====================

    @Test
    public void testCastlingRejectedWhileInCheck() {
        // 黒ルークがe1のキングに王手をかけている。パスするマス自体は攻撃されていなくても
        // 王手中はキャスリングできない
        ChessGame fenGame = ChessGame.fromFen("1k2r3/8/8/8/8/8/8/R3K2R w KQ - 0 1",
            Player.human(Color.WHITE, "W"), Player.human(Color.BLACK, "B"));

        assertThat(fenGame.getGameStatus()).isEqualTo(GameState.GameStatus.CHECK);
        assertThat(fenGame.getAvailableMoves(Position.of("e1")))
            .noneMatch(m -> m.isCastling());
        assertThat(fenGame.makeMove(Position.of("e1"), Position.of("g1"))).isFalse();
    }

    @Test
    public void testEnPassantCaptureResolvesCheck() {
        // 黒ポーンd5がe4の白キングに王手をかけている。白はe5ポーンでのアンパッサン捕獲
        // (exd6 e.p.)により王手を解消できる
        ChessGame fenGame = ChessGame.fromFen("k7/8/8/3pP3/4K3/8/8/8 w - d6 0 1",
            Player.human(Color.WHITE, "W"), Player.human(Color.BLACK, "B"));

        assertThat(fenGame.getGameStatus()).isEqualTo(GameState.GameStatus.CHECK);

        assertThat(fenGame.makeMove(Position.of("e5"), Position.of("d6"))).isTrue();

        assertThat(fenGame.getGameStatus()).isEqualTo(GameState.GameStatus.IN_PROGRESS);
        assertThat(fenGame.getBoard().getPieceAt(Position.of("d5"))).isNull();
    }

    @Test
    public void testPromotionDeliversCheckmateAndNotifiesGameOver() {
        // 黒キングh8はg7/h7/f7の自駒に囲まれている。白ポーンb7がb8でクイーンに昇格すると
        // 8段目に遮る駒がなくバックランクメイトになる
        ChessGame fenGame = ChessGame.fromFen("7k/1P3ppp/8/8/8/8/8/4K3 w - - 0 1",
            Player.human(Color.WHITE, "W"), Player.human(Color.BLACK, "B"));
        TestGameObserver observer = new TestGameObserver();
        fenGame.addObserver(observer);

        assertThat(fenGame.makeMove(Position.of("b7"), Position.of("b8"))).isTrue(); // b8=Q

        assertThat(fenGame.getGameStatus()).isEqualTo(GameState.GameStatus.CHECKMATE);
        assertThat(fenGame.isGameOver()).isTrue();
        assertThat(observer.gameOverCount).isEqualTo(1);
        assertThat(observer.lastGameOverWinner).isEqualTo(Color.WHITE);
        assertThat(observer.lastMove.isPromotion()).isTrue();
    }

    // ===================== 持ち時間管理(Issue #34) =====================

    @Test
    public void testDefaultFactoryHasNoTimeControl() {
        assertThat(game.hasTimeControl()).isFalse();
    }

    @Test
    public void testTimeControlPresetGivesBothPlayersInitialRemainingTime() {
        ChessGame timedGame = ChessGame.createTwoPlayerGame("White", "Black", TimeControlPreset.BLITZ);

        assertThat(timedGame.hasTimeControl()).isTrue();
        assertRemainingMillisCloseTo(3 * 60_000L, timedGame.getRemainingMillis(Color.WHITE));
        assertRemainingMillisCloseTo(3 * 60_000L, timedGame.getRemainingMillis(Color.BLACK));
    }

    @Test
    public void testMakeMoveConsumesElapsedTimeFromMoverClock() {
        // increment=0のTimeControlを使い、加算(increment)の影響を受けずに消費のみを検証する
        long[] fakeNow = {1_000_000L};
        ChessGame timedGame = new ChessGame(
            Player.human(Color.WHITE, "W"), Player.human(Color.BLACK, "B"),
            new TimeControl(180_000L, 0L),
            () -> fakeNow[0]);

        fakeNow[0] += 5_000L; // 白が5秒思考してから着手

        assertThat(timedGame.makeMove(Position.of("e2"), Position.of("e4"))).isTrue();

        assertThat(timedGame.getRemainingMillis(Color.WHITE)).isEqualTo(180_000L - 5_000L);
        assertThat(timedGame.getRemainingMillis(Color.BLACK)).isEqualTo(180_000L);
    }

    @Test
    public void testMakeMoveAddsIncrementAfterSuccessfulMove() {
        long[] fakeNow = {1_000_000L};
        ChessGame timedGame = new ChessGame(
            Player.human(Color.WHITE, "W"), Player.human(Color.BLACK, "B"),
            TimeControlPreset.BLITZ.toTimeControl(), // 2秒加算
            () -> fakeNow[0]);

        fakeNow[0] += 5_000L;

        assertThat(timedGame.makeMove(Position.of("e2"), Position.of("e4"))).isTrue();

        assertThat(timedGame.getRemainingMillis(Color.WHITE)).isEqualTo(3 * 60_000L - 5_000L + 2_000L);
    }

    @Test
    public void testMoveRejectedAndWhiteTimeoutDeclaredWhenTimeExpired() {
        long[] fakeNow = {1_000_000L};
        ChessGame timedGame = new ChessGame(
            Player.human(Color.WHITE, "W"), Player.human(Color.BLACK, "B"),
            new TimeControl(180_000L, 0L),
            () -> fakeNow[0]);

        fakeNow[0] += 200_000L; // 残り時間(180秒)を超えて経過

        assertThat(timedGame.makeMove(Position.of("e2"), Position.of("e4"))).isFalse();
        assertThat(timedGame.getGameStatus()).isEqualTo(GameState.GameStatus.WHITE_TIMEOUT);
        assertThat(timedGame.isGameOver()).isTrue();
    }

    @Test
    public void testCheckTimeoutDeclaresTimeoutWithoutMakeMoveCall() {
        // makeMove を一度も呼ばなくても、UIのタイマーがcheckTimeout()をポーリングするだけで
        // 時間切れ（指し手を放置したまま思考時間を使い切るケース）を検出できることを確認する
        long[] fakeNow = {1_000_000L};
        ChessGame timedGame = new ChessGame(
            Player.human(Color.WHITE, "W"), Player.human(Color.BLACK, "B"),
            new TimeControl(180_000L, 0L),
            () -> fakeNow[0]);

        fakeNow[0] += 200_000L;

        assertThat(timedGame.checkTimeout()).isTrue();
        assertThat(timedGame.getGameStatus()).isEqualTo(GameState.GameStatus.WHITE_TIMEOUT);
    }

    /** FEN の局面から開始し、手番側が持ち時間を使い切った直後の対局を作る。 */
    private static ChessGame expiredGameFrom(String fen) {
        long[] fakeNow = {1_000_000L};
        ChessGame timedGame = ChessGame.fromFen(fen,
            Player.human(Color.WHITE, "W"), Player.human(Color.BLACK, "B"),
            new TimeControl(180_000L, 0L), () -> fakeNow[0]);
        fakeNow[0] += 200_000L;
        return timedGame;
    }

    @Test
    public void testTimeoutIsDrawWhenOpponentHasOnlyKing() {
        // 白番(Q+K)が時間切れ。黒はキングのみで白を詰ませられない
        ChessGame timedGame = expiredGameFrom("4k3/8/8/8/8/8/8/3QK3 w - - 0 1");

        assertThat(timedGame.checkTimeout()).isTrue();

        assertThat(timedGame.getGameStatus())
            .isEqualTo(GameState.GameStatus.TIMEOUT_VS_INSUFFICIENT_MATERIAL);
        assertThat(timedGame.isGameOver()).isTrue();
    }

    @Test
    public void testBlackTimeoutIsDrawWhenWhiteHasOnlyKing() {
        ChessGame timedGame = expiredGameFrom("3qk3/8/8/8/8/8/8/4K3 b - - 0 1");

        assertThat(timedGame.checkTimeout()).isTrue();

        assertThat(timedGame.getGameStatus())
            .isEqualTo(GameState.GameStatus.TIMEOUT_VS_INSUFFICIENT_MATERIAL);
        assertThat(timedGame.toPgn()).contains("[Result \"1/2-1/2\"]");
    }

    @Test
    public void testTimeoutStillLosesWhenOpponentHasAnyPiece() {
        // ナイト1枚でも協力すれば詰みがありうる(K+N 対 K+P)ため、負けのまま
        ChessGame timedGame = expiredGameFrom("4k1n1/8/8/8/8/8/4P3/4K3 w - - 0 1");

        assertThat(timedGame.checkTimeout()).isTrue();

        assertThat(timedGame.getGameStatus()).isEqualTo(GameState.GameStatus.WHITE_TIMEOUT);
    }

    @Test
    public void testTimeoutDrawSurvivesPgnRoundTrip() {
        ChessGame timedGame = expiredGameFrom("4k3/8/8/8/8/8/8/3QK3 w - - 0 1");
        assertThat(timedGame.checkTimeout()).isTrue();

        ChessGame loaded = ChessGame.fromPgn(timedGame.toPgn(),
            Player.human(Color.WHITE, "W"), Player.human(Color.BLACK, "B"));

        assertThat(loaded.getGameStatus())
            .isEqualTo(GameState.GameStatus.TIMEOUT_VS_INSUFFICIENT_MATERIAL);
        assertThat(loaded.toPgn()).contains("[Result \"1/2-1/2\"]");
    }

    @Test
    public void testDrawResultWithoutTimeForfeitTagStaysInProgress() {
        // 合意の引き分けなど、時間切れ以外の 1/2-1/2 は時間切れ扱いにしない
        String pgn = "[SetUp \"1\"]\n[FEN \"4k3/8/8/8/8/8/8/3QK3 w - - 0 1\"]\n"
            + "[Result \"1/2-1/2\"]\n\n1/2-1/2\n";

        ChessGame loaded = ChessGame.fromPgn(pgn,
            Player.human(Color.WHITE, "W"), Player.human(Color.BLACK, "B"));

        assertThat(loaded.getGameStatus()).isEqualTo(GameState.GameStatus.IN_PROGRESS);
    }

    @Test
    public void testTimeForfeitTagKeepsRepetitionDrawWhenOpponentHasMoreThanKing() {
        String pgn = "[Result \"1/2-1/2\"]\n[Termination \"time forfeit\"]\n\n"
            + "1. Nf3 Nf6 2. Ng1 Ng8 3. Nf3 Nf6 4. Ng1 Ng8 1/2-1/2\n";

        ChessGame loaded = ChessGame.fromPgn(pgn,
            Player.human(Color.WHITE, "W"), Player.human(Color.BLACK, "B"));

        assertThat(loaded.getGameStatus()).isEqualTo(GameState.GameStatus.THREEFOLD_REPETITION);
    }

    @Test
    public void testUndoRejectedAfterTimeoutDraw() {
        long[] fakeNow = {1_000_000L};
        ChessGame timedGame = ChessGame.fromFen("4k3/8/8/8/8/8/8/3QK3 w - - 0 1",
            Player.human(Color.WHITE, "W"), Player.human(Color.BLACK, "B"),
            new TimeControl(180_000L, 0L), () -> fakeNow[0]);
        assertThat(timedGame.makeMove(Position.of("d1"), Position.of("d2"))).isTrue();
        assertThat(timedGame.makeMove(Position.of("e8"), Position.of("f7"))).isTrue();
        fakeNow[0] += 200_000L;
        assertThat(timedGame.checkTimeout()).isTrue();

        assertThat(timedGame.undo()).isFalse();
        assertThat(timedGame.getGameStatus())
            .isEqualTo(GameState.GameStatus.TIMEOUT_VS_INSUFFICIENT_MATERIAL);
    }

    @Test
    public void testCheckTimeoutReturnsFalseWhenTimeRemainsOrUnlimited() {
        long[] fakeNow = {1_000_000L};
        ChessGame timedGame = new ChessGame(
            Player.human(Color.WHITE, "W"), Player.human(Color.BLACK, "B"),
            new TimeControl(180_000L, 0L),
            () -> fakeNow[0]);

        fakeNow[0] += 5_000L; // 残り時間はまだ十分ある
        assertThat(timedGame.checkTimeout()).isFalse();
        assertThat(timedGame.getGameStatus()).isEqualTo(GameState.GameStatus.IN_PROGRESS);

        // 時間管理無しの対局では、いくら経過しても常に false
        assertThat(game.checkTimeout()).isFalse();
    }

    @Test
    public void testUndoResetsTurnStartTimeToAvoidUnfairCharge() {
        // undo()は残り時間の巻き戻しまでは行わないが（既知の制限）、計測開始時刻だけは
        // リセットする。しないと、undo判断にかかった実時間が次の一手に不当に課金されてしまう
        long[] fakeNow = {0L};
        ChessGame timedGame = new ChessGame(
            Player.human(Color.WHITE, "W"), Player.human(Color.BLACK, "B"),
            new TimeControl(180_000L, 0L),
            () -> fakeNow[0]);

        fakeNow[0] += 5_000L;
        assertThat(timedGame.makeMove(Position.of("e2"), Position.of("e4"))).isTrue();

        fakeNow[0] += 50_000L; // undoするか迷っている間に実時間が経過する想定
        assertThat(timedGame.undo()).isTrue();

        fakeNow[0] += 3_000L;
        assertThat(timedGame.makeMove(Position.of("e2"), Position.of("e4"))).isTrue();

        // 最初の一手で消費した5秒は巻き戻らない（既知の制限）。undo判断中の50秒だけが
        // 課金されず、undo後に新たに消費した3秒のみが上乗せされることを確認する
        assertThat(timedGame.getRemainingMillis(Color.WHITE)).isEqualTo(180_000L - 5_000L - 3_000L);
    }

    @Test
    public void testToStringSummarisesStatusPlayerAndMoveCount() {
        assertThat(game.makeMove(Position.of("e2"), Position.of("e4"))).isTrue();

        assertThat(game.toString())
            .contains("status=IN_PROGRESS")
            .contains("currentPlayer=Black")
            .contains("moveCount=1");
    }

    @Test
    public void testResignIsRejectedWhenGameAlreadyOver() {
        assertThat(game.resign(Color.WHITE)).isTrue();

        assertThat(game.resign(Color.BLACK)).isFalse();
        assertThat(game.getGameStatus()).isEqualTo(GameState.GameStatus.WHITE_RESIGNED);
    }

    // ===================== オブザーバー通知順序（Issue #243） =====================

    @Test
    public void testNotificationOrderOnResignMatchesMakeMove() {
        TestGameObserver observer = new TestGameObserver();
        game.addObserver(observer);

        assertThat(game.resign(Color.WHITE)).isTrue();

        assertThat(observer.notificationOrder).containsExactly("STATE_CHANGED", "GAME_OVER");
    }

    @Test
    public void testNotificationOrderOnTimeoutMatchesMakeMove() {
        long[] fakeNow = {1_000_000L};
        ChessGame timedGame = new ChessGame(
            Player.human(Color.WHITE, "W"), Player.human(Color.BLACK, "B"),
            new TimeControl(180_000L, 0L),
            () -> fakeNow[0]);
        TestGameObserver observer = new TestGameObserver();
        timedGame.addObserver(observer);

        fakeNow[0] += 200_000L;
        assertThat(timedGame.checkTimeout()).isTrue();

        assertThat(observer.notificationOrder).containsExactly("STATE_CHANGED", "GAME_OVER");
    }

    @Test
    public void testNotificationOrderOnCheckmateIsStateChangedThenGameOver() {
        // makeMoveInternal() 側は元から onGameStateChanged → onGameOver の順であり、
        // resign()/checkTimeout() をこちらに揃えたことの回帰固定
        TestGameObserver observer = new TestGameObserver();
        game.addObserver(observer);

        // Fool's mate: 1.f3 e5 2.g4 Qh4#
        assertThat(game.makeMove(Position.of("f2"), Position.of("f3"))).isTrue();
        assertThat(game.makeMove(Position.of("e7"), Position.of("e5"))).isTrue();
        assertThat(game.makeMove(Position.of("g2"), Position.of("g4"))).isTrue();
        assertThat(game.makeMove(Position.of("d8"), Position.of("h4"))).isTrue();

        assertThat(game.getGameStatus()).isEqualTo(GameState.GameStatus.CHECKMATE);
        // 最後の手（詰みの手）における順序のみを見る
        List<String> lastTwo = observer.notificationOrder.subList(
            observer.notificationOrder.size() - 2, observer.notificationOrder.size());
        assertThat(lastTwo).containsExactly("STATE_CHANGED", "GAME_OVER");
    }

    @Test
    public void testGetAvailableMovesIsEmptyForEmptySquareAndOpponentPiece() {
        assertThat(game.getAvailableMoves(Position.of("e4"))).isEmpty();  // 空マス
        assertThat(game.getAvailableMoves(Position.of("e7"))).isEmpty();  // 相手の駒
    }

    @Test
    public void testToPgnUsesEllipsisNumberingWhenGameStartsWithBlackToMove() {
        ChessGame fenGame = ChessGame.fromFen("rnbqkbnr/pppppppp/8/8/4P3/8/PPPP1PPP/RNBQKBNR b KQkq - 0 1",
            Player.human(Color.WHITE, "W"), Player.human(Color.BLACK, "B"));
        assertThat(fenGame.makeMove(Position.of("e7"), Position.of("e5"))).isTrue();

        assertThat(fenGame.toPgn()).contains("1... e5");
    }

    @Test
    public void testFromPgnThrowsWhenMoveCannotBeResolved() {
        assertThatThrownBy(() -> ChessGame.fromPgn("1. Qh8 *",
                Player.human(Color.WHITE, "W"), Player.human(Color.BLACK, "B")))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("PGN内の手を解決できません");
    }

    @Test
    public void testFromPgnContinuesAfterThreefoldRepetitionWasReached() {
        // Issue #258: 千日手は本来「申告制」で、実戦の PGN は成立後も手が続く。
        // 自動成立扱いのまま再生すると、続きの手が makeMove() に拒否されて読み込めなかった
        ChessGame loaded = ChessGame.fromPgn("1. Nf3 Nf6 2. Ng1 Ng8 3. Nf3 Nf6 4. Ng1 Ng8 5. e4 e5 *",
            Player.human(Color.WHITE, "W"), Player.human(Color.BLACK, "B"));

        assertThat(loaded.getMoveHistory().size()).isEqualTo(10);
        assertThat(loaded.getGameStatus()).isEqualTo(GameState.GameStatus.IN_PROGRESS);
    }

    @Test
    public void testToPgnReplaysGameThatContinuedAfterThreefoldRepetition() {
        // 千日手成立後も続いた対局を toPgn() でリプレイするときも、同じ理由で拒否されてはいけない
        ChessGame loaded = ChessGame.fromPgn("1. Nf3 Nf6 2. Ng1 Ng8 3. Nf3 Nf6 4. Ng1 Ng8 5. e4 e5 *",
            Player.human(Color.WHITE, "W"), Player.human(Color.BLACK, "B"));

        assertThat(loaded.toPgn()).contains("5. e4 e5");
    }

    @Test
    public void testFromPgnContinuesAfterFiftyMoveRuleWasReached() {
        // 初期局面から Nf3 Nf6 Ng1 Ng8 を繰り返して50手(100半手)に達した後も手が続く場合
        StringBuilder pgn = new StringBuilder();
        int fullmove = 1;
        for (int i = 0; i < 25; i++) {
            pgn.append(fullmove++).append(". Nf3 Nf6 ").append(fullmove++).append(". Ng1 Ng8 ");
        }
        pgn.append(fullmove).append(". e4 e5 *");

        ChessGame loaded = ChessGame.fromPgn(pgn.toString(),
            Player.human(Color.WHITE, "W"), Player.human(Color.BLACK, "B"));

        assertThat(loaded.getMoveHistory().size()).isEqualTo(102);
        assertThat(loaded.getGameStatus()).isEqualTo(GameState.GameStatus.IN_PROGRESS);
    }

    @Test
    public void testFromPgnReportsReasonWhenMoveIsRejectedAfterGameOver() {
        // 戦力不足などで終局した後に手が続く PGN は読み込めないが、原因の分かるエラーにする
        String pgn = "[FEN \"4k3/8/8/8/8/8/8/4KB2 w - - 0 1\"]\n[SetUp \"1\"]\n\n1. Kd2 Kd7 *";

        assertThatThrownBy(() -> ChessGame.fromPgn(pgn,
                Player.human(Color.WHITE, "W"), Player.human(Color.BLACK, "B")))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("対局が終了しているため");
    }

    // ===================== FEN/PGN から開始した対局への持ち時間ルールの引き継ぎ（Issue #281） =====================

    @Test
    public void testFromFenCanCarryTimeControl() {
        ChessGame timed = ChessGame.fromFen("4k3/8/8/8/8/8/8/4K2R w K - 0 1",
            Player.human(Color.WHITE, "W"), Player.human(Color.BLACK, "B"),
            new TimeControl(180_000L, 2_000L));

        assertThat(timed.hasTimeControl()).isTrue();
        assertRemainingMillisCloseTo(180_000L, timed.getRemainingMillis(Color.WHITE));
        assertThat(timed.getRemainingMillis(Color.BLACK)).isEqualTo(180_000L);
    }

    @Test
    public void testFromFenWithoutTimeControlStaysUntimed() {
        ChessGame untimed = ChessGame.fromFen("4k3/8/8/8/8/8/8/4K2R w K - 0 1",
            Player.human(Color.WHITE, "W"), Player.human(Color.BLACK, "B"));

        assertThat(untimed.hasTimeControl()).isFalse();
    }

    @Test
    public void testFromPgnWithTimeControlStartsClocksFromFullTimeAfterReplay() {
        // 読み込み時の再生で各手に加算時間(2秒)が積まれて、残り時間が増えてはいけない。
        // 読み込み完了時点で両者とも持ち時間の初期値から始まる
        ChessGame loaded = ChessGame.fromPgn("1. e4 e5 2. Nf3 Nc6 *",
            Player.human(Color.WHITE, "W"), Player.human(Color.BLACK, "B"),
            new TimeControl(180_000L, 2_000L));

        assertThat(loaded.hasTimeControl()).isTrue();
        assertThat(loaded.getMoveHistory().size()).isEqualTo(4);
        assertRemainingMillisCloseTo(180_000L, loaded.getRemainingMillis(Color.WHITE));
        assertThat(loaded.getRemainingMillis(Color.BLACK)).isEqualTo(180_000L);
    }

    @Test
    public void testFromPgnWithoutTimeControlStaysUntimed() {
        ChessGame loaded = ChessGame.fromPgn("1. e4 e5 *",
            Player.human(Color.WHITE, "W"), Player.human(Color.BLACK, "B"));

        assertThat(loaded.hasTimeControl()).isFalse();
    }

    // ===================== 外部ツールの PGN 表記の許容（Issue #274） =====================

    @Test
    public void testFromPgnAcceptsZeroDigitCastlingNotation() {
        Player w = Player.human(Color.WHITE, "W");
        Player b = Player.human(Color.BLACK, "B");

        ChessGame kingside = ChessGame.fromPgn(
            "1. e4 e5 2. Nf3 Nc6 3. Bc4 Bc5 4. 0-0 *", w, b);
        ChessGame queenside = ChessGame.fromPgn(
            "[FEN \"r3k2r/8/8/8/8/8/8/R3K2R w KQkq - 0 1\"]\n[SetUp \"1\"]\n\n1. 0-0-0 *", w, b);

        assertThat(kingside.getBoard().getPieceAt(Position.of("g1"))).isNotNull();
        assertThat(kingside.getBoard().getPieceAt(Position.of("f1"))).isNotNull();
        assertThat(queenside.getBoard().getPieceAt(Position.of("c1"))).isNotNull();
        assertThat(queenside.getBoard().getPieceAt(Position.of("d1"))).isNotNull();
    }

    @Test
    public void testFromPgnAcceptsUnnecessaryDisambiguation() {
        Player w = Player.human(Color.WHITE, "W");
        Player b = Player.human(Color.BLACK, "B");

        // 初期局面で f3 へ行けるナイトは g1 だけ。ファイル/ランクを付けた冗長な曖昧回避も受け付ける
        ChessGame byFile = ChessGame.fromPgn("1. Ngf3 *", w, b);
        ChessGame byRank = ChessGame.fromPgn("1. N1f3 *", w, b);
        ChessGame bySquare = ChessGame.fromPgn("1. Ng1f3 *", w, b);

        for (ChessGame loaded : new ChessGame[] {byFile, byRank, bySquare}) {
            assertThat(loaded.getBoard().getPieceAt(Position.of("f3"))).isNotNull();
            assertThat(loaded.getBoard().getPieceAt(Position.of("g1"))).isNull();
        }
    }

    @Test
    public void testFromPgnRejectsDisambiguationThatDoesNotMatchTheMovingPiece() {
        // g1 のナイトに対して h 列のヒントは誤り。冗長な曖昧回避の許容が誤読につながってはいけない
        assertThatThrownBy(() -> ChessGame.fromPgn("1. Nhf3 *",
                Player.human(Color.WHITE, "W"), Player.human(Color.BLACK, "B")))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    public void testFromPgnStillRejectsAmbiguousMoveWithoutDisambiguation() {
        // d2 と g1 の両方のナイトが f3 へ行ける。曖昧回避が無い Nf3 はどちらとも決められない
        assertThatThrownBy(() -> ChessGame.fromPgn(
                "[FEN \"4k3/8/8/8/8/8/3N4/4K1N1 w - - 0 1\"]\n[SetUp \"1\"]\n\n1. Nf3 *",
                Player.human(Color.WHITE, "W"), Player.human(Color.BLACK, "B")))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    public void testFromPgnAcceptsPromotionWithoutEqualsSign() {
        Player w = Player.human(Color.WHITE, "W");
        Player b = Player.human(Color.BLACK, "B");

        ChessGame push = ChessGame.fromPgn(
            "[FEN \"8/4P3/8/8/8/8/k7/4K3 w - - 0 1\"]\n\n1. e8Q *", w, b);
        ChessGame capture = ChessGame.fromPgn(
            "[FEN \"3r4/4P3/8/8/8/8/k7/4K3 w - - 0 1\"]\n\n1. exd8N *", w, b);

        assertThat(push.getBoard().getPieceAt(Position.of("e8")).getType()).isEqualTo(PieceType.QUEEN);
        assertThat(capture.getBoard().getPieceAt(Position.of("d8")).getType()).isEqualTo(PieceType.KNIGHT);
    }

    @Test
    public void testToPgnWritesTodaysDateInDateTag() {
        String date = PgnCodec.extractTag(game.toPgn(), "Date");

        // Issue #275: Date が常に ????.??.?? 固定で、実際の日付が記録されていなかった
        assertThat(date).isEqualTo(java.time.LocalDate.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyy.MM.dd")));
    }

    @Test
    public void testToPgnWithQuoteInPlayerNameCanBeReloaded() {
        ChessGame quoted = ChessGame.createTwoPlayerGame("Al \"The Knight\"", "Bob");
        assertThat(quoted.makeMove(Position.of("e2"), Position.of("e4"))).isTrue();

        String pgn = quoted.toPgn();
        ChessGame reloaded = ChessGame.fromPgn(pgn, Player.human(Color.WHITE, "W"), Player.human(Color.BLACK, "B"));

        assertThat(PgnCodec.extractTag(pgn, "White")).isEqualTo("Al \"The Knight\"");
        assertThat(reloaded.getMoveHistory().size()).isEqualTo(1);
    }

    @Test
    public void testResignedGameRestoresResignedStatusThroughPgn() {
        // Issue #275: 投了で終わった棋譜を読み込んでも [Result] を捨てていて「進行中」に戻っていた
        assertThat(game.makeMove(Position.of("e2"), Position.of("e4"))).isTrue();
        assertThat(game.resign(Color.BLACK)).isTrue(); // 黒の投了 → 1-0

        ChessGame reloaded = ChessGame.fromPgn(game.toPgn(),
            Player.human(Color.WHITE, "W"), Player.human(Color.BLACK, "B"));

        assertThat(reloaded.getGameStatus()).isEqualTo(GameState.GameStatus.BLACK_RESIGNED);
        assertThat(reloaded.isGameOver()).isTrue();
        assertThat(reloaded.getMoveHistory().size()).isEqualTo(1);
    }

    @Test
    public void testFromPgnAppliesDecisiveResultFromTrailingTokenWhenGameIsStillRunning() {
        Player w = Player.human(Color.WHITE, "W");
        Player b = Player.human(Color.BLACK, "B");

        assertThat(ChessGame.fromPgn("1. e4 e5 0-1", w, b).getGameStatus())
            .isEqualTo(GameState.GameStatus.WHITE_RESIGNED);
        assertThat(ChessGame.fromPgn("1. e4 e5 1-0", w, b).getGameStatus())
            .isEqualTo(GameState.GameStatus.BLACK_RESIGNED);
    }

    @Test
    public void testFromPgnKeepsGameRunningForUnfinishedOrDrawResult() {
        Player w = Player.human(Color.WHITE, "W");
        Player b = Player.human(Color.BLACK, "B");

        assertThat(ChessGame.fromPgn("1. e4 e5 *", w, b).getGameStatus()).isEqualTo(GameState.GameStatus.IN_PROGRESS);
        assertThat(ChessGame.fromPgn("1. e4 e5", w, b).getGameStatus()).isEqualTo(GameState.GameStatus.IN_PROGRESS);
        // 合意引き分け(1/2-1/2)に相当する状態は無いため、対局は進行中のまま読み込む
        assertThat(ChessGame.fromPgn("1. e4 e5 1/2-1/2", w, b).getGameStatus())
            .isEqualTo(GameState.GameStatus.IN_PROGRESS);
    }

    @Test
    public void testFromPgnDoesNotOverrideCheckmateWithResultTag() {
        // フールズメイト（黒の勝ち）。結果が詰みで既に確定しているので投了扱いにはしない
        ChessGame mated = ChessGame.fromPgn("1. f3 e5 2. g4 Qh4# 0-1",
            Player.human(Color.WHITE, "W"), Player.human(Color.BLACK, "B"));

        assertThat(mated.getGameStatus()).isEqualTo(GameState.GameStatus.CHECKMATE);
    }

    @Test
    public void testUndoRejectedAfterResignation() {
        // Issue #244: 投了は指し手の履歴に残らないため、「直前の手を取り消す」操作で
        // 解除されるのは筋が通らない。undo() が終局状態を再計算して IN_PROGRESS に
        // 戻してしまうと、makeMove() 側の isGameOver() ガードも回り込めてしまう
        assertThat(game.makeMove(Position.of("e2"), Position.of("e4"))).isTrue();
        assertThat(game.resign(Color.WHITE)).isTrue();

        assertThat(game.undo()).isFalse();
        assertThat(game.getGameStatus()).isEqualTo(GameState.GameStatus.WHITE_RESIGNED);
        assertThat(game.getMoveHistory().size()).isEqualTo(1);
    }

    @Test
    public void testUndoRejectedAfterTimeout() {
        long[] fakeNow = {1_000_000L};
        ChessGame timedGame = new ChessGame(
            Player.human(Color.WHITE, "W"), Player.human(Color.BLACK, "B"),
            new TimeControl(180_000L, 0L),
            () -> fakeNow[0]);
        assertThat(timedGame.makeMove(Position.of("e2"), Position.of("e4"))).isTrue();

        fakeNow[0] += 200_000L; // 黒が持ち時間を使い切る
        assertThat(timedGame.checkTimeout()).isTrue();

        assertThat(timedGame.undo()).isFalse();
        assertThat(timedGame.getGameStatus()).isEqualTo(GameState.GameStatus.BLACK_TIMEOUT);
    }

    @Test
    public void testUndoStillAllowedAfterCheckmate() {
        // 案Bの境界: チェックメイト・引き分けからの「待った」は対局として自然なので許す。
        // Fool's mate（1.f3 e5 2.g4 Qh4#）で終局させてから戻せることを確認する
        assertThat(game.makeMove(Position.of("f2"), Position.of("f3"))).isTrue();
        assertThat(game.makeMove(Position.of("e7"), Position.of("e5"))).isTrue();
        assertThat(game.makeMove(Position.of("g2"), Position.of("g4"))).isTrue();
        assertThat(game.makeMove(Position.of("d8"), Position.of("h4"))).isTrue();
        assertThat(game.getGameStatus()).isEqualTo(GameState.GameStatus.CHECKMATE);

        assertThat(game.undo()).isTrue();
        assertThat(game.isGameOver()).isFalse();
        assertThat(game.getMoveHistory().size()).isEqualTo(3);
    }

    @Test
    public void testStartNewGameRestoresInitialClock() {
        // Issue #228: startNewGame() が持ち時間を初期値に戻さず、前局の消費・加算を
        // 引き継いだまま新規対局が始まっていた
        long[] fakeNow = {1_000_000L};
        ChessGame timedGame = new ChessGame(
            Player.human(Color.WHITE, "W"), Player.human(Color.BLACK, "B"),
            TimeControlPreset.BLITZ.toTimeControl(), // 3分 + 2秒加算
            () -> fakeNow[0]);

        fakeNow[0] += 5_000L;
        assertThat(timedGame.makeMove(Position.of("e2"), Position.of("e4"))).isTrue();
        fakeNow[0] += 7_000L; // 新規対局を始めるまでの実時間経過

        timedGame.startNewGame();

        assertThat(timedGame.getRemainingMillis(Color.WHITE)).isEqualTo(3 * 60_000L);
        assertThat(timedGame.getRemainingMillis(Color.BLACK)).isEqualTo(3 * 60_000L);
    }

    @Test
    public void testStartNewGameAfterLongIdleDoesNotTimeOutImmediately() {
        // Issue #228: 思考開始時刻を戻さないと、前局からの実経過時間がそのまま
        // 新規対局の初手に課金され、開始直後に時間切れ判定されてしまう
        long[] fakeNow = {1_000_000L};
        ChessGame timedGame = new ChessGame(
            Player.human(Color.WHITE, "W"), Player.human(Color.BLACK, "B"),
            new TimeControl(180_000L, 0L),
            () -> fakeNow[0]);

        fakeNow[0] += 200_000L; // 持ち時間(180秒)を超える実時間が経過（モード選択ダイアログ放置など）

        timedGame.startNewGame();

        assertThat(timedGame.checkTimeout()).isFalse();
        assertThat(timedGame.getGameStatus()).isEqualTo(GameState.GameStatus.IN_PROGRESS);
    }

    @Test
    public void testToPgnAfterStartNewGameOnFenGameUsesStandardStart() {
        // Issue #257: FEN 由来の対局で startNewGame() しても startingFen が残り、
        // toPgn() が実際の手履歴と食い違って IllegalStateException になっていた
        ChessGame fenGame = ChessGame.fromFen("4k3/8/8/8/8/8/8/4K2R w K - 0 1",
            Player.human(Color.WHITE, "W"), Player.human(Color.BLACK, "B"));
        fenGame.startNewGame();
        assertThat(fenGame.makeMove(Position.of("e2"), Position.of("e4"))).isTrue();

        String pgn = fenGame.toPgn();

        assertThat(pgn).contains("1. e4").doesNotContain("[FEN");
    }

    @Test
    public void testUndoAfterStartNewGameOnFenGameRestoresStandardStart() {
        // Issue #257: undo() のリプレイ起点が元の FEN のまま残り、標準初期配置に戻らなかった
        ChessGame fenGame = ChessGame.fromFen("4k3/8/8/8/8/8/8/4K2R w K - 0 1",
            Player.human(Color.WHITE, "W"), Player.human(Color.BLACK, "B"));
        fenGame.startNewGame();
        assertThat(fenGame.makeMove(Position.of("e2"), Position.of("e4"))).isTrue();

        assertThat(fenGame.undo()).isTrue();

        assertThat(fenGame.toFen()).isEqualTo("rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1");
    }

    /**
     * {@link ChessGame#getRemainingMillis(Color)} は現在の手番であれば実経過時間を
     * 差し引くライブ値を返すため、生成直後でも実行環境の遅延次第で初期値と
     * 完全一致しないことがある。初期値を超えないこと・誤差が1秒以内であることを検証する。
     */
    private static void assertRemainingMillisCloseTo(long expectedMillis, long actualMillis) {
        assertThat(actualMillis).isLessThanOrEqualTo(expectedMillis);
        assertThat(expectedMillis - actualMillis).isLessThanOrEqualTo(1000);
    }

    // Test observer implementation
    private static class TestGameObserver implements GameObserver {
        int moveMadeCount = 0;
        int boardChangedCount = 0;
        int checkDetectedCount = 0;
        Color lastCheckedKingColor = null;
        int gameOverCount = 0;
        Color lastGameOverWinner = null;
        Move lastMove = null;
        GameState.GameStatus lastGameStatus = null;
        // 通知順序の検証用（Issue #243）。"STATE_CHANGED" / "GAME_OVER" を呼ばれた順に記録する
        final List<String> notificationOrder = new ArrayList<>();

        @Override
        public void onBoardChanged() {
            boardChangedCount++;
        }

        @Override
        public void onMoveMade(Move move) {
            moveMadeCount++;
            lastMove = move;
        }

        @Override
        public void onGameStateChanged(GameState.GameStatus newStatus) {
            lastGameStatus = newStatus;
            notificationOrder.add("STATE_CHANGED");
        }

        @Override
        public void onCheckDetected(Color kingColor) {
            checkDetectedCount++;
            lastCheckedKingColor = kingColor;
        }

        @Override
        public void onGameOver(Color winner) {
            gameOverCount++;
            lastGameOverWinner = winner;
            notificationOrder.add("GAME_OVER");
        }
    }

    /** 外部ツールが出力するフルムーブ番号 0 は 1 と読み替え、棋譜が「0.」で始まらないようにする。 */
    @Test
    public void testFromFenTreatsFullmoveZeroAsOne() {
        ChessGame game = ChessGame.fromFen("4k3/8/8/8/8/8/4P3/4K3 w - - 0 0",
            Player.human(Color.WHITE, "W"), Player.human(Color.BLACK, "B"));
        game.makeMove(Position.of("e2"), Position.of("e4"));

        assertThat(game.getSanMovetext()).isEqualTo("1. e4");
    }

    /** 2マス進んだ直後の形でなければ、アンパッサンの対象マスを受け付けない。 */
    @Test
    public void testFromFenRejectsEnPassantTargetWithoutDoubleSteppedPawn() {
        assertThatThrownBy(() -> ChessGame.fromFen("4k3/8/8/8/8/8/8/4K3 w - d6 0 1",
                Player.human(Color.WHITE, "W"), Player.human(Color.BLACK, "B")))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("アンパッサン");
        assertThatThrownBy(() -> ChessGame.fromFen("4k3/8/8/3P4/8/8/8/4K3 w - d6 0 1",
                Player.human(Color.WHITE, "W"), Player.human(Color.BLACK, "B")))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("アンパッサン");
        assertThatThrownBy(() -> ChessGame.fromFen("4k3/8/3n4/3p4/8/8/8/4K3 w - d6 0 1",
                Player.human(Color.WHITE, "W"), Player.human(Color.BLACK, "B")))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("アンパッサン");
        assertThatThrownBy(() -> ChessGame.fromFen("4k3/3p4/8/3p4/8/8/8/4K3 w - d6 0 1",
                Player.human(Color.WHITE, "W"), Player.human(Color.BLACK, "B")))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("アンパッサン");
        assertThatThrownBy(() -> ChessGame.fromFen("4k3/8/8/8/8/8/8/4K3 b - e3 0 1",
                Player.human(Color.WHITE, "W"), Player.human(Color.BLACK, "B")))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("アンパッサン");
    }

    /** 1段目と8段目のポーンは実戦で起こり得ないため受け付けない。 */
    @Test
    public void testFromFenRejectsPawnOnBackRank() {
        assertThatThrownBy(() -> ChessGame.fromFen("P3k3/8/8/8/8/8/8/4K3 w - - 0 1",
                Player.human(Color.WHITE, "W"), Player.human(Color.BLACK, "B")))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("ポーン");
        assertThatThrownBy(() -> ChessGame.fromFen("4k3/8/8/8/8/8/8/p3K3 w - - 0 1",
                Player.human(Color.WHITE, "W"), Player.human(Color.BLACK, "B")))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("ポーン");
    }

    /** 標準の FEN は、隣に取れるポーンが無くても2マス進んだ直後なら対象マスを書く。 */
    @Test
    public void testFromFenAcceptsEnPassantTargetAfterDoubleStep() {
        Player w = Player.human(Color.WHITE, "W");
        Player b = Player.human(Color.BLACK, "B");

        assertThat(ChessGame.fromFen("4k3/8/8/3p4/8/8/8/4K3 w - d6 0 1", w, b).toFen()).contains(" d6 ");
        assertThat(ChessGame.fromFen("4k3/8/8/8/4P3/8/8/4K3 b - e3 0 1", w, b).toFen()).contains(" e3 ");
    }

    /** 棋譜は1手ずつ積み上げるため、Undo の後に別の手を指しても取り消した手が残らないことを確かめる。 */
    @Test
    public void testSanMovetextAfterUndoReplacesTakenBackMove() {
        play("e2e4", "e7e5", "g1f3");
        game.undo();
        game.undo();
        play("c7c5");

        assertThat(game.getSanMovetext()).isEqualTo("1. e4 c5");
    }

    /** 黒番から始まる対局は、最初の手まで戻して指し直しても「1...」を保つ。 */
    @Test
    public void testSanMovetextKeepsEllipsisAfterUndoingFirstBlackMove() {
        game = fromFen("4k3/4p3/8/8/8/8/8/4K3 b - - 0 1");
        play("e7e5");
        game.undo();
        assertThat(game.getSanMovetext()).isEmpty();
        play("e7e6");

        assertThat(game.getSanMovetext()).isEqualTo("1... e6");
    }

    /** 同じ駒種の2枚が行ける手には、移動元を付けて区別する。 */
    @Test
    public void testSanMovetextDisambiguatesSamePieceType() {
        game = fromFen("4k3/8/8/8/8/5N2/8/1N2K3 w - - 0 1");
        play("b1d2");

        assertThat(game.getSanMovetext()).isEqualTo("1. Nbd2");
    }

    /** 昇格は、選んだ駒種を表記する。 */
    @Test
    public void testSanMovetextShowsChosenPromotionPiece() {
        game = fromFen("8/P6k/8/8/8/8/8/4K3 w - - 0 1");
        assertThat(game.makeMove(Position.of("a7"), Position.of("a8"), PieceType.KNIGHT)).isTrue();

        assertThat(game.getSanMovetext()).isEqualTo("1. a8=N");
    }

    /** 両側のキャスリングは O-O と O-O-O で表記する。 */
    @Test
    public void testSanMovetextShowsCastling() {
        game = fromFen("r3k2r/8/8/8/8/8/8/R3K2R w KQkq - 0 1");
        play("e1g1", "e8c8");

        assertThat(game.getSanMovetext()).isEqualTo("1. O-O O-O-O");
    }

    /** 詰みになる手には # を付ける。 */
    @Test
    public void testSanMovetextMarksCheckmate() {
        play("f2f3", "e7e5", "g2g4", "d8h4");

        assertThat(game.getSanMovetext()).isEqualTo("1. f3 e5 2. g4 Qh4#");
    }

    /** New Game の後は、前の対局の棋譜が残らない。 */
    @Test
    public void testSanMovetextIsClearedByStartNewGame() {
        play("e2e4", "e7e5");
        game.startNewGame();
        assertThat(game.getSanMovetext()).isEmpty();
        play("d2d4");

        assertThat(game.getSanMovetext()).isEqualTo("1. d4");
    }

    /** 読み込んだ棋譜も、Undo で末尾から戻せる。 */
    @Test
    public void testSanMovetextAfterLoadingPgnAndUndo() {
        game = ChessGame.fromPgn("1. e4 e5 2. Nf3 *",
            Player.human(Color.WHITE, "W"), Player.human(Color.BLACK, "B"));
        assertThat(game.getSanMovetext()).isEqualTo("1. e4 e5 2. Nf3");
        game.undo();

        assertThat(game.getSanMovetext()).isEqualTo("1. e4 e5");
    }

    /** AI の千日手判定に渡す履歴には、指す前の局面が古い順に入る。 */
    @Test
    public void testRepetitionHistoryListsPositionsBeforeEachMove() {
        final String start = game.toFen();
        play("g1f3");
        final String afterFirst = game.toFen();
        play("g8f6");

        assertThat(game.getRepetitionHistory()).containsExactly(start, afterFirst);
    }

    /** ポーンの移動や駒取りより前の局面は二度と現れないため、履歴に含めない。 */
    @Test
    public void testRepetitionHistoryStartsAtLastIrreversibleMove() {
        play("g1f3", "g8f6", "e2e4");
        assertThat(game.getRepetitionHistory()).isEmpty();
        final String afterPawn = game.toFen();
        play("b8c6");

        assertThat(game.getRepetitionHistory()).containsExactly(afterPawn);
    }

    /** Undo した手の局面は、履歴に残らない。 */
    @Test
    public void testRepetitionHistoryIsShortenedByUndo() {
        final String start = game.toFen();
        play("g1f3", "g8f6");
        game.undo();

        assertThat(game.getRepetitionHistory()).containsExactly(start);
    }

    /** New Game の後は、前の対局の局面が残らない。 */
    @Test
    public void testRepetitionHistoryIsClearedByStartNewGame() {
        play("g1f3", "g8f6");
        game.startNewGame();
        final String start = game.toFen();
        play("b1c3");

        assertThat(game.getRepetitionHistory()).containsExactly(start);
    }

    private static ChessGame fromFen(String fen) {
        return ChessGame.fromFen(fen, Player.human(Color.WHITE, "W"), Player.human(Color.BLACK, "B"));
    }

    // "e2e4" 形式の手を順に指す
    private void play(String... moves) {
        for (String move : moves) {
            assertThat(game.makeMove(Position.of(move.substring(0, 2)), Position.of(move.substring(2))))
                .as(move).isTrue();
        }
    }
}
