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

package com.chessgame.game.player;

import com.chessgame.board.model.Board;
import com.chessgame.board.model.Position;
import com.chessgame.model.Color;
import com.chessgame.move.model.Move;
import com.chessgame.piece.model.Bishop;
import com.chessgame.piece.model.Knight;
import com.chessgame.piece.model.Piece;
import com.chessgame.piece.model.PieceType;
import com.chessgame.piece.model.Queen;
import com.chessgame.piece.model.Rook;
import com.chessgame.piece.rules.CheckDetector;
import com.chessgame.rules.MoveValidator;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 駒の価値だけで局面を評価する alpha-beta 探索。難易度3と、難易度4の Python 退避先が使う。
 *
 * <p>対局中の盤面は UI スレッドも参照するため、常にコピーを作って読む。
 * 50手ルールと千日手は考慮しない。</p>
 */
final class MaterialSearch {

    private static final int MAX_DEPTH = 3;
    /** 駒取りの延長で王手から逃げる手まで読む回数の上限。王手が続いても読みが終わるようにする。 */
    private static final int MAX_CHECK_EXTENSIONS = 2;
    private static final int MATE = 1_000_000;
    private static final int INFINITY = 2 * MATE;

    private final MoveValidator moveValidator = new MoveValidator();
    private final CheckDetector checkDetector = new CheckDetector();
    private final long deadlineNanos;

    /** 探索の打ち切りを根まで伝えるための内部例外。 */
    private static final class Timeout extends RuntimeException {
        private static final long serialVersionUID = 1L;
    }

    /** 手と、指した後の盤面。 */
    private record Child(Move move, Board board) {
    }

    /**
     * 探索の締め切りを決めて生成する。
     *
     * @param budgetNanos 探索に使ってよい時間。無制限なら {@link Long#MAX_VALUE}
     */
    MaterialSearch(long budgetNanos) {
        long now = System.nanoTime();
        this.deadlineNanos = budgetNanos == Long.MAX_VALUE ? Long.MAX_VALUE : now + budgetNanos;
    }

    /**
     * 最善と評価した手をすべて返す。浅い深さから順に読み、時間切れになったら
     * 最後に読み切った深さの結果を使う。
     *
     * @param board     現在の盤面（変更しない）
     * @param color     手番の色
     * @param rootMoves 手番側の合法手（空でないこと）
     * @return 同じ評価の最善手。1手先も読み切れなければ {@code rootMoves} 全体
     */
    List<Move> bestMoves(Board board, Color color, List<Move> rootMoves) {
        List<Move> best = rootMoves;
        try {
            for (int depth = 1; depth <= MAX_DEPTH; depth++) {
                best = searchRoot(board, color, rootMoves, depth);
            }
        } catch (Timeout e) {
            // 読みかけの深さは一部の手しか比べていないため捨てる
            return best;
        }
        return best;
    }

    private List<Move> searchRoot(Board board, Color color, List<Move> rootMoves, int depth) {
        List<Move> best = new ArrayList<>();
        int bestScore = -INFINITY;
        for (Move move : rootMoves) {
            // 同点の手も正確な値で比べられるよう、下限は最善値より1低くする
            int score = -negamax(play(board, move), color.opposite(), enPassantAfter(board, move),
                depth - 1, -INFINITY, -(bestScore - 1), 1);
            if (score > bestScore) {
                bestScore = score;
                best.clear();
            }
            if (score == bestScore) {
                best.add(move);
            }
        }
        return best;
    }

    private int negamax(Board board, Color color, Position enPassant, int depth, int alpha, int beta, int ply) {
        if (System.nanoTime() >= deadlineNanos) {
            throw new Timeout();
        }
        if (depth == 0) {
            return captureSearch(board, color, enPassant, alpha, beta, ply, MAX_CHECK_EXTENSIONS);
        }
        List<Child> children = legalChildren(board, color, enPassant, false);
        if (children.isEmpty()) {
            return checkDetector.isInCheck(color, board) ? -(MATE - ply) : 0;
        }

        int lower = alpha;
        for (Child child : children) {
            int score = -negamax(child.board(), color.opposite(), enPassantAfter(board, child.move()),
                depth - 1, -beta, -lower, ply + 1);
            if (score >= beta) {
                return score;
            }
            lower = Math.max(lower, score);
        }
        return lower;
    }

    // 取り合いの途中で評価すると「取り返される駒取り」を得と誤るため、駒取りが尽きるまで読む。
    // 王手中は「何も指さない」ことができないため、逃げる手をすべて読んでから評価する
    private int captureSearch(Board board, Color color, Position enPassant, int alpha, int beta,
                              int ply, int checkExtensions) {
        if (System.nanoTime() >= deadlineNanos) {
            throw new Timeout();
        }
        boolean inCheck = checkDetector.isInCheck(color, board);
        boolean evading = inCheck && checkExtensions > 0;
        int lower = alpha;
        if (!evading) {
            lower = Math.max(alpha, material(board, color) - material(board, color.opposite()));
            if (lower >= beta) {
                return lower;
            }
        }

        List<Child> children = legalChildren(board, color, enPassant, !inCheck);
        if (inCheck) {
            if (children.isEmpty()) {
                return -(MATE - ply);
            }
            if (!evading) {
                children.removeIf(child -> !isTactical(child.move()));
            }
        }
        int remaining = evading ? checkExtensions - 1 : checkExtensions;
        for (Child child : children) {
            int score = -captureSearch(child.board(), color.opposite(), enPassantAfter(board, child.move()),
                -beta, -lower, ply + 1, remaining);
            if (score >= beta) {
                return score;
            }
            lower = Math.max(lower, score);
        }
        return lower;
    }

    private static boolean isTactical(Move move) {
        return move.isCapture() || move.isEnPassant() || move.isPromotion();
    }

    private List<Child> legalChildren(Board board, Color color, Position enPassant, boolean tacticalOnly) {
        List<Move> moves = new ArrayList<>();
        for (Piece piece : board.getAllPieces(color)) {
            for (Move move : moveValidator.getValidMoves(piece, board, enPassant)) {
                if (!tacticalOnly || isTactical(move)) {
                    moves.add(move);
                }
            }
        }
        // 価値の高い駒を取る手から読むと、枝刈りが早く効く
        moves.sort(Comparator.comparingInt(MaterialSearch::materialGain).reversed());

        List<Child> children = new ArrayList<>(moves.size());
        for (Move move : moves) {
            Board next = play(board, move);
            if (!checkDetector.isInCheck(color, next)) {
                children.add(new Child(move, next));
            }
        }
        return children;
    }

    /**
     * 手を指した後の盤面をコピーとして返す。
     *
     * @param board 指す前の盤面（変更しない）
     * @param move  指す手
     * @return 指した後の盤面
     */
    static Board play(Board board, Move move) {
        Board next = board.clone();
        Position from = move.getFrom();
        Position to = move.getTo();
        Piece piece = next.removePiece(from);
        if (move.isEnPassant()) {
            next.removePiece(Position.of(from.getRow(), to.getCol()));
        }
        next.removePiece(to);
        piece.incrementMoveCount();
        next.placePiece(move.isPromotion() ? promoted(move.getPromotionPiece(), piece.getColor(), to) : piece, to);

        if (move.isCastling()) {
            boolean kingSide = to.getCol() > from.getCol();
            Piece rook = next.removePiece(Position.of(from.getRow(), kingSide ? 7 : 0));
            rook.incrementMoveCount();
            next.placePiece(rook, Position.of(from.getRow(), kingSide ? 5 : 3));
        }
        return next;
    }

    private static Piece promoted(PieceType type, Color color, Position position) {
        return switch (type) {
            case ROOK -> new Rook(color, position);
            case BISHOP -> new Bishop(color, position);
            case KNIGHT -> new Knight(color, position);
            default -> new Queen(color, position);
        };
    }

    private static Position enPassantAfter(Board board, Move move) {
        Position from = move.getFrom();
        Position to = move.getTo();
        if (board.getPieceAt(from).getType() != PieceType.PAWN || Math.abs(to.getRow() - from.getRow()) != 2) {
            return null;
        }
        return Position.of((from.getRow() + to.getRow()) / 2, to.getCol());
    }

    private static int material(Board board, Color color) {
        int total = 0;
        for (Piece piece : board.getAllPieces(color)) {
            total += piece.getType().getMaterialValue();
        }
        return total;
    }

    /**
     * 指した直後の駒の増え方（取る駒の価値と昇格による増分）を返す。
     *
     * @param move 手
     * @return 増える駒の価値
     */
    static int materialGain(Move move) {
        PieceType captured = move.getCapturedPieceType();
        int gain = captured == null ? 0 : captured.getMaterialValue();
        if (move.isPromotion()) {
            // 昇格するポーンは盤から消えるため、昇格先の価値から差し引く
            gain += move.getPromotionPiece().getMaterialValue() - PieceType.PAWN.getMaterialValue();
        }
        return gain;
    }
}
