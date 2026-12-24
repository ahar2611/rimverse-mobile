package com.rimdroid.premium;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class SheetTest {
    @Test public void wideLettersCountTwice() {
        assertEquals(5, Sheet.length("Pause"));
        assertEquals(12, Sheet.length("ゲームの動作"));
        assertEquals(8, Sheet.length("모드 2개"));
        // The same sentence: long in English, so long in Japanese too.
        String ja = "ゲームの動作状況を共有しています。これからは、どの Workshop の Mod がオンだったかも結果に含められます。"
                + "スマホでもっと快適に動かすべき Mod を知るためです。Workshop 以外の Mod は決して共有しません。"
                + "読み込み時間と、ゲームのセットアップの各手順にかかった時間やエラーも新しく加わります。";
        assertTrue(ja.length() < 220);
        assertTrue(Sheet.length(ja) > 220);
    }

    @Test public void thePictureTakesWhatTheWordsLeave() {
        assertEquals(300, BetaWelcome.artHeight(340, 150, 300));
        assertEquals(272, BetaWelcome.artHeight(272, 150, 300));
        assertEquals(150, BetaWelcome.artHeight(-40, 150, 300));
    }
}
