package com.example.campusevents.summary;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Offline extractive summary: ranks original sentences, never invents new facts. */
public final class SummaryEngine {
    public static final int OUTPUT_LIMIT = 600;
    private static final Pattern TERMS = Pattern.compile("[\\p{IsHan}]{2,}|[a-zA-Z0-9]{2,}");
    private static final String STOP = "的了是在和与及或也都就而并把被将着过等地得为于从到对中上下面这那一个我们你他们";

    private SummaryEngine() {}

    public static String generate(String notes) {
        if (notes == null || notes.trim().isEmpty()) throw new IllegalArgumentException("请先输入活动笔记");
        List<Sentence> sentences = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        // Keep sentence punctuation and split paragraphs; decimals and URLs stay intact.
        for (String part : notes.trim().split("(?<=[。！？!?；;])|(?<=\\.)\\s+|[\\r\\n]+")) {
            String text = part.trim().replaceAll("[\\t ]+", " ");
            if (!text.isEmpty() && seen.add(text)) sentences.add(new Sentence(sentences.size(), text));
        }
        Map<String, Integer> frequencies = new HashMap<>();
        for (Sentence sentence : sentences) {
            for (String term : sentence.terms) frequencies.put(term, frequencies.getOrDefault(term, 0) + 1);
        }
        for (Sentence sentence : sentences) {
            double score = 0;
            for (String term : sentence.terms) score += frequencies.get(term);
            sentence.score = score / Math.sqrt(Math.max(1, sentence.terms.size()));
            if (sentence.index == 0) sentence.score *= 1.15;
        }
        List<Sentence> ranked = new ArrayList<>(sentences);
        ranked.sort(Comparator.comparingDouble((Sentence s) -> s.score).reversed()
                .thenComparingInt(s -> s.index));
        List<Sentence> chosen = new ArrayList<>();
        int sentenceLimit = Math.min(5, Math.max(1, (sentences.size() + 1) / 2));
        int length = 0;
        for (Sentence candidate : ranked) {
            boolean duplicate = false;
            for (Sentence previous : chosen) {
                Set<String> shared = new HashSet<>(candidate.terms);
                shared.retainAll(previous.terms);
                if (!candidate.terms.isEmpty() && !previous.terms.isEmpty()
                        && shared.size() > 0.85 * Math.max(candidate.terms.size(), previous.terms.size())) {
                    duplicate = true;
                    break;
                }
            }
            if (duplicate || (!chosen.isEmpty() && length + 1 + candidate.text.length() > OUTPUT_LIMIT)) continue;
            chosen.add(candidate);
            length += candidate.text.length() + (chosen.size() == 1 ? 0 : 1);
            if (chosen.size() == sentenceLimit || length >= OUTPUT_LIMIT) break;
        }
        chosen.sort(Comparator.comparingInt(s -> s.index));
        StringBuilder result = new StringBuilder();
        for (Sentence sentence : chosen) {
            if (result.length() > 0) result.append('\n');
            result.append(sentence.text);
        }
        if (result.length() <= OUTPUT_LIMIT) return result.toString();
        int end = OUTPUT_LIMIT - 1;
        if (Character.isHighSurrogate(result.charAt(end - 1))) end--;
        return result.substring(0, end) + "…";
    }

    private static final class Sentence {
        final int index;
        final String text;
        final Set<String> terms = new HashSet<>();
        double score;

        Sentence(int index, String text) {
            this.index = index;
            this.text = text;
            Matcher matcher = TERMS.matcher(text.toLowerCase(Locale.ROOT));
            while (matcher.find()) {
                String word = matcher.group();
                if (Character.UnicodeScript.of(word.codePointAt(0)) == Character.UnicodeScript.HAN) {
                    for (int i = 0; i + 1 < word.length(); i++) {
                        if (STOP.indexOf(word.charAt(i)) < 0 && STOP.indexOf(word.charAt(i + 1)) < 0) {
                            terms.add(word.substring(i, i + 2));
                        }
                    }
                } else terms.add(word);
            }
        }
    }
}
