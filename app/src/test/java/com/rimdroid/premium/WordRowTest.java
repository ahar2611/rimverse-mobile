package com.rimdroid.premium;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Where a line may end. */
public class WordRowTest {
    @Test public void insideAWord() {
        assertTrue(WordRow.splits("Επανεγκατάσταση", 13));
        assertTrue(WordRow.splits("Reinstall", 4));
        assertTrue(WordRow.splits("Перевстановити", 6));
    }

    @Test public void betweenWords() {
        assertFalse(WordRow.splits("Reinstall the game", 10));
        assertFalse(WordRow.splits("well-known", 5));
        assertFalse(WordRow.splits("RimWorld 1.7.5028", 11));
        assertFalse(WordRow.splits("two\nlines", 4));
        assertFalse(WordRow.splits("end", 3));
        assertFalse(WordRow.splits("end", 0));
    }

    @Test public void scriptsThatBreakAnywhere() {
        assertFalse(WordRow.splits("ゲームを再インストール", 5));
        assertFalse(WordRow.splits("重新安裝遊戲", 3));
        assertFalse(WordRow.splits("게임 재설치", 4));
        assertFalse(WordRow.splits("セーブとMod", 4));
    }
}
