package com.example.campusevents.summary;

import org.junit.Test;
import static org.junit.Assert.*;

public class SummaryEngineTest {
    @Test public void extractsOriginalChineseSentencesInOriginalOrder() {
        String notes = "本次活动介绍Android开发。\n讲师演示了SQLite数据库的使用。SQLite数据库需要使用事务保证一致性。\n最后安排了分组讨论。";
        String result = SummaryEngine.generate(notes);
        int previous = -1;
        for (String sentence : result.split("\n")) {
            int index = notes.indexOf(sentence);
            assertTrue("Every sentence must come from the notes", index >= 0);
            assertTrue("Keep the original narrative order", index > previous);
            previous = index;
        }
        assertTrue(result.contains("SQLite"));
    }

    @Test public void removesRepeatedSentences() {
        assertEquals("讲师演示数据库事务。", SummaryEngine.generate("讲师演示数据库事务。讲师演示数据库事务。\n讲师演示数据库事务。"));
    }

    @Test public void limitsLongNotesWithoutSplittingSurrogatePairs() {
        String notes = "学习笔记😀".repeat(2000);
        String result = SummaryEngine.generate(notes);
        assertTrue(result.length() <= SummaryEngine.OUTPUT_LIMIT);
        assertTrue(result.endsWith("…"));
        for (int i = 0; i < result.length(); i++) {
            if (Character.isHighSurrogate(result.charAt(i))) {
                assertTrue(i + 1 < result.length() && Character.isLowSurrogate(result.charAt(++i)));
            } else assertFalse(Character.isLowSurrogate(result.charAt(i)));
        }
    }

    @Test public void shortNotesStayFaithfulAndEnglishNumbersSurvive() {
        assertEquals("Android workshop starts at 14:30.", SummaryEngine.generate("Android workshop starts at 14:30."));
        assertEquals("总结今天的学习收获", SummaryEngine.generate("  总结今天的学习收获  "));
    }

    @Test public void producesAtMostFiveSentencesFromManyTopics() {
        String notes = "学习Android开发。讨论体育比赛。介绍学术论文。练习英语口语。了解校园文化。欣赏艺术作品。分享职业规划。";
        String result = SummaryEngine.generate(notes);
        assertTrue(result.split("\n").length <= 5);
        assertTrue(result.length() <= 600);
        assertTrue("Multi-sentence notes must be condensed", result.length() < notes.length());
    }

    @Test(expected = IllegalArgumentException.class) public void rejectsEmptyNotes() { SummaryEngine.generate(" \n\t"); }
}
