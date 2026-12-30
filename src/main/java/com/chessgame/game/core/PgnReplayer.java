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
import com.chessgame.game.player.Player;
import com.chessgame.gamestate.model.GameState;
import com.chessgame.model.Color;
import com.chessgame.move.model.Move;
import com.chessgame.notation.rules.PgnCodec;
import com.chessgame.notation.rules.SanCodec;
import java.time.LocalDate;
import java.util.List;

/**
 * 対局の手順を再生して、SAN の手順生成・PGN の出力と読み込みを行う。
 * 文字列そのものの組み立て・解析は {@link PgnCodec} と {@link SanCodec} が担う。
 */
final class PgnReplayer {

    // 結果が 1/2-1/2 だけでは合意の引き分けと区別できないため、時間切れはこのタグで残す
    private static final String TIME_FORFEIT = "time forfeit";

    private PgnReplayer() {
    }

    /**
     * 記録済みの手を順にリプレイして、SAN の手順文字列（各手の後ろに空白を付けたもの）を組み立てる。
     * SAN は手を指す前の盤面・合法手・指した後の王手/詰みの状態から決まるため、リプレイが必要になる。
     *
     * @param replay  開始局面にある再生用の対局（再生により状態が進む）
     * @param history 開始局面から指された手
     * @return SAN の手順文字列
     * @throws IllegalStateException 手を再生できない場合
     */
    static String movetext(ChessGame replay, List<Move> history) {
        StringBuilder movetext = new StringBuilder();
        for (int i = 0; i < history.size(); i++) {
            Move recorded = history.get(i);
            Color mover = replay.getCurrentPlayer().getColor();
            int fullmoveNumber = replay.getFullmoveNumber();
            List<Move> legalMoves = replay.getAllAvailableMoves();
            // makeMove は盤面を直接書き換えるため、SAN 生成のためにスナップショットを取っておく
            Board boardBeforeMove = replay.getBoard().clone();

            if (!apply(replay, recorded)) {
                throw new IllegalStateException("記録済みの手を再生できません: " + recorded);
            }

            GameState.GameStatus status = replay.getGameStatus();
            boolean isCheck = status == GameState.GameStatus.CHECK;
            boolean isCheckmate = status == GameState.GameStatus.CHECKMATE;
            String san = SanCodec.encode(boardBeforeMove, recorded, legalMoves, isCheck, isCheckmate);

            if (mover == Color.WHITE) {
                movetext.append(fullmoveNumber).append(". ").append(san).append(' ');
            } else if (i == 0) {
                // 黒番から始まる対局（FEN 読み込みで黒番スタート）
                movetext.append(fullmoveNumber).append("... ").append(san).append(' ');
            } else {
                movetext.append(san).append(' ');
            }
        }
        return movetext.toString();
    }

    /**
     * 対局を PGN 文字列にする。
     *
     * @param game        出力する対局
     * @param white       白プレイヤー
     * @param black       黒プレイヤー
     * @param startingFen 開始局面の FEN。標準初期配置なら null
     * @param movetext    {@link #movetext} で組み立てた手順
     * @return PGN 文字列
     */
    static String export(ChessGame game, Player white, Player black, String startingFen, String movetext) {
        Color current = game.getCurrentPlayer().getColor();
        String result = PgnCodec.resultTag(game.isGameOver(), game.getGameStatus(), current);
        String termination = game.getGameStatus() == GameState.GameStatus.TIMEOUT_VS_INSUFFICIENT_MATERIAL
            ? TIME_FORFEIT : null;
        return PgnCodec.encode(white.getName(), black.getName(),
            result, startingFen, movetext, LocalDate.now(), termination);
    }

    /**
     * PGN の手順を対局に適用する。
     *
     * @param game 開始局面にある対局
     * @param pgn  読み込む PGN 文字列
     * @throws IllegalArgumentException 手を解決または適用できない場合
     */
    static void replay(ChessGame game, String pgn) {
        for (String sanToken : PgnCodec.tokenizeMoves(pgn)) {
            List<Move> legalMoves = game.getAllAvailableMoves();
            Move move = SanCodec.decode(sanToken, game.getBoard(), legalMoves);
            if (move == null) {
                throw new IllegalArgumentException("PGN内の手を解決できません: " + sanToken);
            }
            if (!apply(game, move)) {
                throw new IllegalArgumentException("PGN内の手を適用できません（対局が終了しているため）: "
                    + sanToken + " [" + game.getGameStatus() + "]");
            }
        }
    }

    /**
     * PGN の結果（{@code 1-0}/{@code 0-1}）を、手順を再生した後の対局に反映する。手順の最後で
     * まだ決着していない（千日手・50手の申告制の引き分け状態を含む）のに結果が勝敗なら、
     * 投了による終局として復元する。投了と時間切れは PGN の結果値からは区別できないため投了とする。
     * {@code 1/2-1/2} は時間切れ引き分けのタグがある場合だけ復元する（合意引き分けに相当する終局状態は無い）。
     * 詰み等で既に終局していれば何もしない。
     *
     * @param game   手順を再生した後の対局
     * @param result      PGN の結果
     * @param termination {@code [Termination]} タグの値。無ければ null
     */
    static void applyResult(ChessGame game, String result, String termination) {
        if ("1/2-1/2".equals(result) && TIME_FORFEIT.equals(termination)) {
            game.restoreTimeoutDraw();
            return;
        }
        Color loser = "1-0".equals(result) ? Color.BLACK : "0-1".equals(result) ? Color.WHITE : null;
        if (loser == null) {
            return;
        }
        game.reopenClaimableDraw();
        game.resign(loser);
    }

    // 解除しないと makeMove の終局ガードに拒否され、申告制の引き分け成立後の手を再生できない
    private static boolean apply(ChessGame game, Move move) {
        game.reopenClaimableDraw();
        return game.makeMove(move);
    }
}
