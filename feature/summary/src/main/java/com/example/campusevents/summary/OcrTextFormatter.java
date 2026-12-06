package com.example.campusevents.summary;

import java.util.List;

/**
 * Turns OCR blocks/lines into note text. Lines of one block are re-joined (a slide sentence wrapped
 * over several lines stays one sentence for the summary engine); separate blocks become paragraphs.
 */
public final class OcrTextFormatter {
    private OcrTextFormatter() {}

    public static String format(List<List<String>> blocks) {
        StringBuilder text = new StringBuilder();
        if (blocks == null) return "";
        for (List<String> block : blocks) {
            String paragraph = joinLines(block);
            if (paragraph.isEmpty()) continue;
            if (text.length() > 0) text.append('\n');
            text.append(paragraph);
        }
        return text.toString();
    }

    static String joinLines(List<String> lines) {
        StringBuilder paragraph = new StringBuilder();
        if (lines == null) return "";
        for (String raw : lines) {
            String line = raw == null ? "" : raw.trim().replaceAll("\\s+", " ");
            if (line.isEmpty()) continue;
            if (paragraph.length() > 0 && needsSpace(paragraph.charAt(paragraph.length() - 1), line.charAt(0))) {
                paragraph.append(' ');
            }
            paragraph.append(line);
        }
        return paragraph.toString();
    }

    /** Latin words and numbers keep a space across a line break; Chinese text joins directly. */
    private static boolean needsSpace(char previous, char next) {
        return isLatin(previous) && isLatin(next) || previous == ',' || previous == '.' && isLatin(next);
    }

    private static boolean isLatin(char value) {
        return value < 128 && Character.isLetterOrDigit(value);
    }
}
