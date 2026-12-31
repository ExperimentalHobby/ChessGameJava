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

import com.chessgame.board.model.Board;
import com.chessgame.board.model.Position;
import com.chessgame.gamestate.model.GameState;
import com.chessgame.model.Color;
import com.chessgame.notation.rules.FenCodec;
import com.chessgame.piece.model.Piece;
import com.chessgame.piece.model.PieceType;
import com.chessgame.piece.rules.CheckDetector;

/**
 * 対局の開始局面（標準初期配置または FEN）の復元と、FEN 局面の検証を行う。
 */
final class StartingPosition {

    private StartingPosition() {
    }

    /**
     * 対局の開始局面（盤面・手番・アンパッサン対象・ハーフムーブクロック・キャスリング権）を
     * {@code gameState} に復元する。{@code startingFen} があればその FEN から、
     * 無ければ標準初期配置から復元する。FEN 読み込みと undo の両方が使う
     * ことで、undo が FEN 由来の局面を無視して標準初期配置に戻ってしまう不整合を防ぐ。
     *
     * @param gameState   復元先
     * @param startingFen 開始局面の FEN。標準初期配置なら null
     * @return startingFen をパースした結果（標準初期配置の場合は null）
     */
    static FenCodec.ParsedFen applyTo(GameState gameState, String startingFen) {
        if (startingFen == null) {
            gameState.setBoard(new Board());
            gameState.setCurrentPlayerColor(Color.WHITE);
            gameState.setEnPassantTarget(null);
            gameState.setHalfmoveClock(0);
            return null;
        }

        FenCodec.ParsedFen parsed = FenCodec.parse(startingFen);
        gameState.setBoard(parsed.board());
        gameState.setCurrentPlayerColor(parsed.sideToMove());
        gameState.setEnPassantTarget(parsed.enPassant());
        gameState.setHalfmoveClock(parsed.halfmove());

        // キャスリング権は移動回数で判定するため、FEN が否定している側のルークの
        // moveCount を進めて権利を抑制する（同一原位置に居ても指せなくする）。
        suppressCastlingRightIfDenied(parsed.board(), Color.WHITE, true, parsed.whiteKingside());
        suppressCastlingRightIfDenied(parsed.board(), Color.WHITE, false, parsed.whiteQueenside());
        suppressCastlingRightIfDenied(parsed.board(), Color.BLACK, true, parsed.blackKingside());
        suppressCastlingRightIfDenied(parsed.board(), Color.BLACK, false, parsed.blackQueenside());

        return parsed;
    }

    /**
     * FEN の局面がチェスの局面として成立しているかを検証する。各色ちょうど1体のキングが
     * 居ること、手番でない側のキングが王手されていないことを要求する。後者は、直前の手で
     * 自玉を王手に晒すことは出来ないため合法局面では起こり得ず、受理すると相手のキングを
     * 直接取れる局面から対局が始まってしまう。
     * あわせて、1段目・8段目にポーンが無いことと、アンパッサン対象マスがある場合はポーンが
     * 2マス進んだ直後の形になっていることを要求する（後者が無いと、存在しない手でポーンを取れる）。
     *
     * @param parsed パース済みの FEN
     * @throws IllegalArgumentException 局面が不正な場合
     */
    static void validate(FenCodec.ParsedFen parsed) {
        for (Color color : Color.values()) {
            int kings = countKings(parsed.board(), color);
            if (kings != 1) {
                throw new IllegalArgumentException(
                    "FEN の局面が不正です: " + color + " のキングが " + kings + " 体あります（1体である必要があります）");
            }
        }
        Color notToMove = parsed.sideToMove().opposite();
        if (new CheckDetector().isInCheck(notToMove, parsed.board())) {
            throw new IllegalArgumentException(
                "FEN の局面が不正です: 手番でない " + notToMove + " のキングが王手されています");
        }
        validateNoPawnOnBackRank(parsed.board());
        validateEnPassant(parsed);
    }

    private static void validateNoPawnOnBackRank(Board board) {
        for (int row : new int[] {0, 7}) {
            for (int col = 0; col < 8; col++) {
                Position position = Position.of(row, col);
                Piece piece = board.getPieceAt(position);
                if (piece != null && piece.getType() == PieceType.PAWN) {
                    throw new IllegalArgumentException(
                        "FEN の局面が不正です: " + position.toAlgebraic() + " にポーンがあります（1段目と8段目には置けません）");
                }
            }
        }
    }

    private static void validateEnPassant(FenCodec.ParsedFen parsed) {
        Position target = parsed.enPassant();
        if (target == null) {
            return;
        }
        Color mover = parsed.sideToMove().opposite();
        int forward = (mover == Color.WHITE) ? -1 : 1;
        Board board = parsed.board();
        Piece pawn = board.getPieceAt(Position.of(target.getRow() + forward, target.getCol()));
        Piece origin = board.getPieceAt(Position.of(target.getRow() - forward, target.getCol()));
        if (pawn == null || pawn.getType() != PieceType.PAWN || pawn.getColor() != mover
                || origin != null || board.getPieceAt(target) != null) {
            throw new IllegalArgumentException(
                "FEN の局面が不正です: アンパッサン対象マス " + target.toAlgebraic()
                    + " は、直前にポーンが2マス進んだ形になっていません");
        }
    }

    private static int countKings(Board board, Color color) {
        int kings = 0;
        for (int row = 0; row < 8; row++) {
            for (int col = 0; col < 8; col++) {
                Piece piece = board.getPieceAt(Position.of(row, col));
                if (piece != null && piece.getType() == PieceType.KING && piece.getColor() == color) {
                    kings++;
                }
            }
        }
        return kings;
    }

    /**
     * FEN がキャスリング権を否定している場合、該当ルークの移動回数を進めて権利を抑制する。
     * 新規生成した駒は moveCount=0 のため、何もしなければ原位置にあるだけで権利ありと
     * 判定されてしまうことへの対処。
     */
    private static void suppressCastlingRightIfDenied(Board board, Color color, boolean kingside, boolean granted) {
        if (granted) {
            return;
        }
        int row = (color == Color.WHITE) ? 7 : 0;
        Position rookSquare = Position.of(row, kingside ? 7 : 0);
        Piece rook = board.getPieceAt(rookSquare);
        if (rook != null && rook.getType() == PieceType.ROOK && rook.getMoveCount() == 0) {
            rook.incrementMoveCount();
        }
    }
}
