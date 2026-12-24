package com.bifos.assistant.browser.loginattempt.domain;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * 한 일이 사이트마다 자동 로그인을 어디까지 했는지다(docs/features/browser/browser-per-subtask/design.md 의 「로그인과 화면」). 처음 한 번 자동으로 로그인하고,
 * 성공한 로그인이 풀리면 한 번만 더 한다. 실패했거나 결과를 모르면 사람에게 카드로 부탁한다. 사이트의 등록 도메인과 단계, 시도 식별자만 담는다.
 */
public record WorkLoginLog(Map<String, Entry> sites) {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final TypeReference<Map<String, Entry>> SHAPE = new TypeReference<>() {
    };


    /** 자동 로그인의 단계다. */
    public enum Step {
        /** 값을 넣는 중이다. 서버가 그사이 다시 떴으면 결과를 모른다 */
        TRYING,
        /** 로그인했다 */
        DONE,
        /** 끝내지 못해 카드로 넘겼다 */
        CARD
    }

    /**
     * 사이트 하나의 단계다.
     *
     * @param attempt 마지막 시도의 식별자. 늦게 온 결과를 거른다
     * @param again 풀린 로그인을 다시 하는 시도까지 썼는가
     */
    public record Entry(Step step, String attempt, boolean again) {
    }


    /** 읽지 못한 글은 모든 사이트를 카드로 넘기도록 비워 두지 않고 예외로 알린다. */
    public static WorkLoginLog parse(String json) {
        if (json == null || json.isBlank()) {
            return new WorkLoginLog(Map.of());
        }
        try {
            return new WorkLoginLog(JSON.readValue(json, SHAPE));
        } catch (JacksonException ex) {
            throw new IllegalStateException("work login log is not readable");
        }
    }


    public String toJson() {
        return JSON.writeValueAsString(sites);
    }


    /** 이 사이트에 자동으로 로그인해도 되는가. */
    public boolean allows(String site) {
        Entry entry = sites.get(site);
        return entry == null || (entry.step() == Step.DONE && !entry.again());
    }


    /** 시도를 시작한다. 이미 기회를 썼으면 비어 있다. */
    public Optional<WorkLoginLog> begin(String site, String attempt) {
        return allows(site) ? Optional.of(with(site, new Entry(Step.TRYING, attempt, sites.containsKey(site)))) : Optional.empty();
    }


    /** 그 시도의 결과를 적는다. 다른 시도가 진행 중이면 비어 있다. */
    public Optional<WorkLoginLog> finish(String site, String attempt, boolean done) {
        Entry entry = sites.get(site);
        if (entry == null || entry.step() != Step.TRYING || !entry.attempt().equals(attempt)) {
            return Optional.empty();
        }
        return Optional.of(with(site, new Entry(done ? Step.DONE : Step.CARD, attempt, entry.again())));
    }


    /** 값을 넣지 않고 끝난 시도다. 쓰지 않은 기회를 돌려준다. */
    public Optional<WorkLoginLog> undo(String site, String attempt) {
        Entry entry = sites.get(site);
        if (entry == null || entry.step() != Step.TRYING || !entry.attempt().equals(attempt)) {
            return Optional.empty();
        }
        if (entry.again()) {
            return Optional.of(with(site, new Entry(Step.DONE, attempt, false)));
        }
        Map<String, Entry> next = new LinkedHashMap<>(sites);
        next.remove(site);
        return Optional.of(new WorkLoginLog(next));
    }


    private WorkLoginLog with(String site, Entry entry) {
        Map<String, Entry> next = new LinkedHashMap<>(sites);
        next.put(site, entry);
        return new WorkLoginLog(next);
    }
}
