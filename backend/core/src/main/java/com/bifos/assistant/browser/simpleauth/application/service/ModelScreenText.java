package com.bifos.assistant.browser.simpleauth.application.service;

import com.bifos.assistant.browser.application.dto.PageLinks;
import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.simpleauth.application.HeldIdentities;
import java.net.URI;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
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
                map.forEach((key, each) -> copied.put(key,
                    ADDRESSES.contains(key) && each instanceof String url ? masked(url, userId, addressHost(url), false, 0, url.length()) : value(each, userId, pageHost)));
                yield copied;
            }
            case List<?> list -> list.stream().map(each -> value(each, userId, host)).toList();
            case String text -> text(userId, host, text);
            case null, default -> value;
        };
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
