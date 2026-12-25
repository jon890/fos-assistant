package com.bifos.assistant.chat.search.domain;

import com.bifos.assistant.memory.domain.KoreanBigramTokenizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 긴 글에서 질문과 맞은 자리 둘레만 떼어 낸다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class PastExcerpt {
    private static final String CUT = "…";


    /** 질문 토큰이 가장 많이 모인 자리를 가운데 둔 {@code limit} 자다. 맞은 자리가 없으면 앞부분이다. 잘린 쪽에 말줄임표를 붙인다. */
    public static String around(String text, String query, int limit) {
        String line = text.strip().replaceAll("\\s+", " ");
        if (line.length() <= limit) {
            return line;
        }
        int start = Math.clamp((long)center(line, query, limit) - limit / 2, 0, line.length() - limit);
        int end = start + limit;
        if (Character.isLowSurrogate(line.charAt(start))) {
            start++;
        }
        if (Character.isHighSurrogate(line.charAt(end - 1))) {
            end--;
        }
        return (start > 0 ? CUT : "") + line.substring(start, end) + (end < line.length() ? CUT : "");
    }


    /** 글을 앞에서부터 {@code limit} 자까지만 남긴다. 글자를 반으로 가르지 않는다. */
    public static String head(String text, int limit) {
        if (text.length() <= limit) {
            return text;
        }
        return text.substring(0, limit > 0 && Character.isHighSurrogate(text.charAt(limit - 1)) ? limit - 1 : limit);
    }


    private static int center(String line, String query, int limit) {
        String lower = line.toLowerCase(Locale.ROOT);
        List<Spot> spots = new ArrayList<>();
        for (String token : KoreanBigramTokenizer.tokens(query)) {
            for (int at = lower.indexOf(token); at >= 0; at = lower.indexOf(token, at + 1)) {
                spots.add(new Spot(at, token));
            }
        }
        spots.sort(Comparator.comparingInt(Spot::at));
        Map<String, Integer> inside = new HashMap<>();
        int first = 0;
        int most = 0;
        int center = 0;
        for (Spot spot : spots) {
            inside.merge(spot.token(), 1, Integer::sum);
            while (spot.at() - spots.get(first).at() >= limit) {
                inside.computeIfPresent(spots.get(first).token(), (token, count) -> count == 1 ? null : count - 1);
                first++;
            }
            if (inside.size() > most) {
                most = inside.size();
                center = (spots.get(first).at() + spot.at()) / 2;
            }
        }
        return Math.min(center, line.length());
    }


    private record Spot(int at, String token) {
    }
}
