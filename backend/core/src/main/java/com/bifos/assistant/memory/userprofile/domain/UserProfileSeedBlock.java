package com.bifos.assistant.memory.userprofile.domain;

import com.bifos.assistant.memory.profilehold.domain.MemoryProfileHold.Segment;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.Dates;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.Place;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.Tone;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.Work;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 처음 나누기와 다시 나누기 실행의 마지막 답 끝 {@code <profile-seed>} 블록을 읽는다. 뜻은 {@code docs/features/memory/user-profile/design.md} 의
 * 「처음 나누기(PR2)」 1, 2단계가 갖는다.
 *
 * <p>블록은 칸 내용이 있는 기억만 담는 JSON 배열이다. 원소마다 번호({@code id}), revision, 구절({@code quotes}: 칸 키와 본문에서 그대로 옮긴 글), 칸
 * 값({@code values}), 칸 구절을 뺀 제목({@code title})과 요약({@code summary})이다. 글자 위치는 받지 않는다. 번호가 없는 원소는 다시 볼 수 없어 버린다. 번호가
 * 있는데 모양이 틀린 원소는 {@link Item#malformed()} 로 남겨 다시 본다. 칸 값을 읽지 못하면 그 칸을 {@link Item#badValues()} 에 넣는다. 값 검사는
 * {@link UserProfileValues} 가 한다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class UserProfileSeedBlock {

    public static final String OPEN_TAG = "<profile-seed>";
    public static final String CLOSE_TAG = "</profile-seed>";

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Pattern FORMAT_CHARS = Pattern.compile("\\p{Cf}+");


    /** 블록을 읽지 못한 까닭이다. 실행 줄에 남는 {@code CheckInvalidReason} 과 이름이 같다. */
    public enum Invalid {
        /** 답이 비었다. */
        EMPTY_ANSWER,
        /** 닫는 태그가 없거나 그 앞에 여는 태그가 없다. */
        NO_BLOCK,
        /** 태그 사이가 JSON 배열 하나가 아니다. */
        NOT_JSON
    }

    /**
     * 구절 하나다.
     *
     * @param field 칸 키
     * @param text 본문에서 그대로 옮긴 글
     */
    public record Quote(String field, String text) {
    }

    /**
     * 기억 하나의 결과다.
     *
     * @param malformed 모양이 틀려 이번에 받지 않는다
     * @param values 읽은 칸 값. 아직 검사하지 않았다
     * @param badValues 값이 있지만 읽지 못한 칸
     */
    public record Item(Long id, Integer revision, List<Quote> quotes, Map<UserProfileField, Object> values,
        Set<UserProfileField> badValues, String title, String summary, boolean malformed) {

        public Item {
            quotes = quotes == null ? List.of() : List.copyOf(quotes);
            values = values == null ? Map.of() : Map.copyOf(values);
            badValues = badValues == null ? Set.of() : Set.copyOf(badValues);
        }
    }

    /**
     * 읽은 결과다.
     *
     * @param invalid 블록을 읽지 못한 까닭. 읽었으면 null
     */
    public record Read(Invalid invalid, List<Item> items) {

        public Read {
            items = List.copyOf(items);
        }
    }


    /** 마지막 블록을 읽는다. 블록 사이가 코드 펜스로 감싸여 있으면 펜스를 뗀다. */
    public static Read read(String answer) {
        if (answer == null || answer.isBlank()) {
            return new Read(Invalid.EMPTY_ANSWER, List.of());
        }
        String text = FORMAT_CHARS.matcher(answer).replaceAll("");
        int close = text.lastIndexOf(CLOSE_TAG);
        int open = close < 0 ? -1 : text.lastIndexOf(OPEN_TAG, close);
        if (open < 0) {
            return new Read(Invalid.NO_BLOCK, List.of());
        }
        JsonNode root = arrayOf(text.substring(open + OPEN_TAG.length(), close));
        if (root == null) {
            return new Read(Invalid.NOT_JSON, List.of());
        }
        List<Item> items = new ArrayList<>();
        for (JsonNode node : root) {
            if (node != null && node.isObject() && node.path("id").isIntegralNumber()) {
                items.add(item(node));
            }
        }
        return new Read(null, items);
    }


    /**
     * 구절을 본문에서 앞에서부터 찾아 조각으로 자른다. 구절마다 앞 구절 뒤에서 처음 나오는 자리를 쓰므로 구간은 겹치지 않는다. 찾지 못한 구절이 있으면 null 이다.
     * 블록을 읽을 때 서식 문자(ZWJ 같은 {@code \p{Cf}})를 지우고 모델도 그 문자를 빼고 옮길 수 있어, 그대로 찾지 못하면 서식 문자를 빼고 비교해 찾는다. 조각의 글은
     * 늘 본문에서 자르므로 조각을 차례대로 이으면 본문이다.
     */
    public static List<Segment> cut(String content, List<Quote> quotes) {
        List<Segment> segments = new ArrayList<>();
        int at = 0;
        for (Quote quote : quotes) {
            int[] found = find(content, quote.text(), at);
            if (found == null) {
                return null;
            }
            if (found[0] > at) {
                segments.add(new Segment(null, content.substring(at, found[0])));
            }
            segments.add(new Segment(quote.field(), content.substring(found[0], found[1])));
            at = found[1];
        }
        if (at < content.length()) {
            segments.add(new Segment(null, content.substring(at)));
        }
        return segments;
    }


    /** 본문의 {@code from} 뒤에서 구절이 처음 나오는 [시작, 끝) 이다. 그대로 없으면 서식 문자를 빼고 찾는다. 서식 문자뿐인 구절이거나 없으면 null 이다. */
    private static int[] find(String content, String quote, int from) {
        String target = FORMAT_CHARS.matcher(quote).replaceAll("");
        if (target.isEmpty()) {
            return null;
        }
        int exact = content.indexOf(quote, from);
        if (exact >= 0) {
            return new int[] {exact, exact + quote.length()};
        }
        StringBuilder bare = new StringBuilder();
        List<Integer> origin = new ArrayList<>();
        for (int i = from; i < content.length();) {
            int point = content.codePointAt(i);
            int width = Character.charCount(point);
            if (Character.getType(point) != Character.FORMAT) {
                for (int k = 0; k < width; k++) {
                    bare.append(content.charAt(i + k));
                    origin.add(i + k);
                }
            }
            i += width;
        }
        int start = bare.indexOf(target);
        if (start < 0) {
            return null;
        }
        return new int[] {origin.get(start), origin.get(start + target.length() - 1) + 1};
    }


    /** 이어진 나머지 조각을 하나로 잇는다. */
    public static List<Segment> merged(List<Segment> segments) {
        List<Segment> result = new ArrayList<>();
        for (Segment segment : segments) {
            if (segment.text().isEmpty()) {
                continue;
            }
            if (segment.field() == null && !result.isEmpty() && result.getLast().field() == null) {
                result.set(result.size() - 1, new Segment(null, result.getLast().text() + segment.text()));
            } else {
                result.add(segment);
            }
        }
        return List.copyOf(result);
    }


    private static Item item(JsonNode node) {
        Long id = node.get("id").asLong();
        JsonNode revisionNode = node.get("revision");
        Integer revision = revisionNode != null && revisionNode.isIntegralNumber() ? revisionNode.asInt() : null;
        String title = text(node.get("title"));
        String summary = text(node.get("summary"));
        JsonNode quotesNode = node.get("quotes");
        if (revision == null || quotesNode == null || !quotesNode.isArray()) {
            return new Item(id, revision, List.of(), Map.of(), Set.of(), title, summary, true);
        }
        List<Quote> quotes = new ArrayList<>();
        for (JsonNode quote : quotesNode) {
            String field = text(quote.get("field"));
            JsonNode body = quote.get("text");
            if (field == null || UserProfileField.ofKey(field).isEmpty() || body == null || !body.isString() || body.asString().isEmpty()) {
                return new Item(id, revision, List.of(), Map.of(), Set.of(), title, summary, true);
            }
            quotes.add(new Quote(field, body.asString()));
        }
        Map<UserProfileField, Object> values = new EnumMap<>(UserProfileField.class);
        Set<UserProfileField> bad = EnumSet.noneOf(UserProfileField.class);
        JsonNode valuesNode = node.path("values");
        for (UserProfileField field : UserProfileField.values()) {
            JsonNode value = valuesNode.get(field.key());
            if (value == null || value.isNull()) {
                continue;
            }
            try {
                values.put(field, valueOf(field, value));
            } catch (JacksonException | IllegalArgumentException | ClassCastException ex) {
                bad.add(field);
            }
        }
        return new Item(id, revision, quotes, values, bad, title, summary, false);
    }


    private static Object valueOf(UserProfileField field, JsonNode value) {
        return switch (field) {
            case NAME -> {
                if (!value.isString()) {
                    throw new IllegalArgumentException("name is not a string");
                }
                yield value.asString();
            }
            case TONE -> JSON.treeToValue(value, Tone.class);
            case PLACE -> JSON.treeToValue(value, Place.class);
            case DATES -> JSON.treeToValue(value, Dates.class);
            case WORK -> JSON.treeToValue(value, Work.class);
        };
    }


    private static String text(JsonNode node) {
        return node == null || !node.isString() ? null : node.asString().strip();
    }


    /** 블록 사이의 글이 JSON 배열 하나이면 그 배열이다. 감싼 코드 펜스는 뗀다. 아니면 null 이다. */
    private static JsonNode arrayOf(String inner) {
        String body = inner.strip();
        if (body.startsWith("```")) {
            int firstLine = body.indexOf('\n');
            int fence = body.lastIndexOf("```");
            body = firstLine < 0 || fence <= firstLine ? "" : body.substring(firstLine + 1, fence).strip();
        }
        try {
            JsonNode node = JSON.readTree(body);
            return node != null && node.isArray() ? node : null;
        } catch (JacksonException ex) {
            return null;
        }
    }
}
