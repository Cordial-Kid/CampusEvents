package com.example.campusevents.summary;

import com.example.campusevents.contract.summary.ActivitySummaryApi;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;

/** Bounded UTF-8 reader shared by document import and JVM tests. Caller owns the stream. */
public final class NoteTextReader {
    private NoteTextReader() {}

    public static String read(InputStream stream) throws IOException {
        if (stream == null) throw new IOException("无法打开笔记文件");
        Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT));
        StringBuilder text = new StringBuilder();
        char[] buffer = new char[2048];
        int count;
        while ((count = reader.read(buffer)) != -1) {
            text.append(buffer, 0, count);
            if (text.length() > ActivitySummaryApi.MAX_NOTES_LENGTH + 1) throw new IOException("笔记不能超过20000字");
        }
        if (text.length() > 0 && text.charAt(0) == '\uFEFF') text.deleteCharAt(0);
        if (text.length() > ActivitySummaryApi.MAX_NOTES_LENGTH) throw new IOException("笔记不能超过20000字");
        if (text.toString().trim().isEmpty()) throw new IOException("笔记文件没有文字内容");
        if (text.indexOf("\u0000") >= 0) throw new IOException("请选择UTF-8编码的纯文本文件");
        return text.toString();
    }
}
