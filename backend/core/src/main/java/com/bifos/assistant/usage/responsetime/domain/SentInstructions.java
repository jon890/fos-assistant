package com.bifos.assistant.usage.responsetime.domain;

import com.bifos.assistant.shared.util.Sha256;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 런타임에 실제로 보낸 지침 전체의 지문과 절별 글자 수다. 지침은 개인 기억을 담을 수 있어 본문과 모르는 제목은 담지 않는다.
 *
 * @param hash 전체 글의 {@link Sha256#hex16}
 * @param chars 전체 글자 수. 절별 글자 수의 합과 같다
 * @param sections 보낸 순서의 절
 */
public record SentInstructions(String hash, long chars, List<Section> sections) {


    /** 아는 제목보다 앞에 온 글의 절 이름이다. */
    static final String OTHER = "OTHER";

    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** 절 하나다. {@code key} 는 코드가 정한 이름이고 {@code chars} 는 제목과 뒤따르는 빈 줄까지 센 글자 수다. */
    public record Section(String key, long chars) {
    }


    public SentInstructions {
        sections = List.copyOf(sections);
    }


    /**
     * 보낸 글을 아는 제목 줄에서 나눠 센다. 제목은 글의 처음이나 빈 줄 바로 뒤에 온 것만 본다. 모르는 제목과 제목 없이 덧붙은 글은 바로 앞 절에 든다.
     *
     * @param text 런타임에 보낸 지침 전체
     * @param headings 제목 줄에서 절 이름으로의 표
     */
    public static SentInstructions of(String text, Map<String, String> headings) {
        Map<String, Long> sizes = new LinkedHashMap<>();
        String key = OTHER;
        int from = 0;
        int line = 0;
        while (line < text.length()) {
            int newline = text.indexOf('\n', line);
            int end = newline < 0 ? text.length() : newline;
            String found = line == 0 || text.startsWith("\n\n", line - 2) ? headings.get(text.substring(line, end)) : null;
            if (found != null) {
                add(sizes, key, line - from);
                key = found;
                from = line;
            }
            line = end + 1;
        }
        add(sizes, key, text.length() - from);
        return new SentInstructions(Sha256.hex16(text), text.length(),
            sizes.entrySet().stream().map(entry -> new Section(entry.getKey(), entry.getValue())).toList());
    }


    private static void add(Map<String, Long> sizes, String key, int chars) {
        if (chars > 0) {
            sizes.merge(key, (long)chars, Long::sum);
        }
    }


    /** 저장할 JSON 글들이다. 하나가 {@code limit} 자를 넘지 않게 절을 차례로 나눠 담고 지문과 전체 글자 수는 모든 글에 적는다. */
    public List<String> details(int limit) {
        String head = "{\"hash\":\"" + hash + "\",\"chars\":" + chars + ",\"sections\":[";
        List<String> details = new ArrayList<>();
        List<String> items = new ArrayList<>();
        int length = head.length() + 2;
        for (Section section : sections) {
            String item = "[\"" + section.key() + "\"," + section.chars() + "]";
            if (!items.isEmpty() && length + item.length() + 1 > limit) {
                details.add(head + String.join(",", items) + "]}");
                items.clear();
                length = head.length() + 2;
            }
            items.add(item);
            length += item.length() + 1;
        }
        details.add(head + String.join(",", items) + "]}");
        return details;
    }


    /** {@link #details} 로 적은 글들을 적은 순서대로 받아 되돌린다. 비어 있으면 null 이다. */
    public static SentInstructions parse(List<String> details) {
        if (details.isEmpty()) {
            return null;
        }
        List<Section> sections = new ArrayList<>();
        JsonNode node = null;
        for (String detail : details) {
            node = JSON.readTree(detail);
            for (JsonNode item : node.path("sections")) {
                sections.add(new Section(item.get(0).asString(), item.get(1).asLong()));
            }
        }
        return new SentInstructions(node.path("hash").asString(), node.path("chars").asLong(), sections);
    }
}
