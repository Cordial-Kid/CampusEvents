package com.example.campusevents.summary;

import static org.junit.Assert.assertEquals;

import java.util.Arrays;
import java.util.Collections;
import org.junit.Test;

public class OcrTextFormatterTest {
    @Test public void joinsWrappedChineseAndEnglishWithoutJoiningSeparateBlocks() {
        assertEquals("讲座介绍数据库事务。\nAndroid local storage",
                OcrTextFormatter.format(Arrays.asList(
                        Arrays.asList("讲座介绍", "数据库事务。"),
                        Arrays.asList("Android local", " storage "))));
    }

    @Test public void ignoresEmptyOcrLinesAndBlocks() {
        assertEquals("", OcrTextFormatter.format(Arrays.asList(
                Collections.emptyList(), Arrays.asList(null, " \t "))));
    }
}
