package com.example.campusevents.summary;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.junit.Test;
import static org.junit.Assert.*;

public class NoteTextReaderTest {
    private String read(String value) throws IOException {
        return NoteTextReader.read(new ByteArrayInputStream(value.getBytes(StandardCharsets.UTF_8)));
    }
    @Test public void readsUtf8AndStripsBom() throws Exception {
        assertEquals("活动笔记\nAndroid", read("\uFEFF活动笔记\nAndroid"));
    }
    @Test public void acceptsExactLimitIncludingOptionalBom() throws Exception {
        assertEquals(20000, read("\uFEFF" + "字".repeat(20000)).length());
    }
    @Test(expected = IOException.class) public void rejectsOversizedFile() throws Exception { read("字".repeat(20001)); }
    @Test(expected = IOException.class) public void rejectsEmptyFile() throws Exception { read("\uFEFF \n\t"); }
    @Test(expected = IOException.class) public void rejectsBinaryContent() throws Exception { read("活动\u0000笔记"); }
    @Test(expected = IOException.class) public void rejectsMalformedUtf8() throws Exception {
        NoteTextReader.read(new ByteArrayInputStream(new byte[]{(byte) 0xC3, 0x28}));
    }
}
