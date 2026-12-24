package com.bifos.assistant.proactive.check.domain;

import com.bifos.assistant.chat.reply.domain.AnswerBlocks;
import com.bifos.assistant.proactive.check.domain.BriefingAnswerEdit.Item;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 브리핑 답을 저장하기 전에 웹 서비스의 로그인 줄과 읽지 못한 줄을 확인하고 빠진 줄을 보탠다(docs/features/proactive/briefing-personalization/design.md 의 「답 고치기(PR3)」).
 *
 * <p>멈춘 일 줄 고치기({@code BriefingStopLines}) 다음에 부른다. 모델이 {@code login} 속성으로 쓴 로그인 안내는 서버도 로그인이 필요하다고 확인한 서비스일 때만 그 자리에
 * 두고 [이어 하기] 번호를 멈춘 일 번호 다음부터 붙인다. 빠진 로그인 안내와 읽지 못한 서비스의 줄은 마지막 줄 목록의 끝에 보탠다. 읽은 서비스는 모델이 고른 대로 둔다.
 * {@code login}, {@code web} 속성과, 서버가 주지 않은 {@code resume} 속성은 저장하기 전에 지운다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class BriefingWebLines {

    /** 모델이 알릴 것이 없을 때 쓰는 답이다. 살펴보기 결과 처리의 값과 같다. */
    private static final String SILENT = "[SILENT]";

    public static final String NEW_BLOCK_TITLE = "웹 서비스";
    public static final String EMPTY_LEAD = "오늘 확인할 것이 있어요.";
    public static final String LOGIN_NOTE = "로그인이 풀려 읽지 못했어요";
    public static final String FAILED_NOTE = "읽지 못했어요";
    private static final String LOGIN = "login";
    private static final String WEB = "web";
    private static final String RESUME = "resume";
    private static final String VALUE = "value";
    private static final String NOTE = "note";


    /** 서비스 하나의 끝이다. */
    public enum End {
        READ,
        LOGIN,
        FAILED
    }

    /**
     * 웹 서비스 하나의 결과다.
     *
     * @param id 항목 번호. 모델이 줄의 {@code web} 속성에 적는다
     * @param name 사용자에게 보이는 이름
     * @param note 읽지 못한 까닭 글. 읽지 못했을 때만 쓴다
     */
    public record Service(String id, String name, End end, String note) {
    }

    /**
     * 답에 둔 로그인 줄이다.
     *
     * @param resumeId 그 줄의 {@code resume} 번호
     * @param webId 웹 서비스의 항목 번호
     */
    public record Login(String resumeId, String webId) {
    }

    /**
     * 고친 결과다.
     *
     * @param answer 고친 답
     * @param logins 답에 둔 로그인 줄. 서비스 설정 순서다
     * @param added 로그인 줄이나 읽지 못한 줄을 하나라도 두었는가. 빈 답이어도 대화에 남긴다
     */
    public record Applied(String answer, List<Login> logins, boolean added) {
    }


    /**
     * @param output 멈춘 일 줄까지 고친 답. 비었거나 {@code [SILENT]} 일 수 있다
     * @param services 그 브리핑의 웹 서비스 전부와 결과. 설정 순서다
     * @param stopIds 멈춘 일 번호. 로그인 줄의 번호는 이 수 다음부터 센다
     * @param pluginFallback 빈 답에 붙일 플러그인 줄 글. 없으면 빈 글이다
     */
    public static Applied apply(String output, List<Service> services, List<String> stopIds, String pluginFallback) {
        Map<String, Service> byId = new LinkedHashMap<>();
        Map<String, String> resumeIds = new LinkedHashMap<>();
        for (Service service : services) {
            byId.put(service.id(), service);
            if (service.end() == End.LOGIN) {
                resumeIds.put(service.id(), "r" + (stopIds.size() + resumeIds.size() + 1));
            }
        }
        List<Login> logins = resumeIds.entrySet().stream().map(entry -> new Login(entry.getValue(), entry.getKey())).toList();
        String answer = output == null ? "" : output.strip();
        if (answer.isEmpty() || SILENT.equals(answer)) {
            List<String> lines = missingLines(services, resumeIds, Set.of());
            if (lines.isEmpty()) {
                return new Applied(answer, List.of(), false);
            }
            String fallback = pluginFallback == null || pluginFallback.isBlank() ? "" : "\n\n" + pluginFallback;
            return new Applied(EMPTY_LEAD + "\n\n" + BriefingAnswerEdit.newBlocks(lines, NEW_BLOCK_TITLE) + fallback, logins, true);
        }
        Set<String> written = new HashSet<>();
        Set<String> stops = new HashSet<>(stopIds);
        BriefingAnswerEdit edit = new BriefingAnswerEdit(answer, item -> prepared(item, stops, byId));
        edit.each((item, listed) -> {
            if (stops.contains(item.get(RESUME))) {
                return item.without(LOGIN, WEB);
            }
            String login = item.get(LOGIN);
            if (login != null) {
                // 확인하지 못한 안내, 영수증 모양 블록의 안내, 같은 서비스의 둘째 안내는 지운다
                return resumeIds.containsKey(login) && listed && written.add(login)
                    ? item.without(LOGIN, WEB).with(RESUME, resumeIds.get(login))
                    : null;
            }
            Service read = byId.get(item.get(WEB));
            if (read != null && read.end() != End.LOGIN) {
                written.add(read.id());
            }
            // 모델이 지어낸 [이어 하기] 번호가 로그인 줄의 번호와 겹치지 않게 지운다
            return item.without(WEB, RESUME);
        });
        List<String> missing = missingLines(services, resumeIds, written);
        return new Applied(edit.finish(missing, NEW_BLOCK_TITLE), logins, !logins.isEmpty() || !missing.isEmpty());
    }


    /** 확인한 로그인 안내의 값 칸을 빼고 이름을 등록한 서비스 이름으로 둔다. 모델이 쓴 설명은 비었을 때만 채운다. */
    private static Item prepared(Item item, Set<String> stops, Map<String, Service> byId) {
        Service service = stops.contains(item.get(RESUME)) ? null : byId.get(item.get(LOGIN));
        if (service == null || service.end() != End.LOGIN) {
            return item;
        }
        Item named = item.without(VALUE).named(BriefingAnswerEdit.limited(service.name(), AnswerBlocks.MAX_LABEL));
        return named.blank(NOTE) ? named.with(NOTE, LOGIN_NOTE) : named;
    }


    /** 모델이 쓰지 않은 서비스의 정해 둔 줄이다. 로그인 줄이 읽지 못한 줄보다 먼저다. */
    private static List<String> missingLines(List<Service> services, Map<String, String> resumeIds, Set<String> written) {
        List<String> logins = new ArrayList<>();
        List<String> failed = new ArrayList<>();
        for (Service service : services) {
            if (written.contains(service.id())) {
                continue;
            }
            if (service.end() == End.LOGIN) {
                logins.add(line("🔑", LOGIN_NOTE, service).with(RESUME, resumeIds.get(service.id())).line());
            } else if (service.end() == End.FAILED) {
                failed.add(line("⚠️", service.note() == null || service.note().isBlank() ? FAILED_NOTE : service.note(), service).line());
            }
        }
        logins.addAll(failed);
        return logins;
    }


    private static Item line(String emoji, String note, Service service) {
        return new Item(Map.of(), "").with("emoji", emoji).with(NOTE, BriefingAnswerEdit.limited(note, AnswerBlocks.MAX_NOTE))
            .named(BriefingAnswerEdit.limited(service.name(), AnswerBlocks.MAX_LABEL));
    }
}
