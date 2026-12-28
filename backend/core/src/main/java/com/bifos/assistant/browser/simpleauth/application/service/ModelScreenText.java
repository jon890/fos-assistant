package com.bifos.assistant.browser.simpleauth.application.service;

import com.bifos.assistant.browser.application.dto.PageLinks;
import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.simpleauth.application.HeldIdentities;
import com.bifos.assistant.browser.simpleauth.domain.ChoiceNames;
import java.net.URI;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * 모델에 보내는 화면 글에서 간편인증으로 넣은 본인 정보를 가린다. 사이트가 넣은 값을 화면에 되보일 수 있어서다. 화면 도구의 답은 비서에게 나가는 한곳에서, 돈 단추 판단의
 * 입력은 만들 때 여기를 지난다. 도구마다 따로 가리지 않는다.
 */
@Service
@RequiredArgsConstructor
public class ModelScreenText {

    /** 값이 주소인 칸이다. 주소는 가운데서 자르지 않고 주므로 끝에서 끊긴 값은 찾지 않는다. */
    private static final Set<String> ADDRESSES = Set.of(PageLinks.URL, PageRead.HREF, PageRead.DESTINATION);
    private static final Set<String> CHOICE_STATE = Set.of("checked", "selected", "pressed", "disabled", "readonly", "pressable", "blocked_by",
        "expanded", "value", "value_present", "value_empty", "value_truncated", "value_redacted", "href", "free_click", "was");
    private static final JsonMapper JSON = JsonMapper.builder().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private final HeldIdentities identities;


    /** 도구 결과의 글을 가린다. 넣은 적이 없으면 그대로다. 안에 든 JSON 은 값마다 가린다. 통째로 가리면 칸의 경계에 걸친 글이 JSON 을 깨뜨린다. */
    public String result(Long userId, String text) {
        int from = text.indexOf('{');
        int to = text.lastIndexOf('}') + 1;
        if (!identities.any(userId) || from < 0 || to <= from) {
            return masked(text, userId);
        }
        try {
            String body = JSON.writeValueAsString(value(JSON.readValue(text.substring(from, to), Object.class), userId, null));
            return masked(text.substring(0, from), userId) + body + masked(text.substring(to), userId);
        } catch (JacksonException ex) {
            return masked(text, userId);
        }
    }


    /** 화면에서 읽은 글 하나를 가린다. JSON 으로 감싸기 전의 글을 받는다. */
    public String text(Long userId, String text) {
        return text(userId, null, text);
    }


    public String text(Long userId, String host, String text) {
        return text == null || !identities.any(userId) ? text : masked(text, userId, host, true, 0, text.length());
    }


    /**
     * 나눠 읽은 글의 한 조각을 가린다. 나눈 자리에 걸린 값도 앞뒤 글을 이어 찾는다.
     *
     * @param before 조각 바로 앞의 글
     * @param after 조각 바로 뒤의 글
     */
    public String part(Long userId, String before, String part, String after) {
        return part(userId, null, before, part, after);
    }


    public String part(Long userId, String host, String before, String part, String after) {
        if (!identities.any(userId)) {
            return part;
        }
        return masked(before + part + after, userId, host, after.isEmpty(), before.length(), before.length() + part.length());
    }


    private Object value(Object value, Long userId, String host) {
        return switch (value) {
            case Map<?, ?> map -> {
                Map<Object, Object> copied = new LinkedHashMap<>();
                String pageHost = map.get("site") instanceof String site ? site : host;
                ChoiceRows choices = map.get("elements") instanceof List<?> rows ? choices(userId, pageHost, rows) : ChoiceRows.EMPTY;
                map.forEach((key, each) -> {
                    Object shown;
                    if ("elements".equals(key) && each instanceof List<?> rows && !choices.withheld().isEmpty()) {
                        shown = rows.stream().map(row -> choiceRow(row, userId, pageHost, choices)).toList();
                    } else if (ADDRESSES.contains(key) && each instanceof String url) {
                        shown = masked(url, userId, addressHost(url), false, 0, url.length());
                    } else if (each instanceof String text && choices.changed() != null) {
                        shown = text(userId, pageHost, choices.changed().matcher(text).replaceAll(" " + LoginScreenDigest.MASK + " ").strip());
                    } else {
                        shown = value(each, userId, pageHost);
                    }
                    copied.put(key, shown);
                });
                yield copied;
            }
            case List<?> list -> list.stream().map(each -> value(each, userId, host)).toList();
            case String text -> text(userId, host, text);
            case null, default -> value;
        };
    }


    /** 화면으로 내보낸 이름과 현재 이름이 일치할 때만 저장값을 넣게 한다. 긴 응답은 실제로 전달된 범위가 불분명하다. */
    public void rememberChoiceView(Long userId, Long executionId, String tab, String host, PageLinks links, boolean fits) {
        if (!identities.choiceNames(userId, host).isEmpty()) {
            identities.rememberChoices(userId, executionId, tab, host, fits ? choices(userId, host, links.elements()).shown() : Map.of());
        }
    }


    private record ChoiceRow(String ref, String label, List<String> options) {
    }

    private record ChoiceRows(Map<String, List<String>> shown, Set<String> withheld, @Nullable Pattern changed) {
        private static final ChoiceRows EMPTY = new ChoiceRows(Map.of(), Set.of(), null);
    }


    private ChoiceRows choices(Long userId, String host, List<?> rows) {
        List<List<String>> pairs = identities.choiceNames(userId, host);
        if (pairs.isEmpty()) {
            return ChoiceRows.EMPTY;
        }
        List<ChoiceRow> controls = new ArrayList<>();
        for (Object value : rows) {
            if (value instanceof Map<?, ?> row && row.get("ref") instanceof String ref && row.get("label") instanceof String label) {
                if ("select".equals(row.get("kind")) && row.get("options") instanceof List<?> options) {
                    controls.add(new ChoiceRow(ref, label, options.stream().filter(String.class::isInstance).map(String.class::cast).toList()));
                } else if ("button".equals(row.get("kind")) || "option".equals(row.get("kind")) || Boolean.TRUE.equals(row.get("radio"))) {
                    controls.add(new ChoiceRow(ref, label, List.of()));
                }
            }
        }
        Map<String, List<String>> shown = new HashMap<>();
        Set<String> withheld = new HashSet<>();
        Set<String> changedNames = new HashSet<>();
        List<String> labels = controls.stream().filter(row -> row.options().isEmpty()).map(ChoiceRow::label).toList();
        for (List<String> pair : pairs) {
            ChoiceNames single = ChoiceNames.of(pair, labels);
            List<ChoiceRow> matched = new ArrayList<>();
            for (ChoiceRow row : controls) {
                boolean list = !row.options().isEmpty();
                List<String> texts = list ? row.options() : List.of(row.label());
                ChoiceNames names = list ? ChoiceNames.of(pair, texts) : single;
                if (list ? !names.allIn(texts) : !names.matches(row.label())) {
                    continue;
                }
                matched.add(row);
                withheld.add(row.ref());
                texts.stream().filter(text -> names.matches(text) && !pair.contains(text)).forEach(changedNames::add);
                if (texts.containsAll(pair) && pair.stream().allMatch(name -> name.equals(text(userId, name)))) {
                    shown.put(row.ref(), pair);
                }
            }
            var exact = matched.stream().filter(row -> row.options().isEmpty() && pair.contains(row.label()) && row.label().equals(text(userId, row.label())))
                .collect(Collectors.groupingBy(row -> row.ref().split("e", 2)[0]));
            exact.values().stream().filter(group -> group.size() == pair.size() && group.stream().map(ChoiceRow::label).distinct().count() == pair.size())
                .forEach(group -> group.forEach(row -> shown.put(row.ref(), List.of(row.label()))));
        }
        if (changedNames.isEmpty()) {
            return new ChoiceRows(shown, withheld, null);
        }
        // 본문은 이름만 먼저 가려져 "[입력한 값] 선택됨" 으로 올 수 있어 그 꼴도 함께 찾는다
        Set<String> written = new HashSet<>(Set.of(LoginScreenDigest.MASK));
        pairs.forEach(written::addAll);
        changedNames.forEach(name -> written.addAll(List.of(name, text(userId, host, name))));
        return new ChoiceRows(shown, withheld, ChoiceNames.run(written));
    }


    private Object choiceRow(Object value, Long userId, String host, ChoiceRows choices) {
        if (!(value instanceof Map<?, ?> row) || !(row.get("ref") instanceof String ref) || !choices.withheld().contains(ref)) {
            return value(value, userId, host);
        }
        Map<Object, Object> shown = new LinkedHashMap<>();
        List<String> visible = choices.shown().getOrDefault(ref, List.of());
        row.forEach((key, each) -> {
            if (CHOICE_STATE.contains(key)) {
                return;
            }
            if ("label".equals(key)) {
                shown.put(key, visible.contains(each) ? each : "select".equals(row.get("kind")) && !visible.isEmpty() ? text(userId, host, each.toString()) : LoginScreenDigest.MASK);
            } else if ("options".equals(key)) {
                shown.put(key, visible);
            } else if ("ref".equals(key)) {
                shown.put(key, ref);
            } else {
                shown.put(key, value(each, userId, host));
            }
        });
        shown.put("value_withheld", true);
        return shown;
    }


    private static String addressHost(String address) {
        try {
            return URI.create(address).getHost();
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }


    private String masked(String text, Long userId) {
        return text(userId, text);
    }


    /** {@code start} 부터 {@code end} 까지를 가려 준다. 그 밖의 글은 값을 찾는 데만 쓴다. */
    private String masked(String text, Long userId, String host, boolean ends, int start, int end) {
        ReadableText readable = ReadableText.of(text);
        List<int[]> spots = identities.spots(userId, host, readable.text(), ends).stream()
            .map(readable::original)
            .sorted(Comparator.comparingInt(spot -> spot[0])).toList();
        StringBuilder masked = new StringBuilder();
        int at = start;
        // 겹친 자리는 하나로 가린다
        int covered = -1;
        for (int[] spot : spots) {
            if (spot[1] <= start || spot[0] >= end) {
                continue;
            }
            if (spot[0] >= covered) {
                masked.append(text, at, Math.max(at, spot[0])).append(LoginScreenDigest.MASK);
            }
            covered = Math.max(covered, spot[1]);
            at = Math.min(end, Math.max(at, covered));
        }
        return masked.append(text, at, end).toString();
    }
}
