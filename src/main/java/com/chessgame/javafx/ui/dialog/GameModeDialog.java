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

package com.chessgame.javafx.ui.dialog;

import com.chessgame.model.Color;
import com.chessgame.ui.shared.dialog.GameModeSelection;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.stage.Modality;
import javafx.stage.Stage;
import javafx.stage.Window;
import java.util.Optional;

/**
 * ゲームモード選択ダイアログ（Human vs Human / AI 難易度4段階）と持ち時間選択ダイアログ。
 * 選択結果に応じて新しい ChessGame インスタンスを生成して返す。
 */
public class GameModeDialog {

    /** 選択ボタンが押されないままダイアログが閉じられた（×・Esc 等）ことを表す選択値。 */
    static final int CANCELLED = -1;

    private GameModeDialog() {
    }

    /**
     * ゲームモード選択ダイアログ・持ち時間選択ダイアログを順に表示し、選択結果を返す。
     * いずれかのダイアログを選択せずに閉じた場合はキャンセルとして空を返す
     * （モード選択を閉じた場合、持ち時間ダイアログは表示しない）。
     *
     * @param owner 親ウィンドウ
     * @return 選択されたモード・持ち時間に応じた選択結果。キャンセルされた場合は空
     */
    public static Optional<GameModeSelection.Result> showDialog(Window owner) {
        int modeChoice = showModeDialog(owner);
        // AI 対戦のときだけ人間側の担当色を選ばせる。先のダイアログを閉じた（キャンセル）場合は
        // 以降のダイアログを出さずにキャンセルを引き継ぐ
        int colorChoice = modeChoice <= 0 ? modeChoice : showColorDialog(owner);
        int timeChoice = colorChoice == CANCELLED ? CANCELLED : showTimeDialog(owner);
        return resolveSelection(modeChoice, timeChoice, colorChoice);
    }

    private static int showModeDialog(Window owner) {
        final int[] choice = { CANCELLED };

        Stage dialog = new Stage();
        dialog.setTitle("New Game");
        dialog.initModality(Modality.APPLICATION_MODAL);
        dialog.initOwner(owner);
        dialog.setResizable(false);

        Button btnHumanVsHuman = createButton("Human vs Human");
        Button btnEasy        = createButton("Human vs AI (Easy)");
        Button btnMedium      = createButton("Human vs AI (Medium)");
        final Button btnHard = createButton("Human vs AI (Hard)");
        final Button btnExpert = createButton("Human vs AI (Expert)");

        btnHumanVsHuman.setOnAction(e -> {
            choice[0] = 0;
            dialog.close();
        });
        btnEasy.setOnAction(e -> {
            choice[0] = 1;
            dialog.close();
        });
        btnMedium.setOnAction(e -> {
            choice[0] = 2;
            dialog.close();
        });
        btnHard.setOnAction(e -> {
            choice[0] = 3;
            dialog.close();
        });
        btnExpert.setOnAction(e -> {
            choice[0] = 4;
            dialog.close();
        });

        HBox hbox = new HBox(10);
        hbox.setAlignment(Pos.CENTER);
        hbox.getChildren().addAll(btnHumanVsHuman, btnEasy, btnMedium, btnHard, btnExpert);

        Label label = new Label("ゲームモードを選択してください");
        label.setStyle("-fx-font-size: 14;");

        VBox vbox = new VBox(10);
        vbox.setAlignment(Pos.CENTER);
        vbox.setPadding(new Insets(20));
        vbox.getChildren().addAll(label, hbox);

        dialog.setScene(new Scene(vbox, 700, 120));
        dialog.showAndWait();

        return choice[0];
    }

    private static int showColorDialog(Window owner) {
        final int[] choice = { CANCELLED };

        Stage dialog = new Stage();
        dialog.setTitle("Color");
        dialog.initModality(Modality.APPLICATION_MODAL);
        dialog.initOwner(owner);
        dialog.setResizable(false);

        Button btnWhite = createButton("白（先手）");
        Button btnBlack = createButton("黒（後手）");
        btnWhite.setOnAction(e -> {
            choice[0] = 0;
            dialog.close();
        });
        btnBlack.setOnAction(e -> {
            choice[0] = 1;
            dialog.close();
        });

        HBox hbox = new HBox(10);
        hbox.setAlignment(Pos.CENTER);
        hbox.getChildren().addAll(btnWhite, btnBlack);

        Label label = new Label("あなたの担当色を選択してください");
        label.setStyle("-fx-font-size: 14;");

        VBox vbox = new VBox(10);
        vbox.setAlignment(Pos.CENTER);
        vbox.setPadding(new Insets(20));
        vbox.getChildren().addAll(label, hbox);

        dialog.setScene(new Scene(vbox, 420, 120));
        dialog.showAndWait();

        return choice[0];
    }

    private static int showTimeDialog(Window owner) {
        final int[] choice = { CANCELLED };

        Stage dialog = new Stage();
        dialog.setTitle("Time Control");
        dialog.initModality(Modality.APPLICATION_MODAL);
        dialog.initOwner(owner);
        dialog.setResizable(false);

        Button btnUnlimited = createButton("無制限");
        Button btnBlitz     = createButton("Blitz（3分+2秒）");
        Button btnRapid     = createButton("Rapid（10分+5秒）");
        final Button btnClassical = createButton("Classical（60分+30秒）");

        btnUnlimited.setOnAction(e -> {
            choice[0] = 0;
            dialog.close();
        });
        btnBlitz.setOnAction(e -> {
            choice[0] = 1;
            dialog.close();
        });
        btnRapid.setOnAction(e -> {
            choice[0] = 2;
            dialog.close();
        });
        btnClassical.setOnAction(e -> {
            choice[0] = 3;
            dialog.close();
        });

        HBox hbox = new HBox(10);
        hbox.setAlignment(Pos.CENTER);
        hbox.getChildren().addAll(btnUnlimited, btnBlitz, btnRapid, btnClassical);

        Label label = new Label("持ち時間を選択してください");
        label.setStyle("-fx-font-size: 14;");

        VBox vbox = new VBox(10);
        vbox.setAlignment(Pos.CENTER);
        vbox.setPadding(new Insets(20));
        vbox.getChildren().addAll(label, hbox);

        dialog.setScene(new Scene(vbox, 700, 120));
        dialog.showAndWait();

        return choice[0];
    }

    /**
     * 選択されたボタンのインデックス(0=Human vs Human, 1〜4=AI難易度)から、持ち時間無しで
     * 選択結果を生成する。Stage表示を伴わないため単体テストから直接検証できる。
     *
     * @param modeChoiceIndex ゲームモードの選択インデックス
     * @return 選択されたモードに応じた選択結果
     */
    static GameModeSelection.Result resolveGame(int modeChoiceIndex) {
        return resolveGame(modeChoiceIndex, 0);
    }

    /**
     * 選択されたボタンのインデックスから選択結果を生成する。
     * Stage表示を伴わないため単体テストから直接検証できる。
     *
     * @param modeChoiceIndex ゲームモードの選択インデックス(0=Human vs Human, 1〜4=AI難易度)
     * @param timeChoiceIndex 持ち時間の選択インデックス(0=無制限, 1=Blitz, 2=Rapid, 3=Classical)
     * @return 選択されたモード・持ち時間に応じた選択結果
     */
    static GameModeSelection.Result resolveGame(int modeChoiceIndex, int timeChoiceIndex) {
        return GameModeSelection.resolve(modeChoiceIndex, timeChoiceIndex);
    }

    /**
     * 選択インデックスから選択結果を生成する。どちらかが {@link #CANCELLED}
     * （選択せずに閉じた）ならキャンセルとして空を返す。Human vs Human の選択と同一視すると、
     * 誤って閉じただけで進行中の対局が破棄されてしまうため。
     * Stage表示を伴わないため単体テストから直接検証できる。
     *
     * @param modeChoiceIndex ゲームモードの選択インデックス
     * @param timeChoiceIndex 持ち時間の選択インデックス
     * @return 選択結果。キャンセルされた場合は空
     */
    static Optional<GameModeSelection.Result> resolveSelection(int modeChoiceIndex, int timeChoiceIndex) {
        return resolveSelection(modeChoiceIndex, timeChoiceIndex, 0);
    }

    /**
     * 担当色の選択を含めて選択結果を生成する。いずれかが {@link #CANCELLED} ならキャンセル。
     *
     * @param modeChoiceIndex  ゲームモードの選択インデックス
     * @param timeChoiceIndex  持ち時間の選択インデックス
     * @param colorChoiceIndex 担当色の選択インデックス（0=白（先手）、1=黒（後手）。AI 対戦以外では無視される）
     * @return 選択結果。キャンセルされた場合は空
     */
    static Optional<GameModeSelection.Result> resolveSelection(int modeChoiceIndex, int timeChoiceIndex,
                                                               int colorChoiceIndex) {
        if (modeChoiceIndex == CANCELLED || timeChoiceIndex == CANCELLED || colorChoiceIndex == CANCELLED) {
            return Optional.empty();
        }
        Color humanColor = colorChoiceIndex == 1 ? Color.BLACK : Color.WHITE;
        return Optional.of(GameModeSelection.resolve(modeChoiceIndex, timeChoiceIndex, humanColor));
    }

    private static Button createButton(String text) {
        Button button = new Button(text);
        button.setPrefWidth(160);
        button.setPrefHeight(40);
        return button;
    }
}
