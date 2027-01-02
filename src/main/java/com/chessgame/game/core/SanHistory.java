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
import java.util.ArrayList;
import java.util.List;

/**
 * 指した手の SAN を手数番号付きで1手ずつ保持する。
 * 棋譜の表示のたびに対局全体を再生しないためのキャッシュ。
 */
final class SanHistory {

    private final List<String> entries = new ArrayList<>();

    /**
     * 指した手を末尾に追加する。
     *
     * @param fullmoveNumber その手を指した時点の手数番号
     * @param mover          指した側の色
     * @param san            手の SAN 表記
     */
    void add(int fullmoveNumber, Color mover, String san) {
        if (mover == Color.WHITE) {
            entries.add(fullmoveNumber + ". " + san);
        } else if (entries.isEmpty()) {
            // 黒番から始まる対局（FEN 読み込みで黒番スタート）
            entries.add(fullmoveNumber + "... " + san);
        } else {
            entries.add(san);
        }
    }

    /** 最後の手を取り除く。空の場合は呼び出さないこと。 */
    void removeLast() {
        entries.remove(entries.size() - 1);
    }

    /** すべての手を取り除く。 */
    void clear() {
        entries.clear();
    }

    /**
     * 手順を連結して返す。
     *
     * @return 各手の後ろに空白を付けた SAN の手順文字列。手が無ければ空文字列
     */
    String movetext() {
        StringBuilder movetext = new StringBuilder();
        for (String entry : entries) {
            movetext.append(entry).append(' ');
        }
        return movetext.toString();
    }
}
