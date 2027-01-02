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

package com.chessgame.board.model;

import java.util.Objects;

/**
 * チェス盤上のマスを表すイミュータブルな座標クラス。
 * 行（row）と列（col）は 0〜7 の範囲で管理される。
 * インスタンス生成には {@link #of(int, int)} または {@link #of(String)} を使用する。
 */
public final class Position {
    private final int row;
    private final int col;

    /** 盤面のサイズ（8×8）。 */
    public static final int BOARD_SIZE = 8;

    // 不変クラスなので全マス分を使い回し、盤面の走査やコピーのたびの生成を避ける
    private static final Position[] CACHE = createCache();

    private static Position[] createCache() {
        Position[] cache = new Position[BOARD_SIZE * BOARD_SIZE];
        for (int i = 0; i < cache.length; i++) {
            cache[i] = new Position(i / BOARD_SIZE, i % BOARD_SIZE);
        }
        return cache;
    }

    private Position(int row, int col) {
        this.row = row;
        this.col = col;
    }

    /**
     * 行・列番号から位置を生成する。
     *
     * @param row 行番号（0〜7、0 が 8 段目）
     * @param col 列番号（0〜7、0 が a ファイル）
     * @return 対応する {@link Position}
     * @throws IllegalArgumentException 範囲外の場合
     */
    public static Position of(int row, int col) {
        if (!isValid(row, col)) {
            throw new IllegalArgumentException(
                String.format("Position (%d, %d) is out of bounds", row, col)
            );
        }
        return CACHE[row * BOARD_SIZE + col];
    }

    /**
     * 代数記法文字列（例: "e2"）から位置を生成する。
     *
     * @param algebraic "a1"〜"h8" 形式の文字列
     * @return 対応する {@link Position}
     * @throws IllegalArgumentException 無効な文字列の場合
     */
    public static Position of(String algebraic) {
        if (algebraic == null || algebraic.length() != 2) {
            throw new IllegalArgumentException("Invalid algebraic notation: " + algebraic);
        }
        char fileCh = algebraic.charAt(0);
        char rankCh = algebraic.charAt(1);

        if (fileCh < 'a' || fileCh > 'h' || rankCh < '1' || rankCh > '8') {
            throw new IllegalArgumentException("Invalid algebraic notation: " + algebraic);
        }

        int col = fileCh - 'a';
        int row = 8 - (rankCh - '0');
        return of(row, col);
    }

    /**
     * 内部行番号を返す（0 が 8 段目）。
     *
     * @return 行番号（0〜7）
     */
    public int getRow() {
        return row;
    }

    /**
     * 内部列番号を返す（0 が a ファイル）。
     *
     * @return 列番号（0〜7）
     */
    public int getCol() {
        return col;
    }

    /**
     * チェス記法のランク番号を返す（1〜8）。
     *
     * @return ランク番号
     */
    public int getRank() {
        return 8 - row;
    }

    /**
     * チェス記法のファイル文字を返す（'a'〜'h'）。
     *
     * @return ファイル文字
     */
    public char getFile() {
        return (char) ('a' + col);
    }

    /**
     * 代数記法文字列（例: "e2"）に変換する。
     *
     * @return 代数記法文字列
     */
    public String toAlgebraic() {
        return String.valueOf(getFile()) + getRank();
    }

    /**
     * 指定した行・列が盤面内かどうかを返す。{@link #of(int, int)} は範囲外だと例外を
     * 投げるため、生成前の候補座標を例外なしで検証したい呼び出し側（駒の利き筋計算など）
     * が使う。
     *
     * @param row 行番号
     * @param col 列番号
     * @return 盤面内であれば true
     */
    public static boolean isValid(int row, int col) {
        return row >= 0 && row < BOARD_SIZE && col >= 0 && col < BOARD_SIZE;
    }

    /**
     * 行・列が一致するかで同一性を判定する。
     *
     * @param o 比較対象
     * @return 同じ座標であれば true
     */
    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof Position)) {
            return false;
        }
        Position position = (Position) o;
        return row == position.row && col == position.col;
    }

    /**
     * {@link #equals(Object)} と整合するハッシュコードを返す。
     *
     * @return ハッシュコード
     */
    @Override
    public int hashCode() {
        return Objects.hash(row, col);
    }

    /**
     * 代数記法文字列を返す（{@link #toAlgebraic()} のエイリアス）。
     *
     * @return 代数記法文字列
     */
    @Override
    public String toString() {
        return toAlgebraic();
    }
}
