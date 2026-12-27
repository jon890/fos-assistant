package com.bifos.assistant.browser.application;

import com.bifos.assistant.browser.domain.BrowserLoginLink;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Target;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 브라우저 서비스의 로그인 동작을 메모리에서 흉내 내는 대역이다. 받은 요청을 동작 차례대로 담고, 답은 검사가 정한 {@link #handler} 가 만든다. 답이 없거나
 * 처리기가 던지면 서비스 클라이언트처럼 {@link IllegalStateException} 으로 실패한다.
 */
public final class FakeLoginLink implements BrowserLoginLink {

    private static final JsonMapper JSON = JsonMapper.builder().build();


    /** 받은 요청 하나다. 요청은 받은 때의 사본이다. */
    public record Call(Action action, String caller, Map<String, Object> request) {
    }


    /** 받은 요청이다. */
    public final List<Call> calls = new CopyOnWriteArrayList<>();
    /** 쿠키를 지운 도메인 목록이다. */
    public final List<List<String>> cleared = new CopyOnWriteArrayList<>();
    /** 동작과 요청으로 답을 만든다. 답은 JSON 으로 옮길 수 있는 값이다. 기본은 모든 동작을 거절한다. */
    public volatile BiFunction<Action, Map<String, Object>, Object> handler = (action, request) -> {
        throw new IllegalStateException("login operation failed");
    };


    @Override
    public JsonNode call(Target target, Action action, String caller, Map<String, ?> request) {
        Map<String, Object> copy = new LinkedHashMap<>(request);
        calls.add(new Call(action, caller, copy));
        Object answer;
        try {
            answer = handler.apply(action, copy);
        } catch (Refused ex) {
            throw ex;
        } catch (RuntimeException ex) {
            throw new IllegalStateException("login operation failed");
        }
        if (answer == null) {
            throw new IllegalStateException("login operation failed");
        }
        return JSON.valueToTree(answer);
    }


    @Override
    public JsonNode fillPicked(Target target, Map<String, ?> request) {
        throw new Refused("page_changed");
    }


    @Override
    public Runnable watch(Target target, String tabId, String mode, String host, Consumer<JsonNode> receive, Runnable lost) {
        throw new IllegalStateException("login subscription failed");
    }


    @Override
    public void clearCookies(Target target, List<String> domains) {
        cleared.add(List.copyOf(domains));
    }


    /** 그 동작의 요청만 차례대로 돌려준다. */
    public List<Map<String, Object>> requests(Action action) {
        return calls.stream().filter(call -> call.action() == action).map(Call::request).toList();
    }


    /**
     * 최상위 문서 하나의 읽기 결과다. {@code form} 은 판정 식의 답, {@code screen} 은 요약 식의 답과 같은 모양이다. 문서 번호는 {@code frameId}, 문서 시각은
     * 판정의 {@code timeOrigin} 을 쓴다.
     */
    public static Map<String, Object> read(String frameId, String url, Map<String, Object> form, Map<String, Object> screen) {
        Map<String, Object> document = Map.of("id", frameId, "url", url, "timeOrigin", form.getOrDefault("timeOrigin", 1.0), "loader", "L" + frameId);
        return Map.of("documents", List.of(document), "frames", List.of(Map.of("frameId", frameId, "form", form, "screen", screen)));
    }
}
