package com.bifos.assistant.browser.login.domain;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 저장한 방식으로 바로 로그인할 때 해 볼 방식과 그 차례를 정한다(docs/features/browser/in-chat-login/design.md 의 「PR9 저장한 방식으로 바로 로그인」,
 * 스펙 DECISION78, DECISION79, DECISION88, 설계 DECISION46).
 *
 * <p>후보는 그 사이트 줄의 자기 아이디 저장값과, 판단이 찾은 간편 로그인 단추 가운데 저장한 로그인이 있는 제공자다. 그 사이트 줄에 기억한 방식이 있으면 그
 * 제공자는 저장값이 없어도 넣는다(제공자 세션이 남아 있을 수 있다). 어느 경우든 그 제공자 줄이 있고 스위치가 꺼졌으면 넣지 않는다. 차례는 기억한 방식이
 * 먼저, 그다음 줄의 마지막 사용 시각이 늦은 차례이고, 서로 다른 방식마다 한 번, 모두 {@link #MAX_WAYS} 번까지다. 값과 화면 글은 다루지 않는다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class ReloginOrder {

    /** 로그인이 한 번 필요할 때 해 보는 방식의 상한이다(스펙 DECISION88). */
    public static final int MAX_WAYS = 3;


    /**
     * 저장 줄 하나의 값 없는 요약이다.
     *
     * @param enabled 「저장과 자동 다시 로그인」 스위치
     * @param valuesUsable 자기 값을 넣을 수 있는가. 값이 있고 다시 확인 필요가 아니며 1시간 상한 안이다
     * @param method 기억한 방식. 값만 있는 옛 줄은 사이트 자체 아이디이고, 없으면 null 이다
     * @param lastUsedAt 마지막으로 그 줄로 로그인한 때. 없으면 null 이다
     * @param recentAttempts 최근 1시간의 실제 시도 수
     */
    public record Row(boolean enabled, boolean valuesUsable, LoginMethod method, Instant lastUsedAt, int recentAttempts) {
    }

    /**
     * 해 볼 방식 하나다.
     *
     * @param provider 누를 간편 로그인 단추. 사이트 자체 아이디면 null 이다
     */
    public record Way(LoginMethod.Option provider) {

        /** 사이트 자체 아이디의 저장값을 넣는 방식이다. */
        public static Way site() {
            return new Way(null);
        }


        public boolean siteValues() {
            return provider == null;
        }
    }

    private record Candidate(Way way, boolean remembered, Instant lastUsedAt) {
    }


    /**
     * 해 볼 방식을 차례대로 돌려준다. 그 사이트 줄이 있고 스위치가 꺼졌으면 빈 목록이다.
     *
     * @param siteRow 그 사이트 줄. 없으면 null 이다
     * @param fieldsChosen 판단이 아이디나 비밀번호 칸을 골랐는가
     * @param buttons 판단이 찾은 간편 로그인 단추. {@code site} 가 제공자 등록 도메인이다
     * @param providerRows 제공자 등록 도메인마다의 줄. 줄이 없는 제공자는 빠져 있다
     * @param blockedSite 로그인 화면 주소가 공개 웹 주소가 아닌가
     */
    public static List<Way> order(Row siteRow, boolean fieldsChosen, List<LoginMethod.Option> buttons, Map<String, Row> providerRows,
        Predicate<String> blockedSite) {
        if (siteRow != null && !siteRow.enabled()) {
            return List.of();
        }
        LoginMethod known = siteRow == null ? null : siteRow.method();
        List<Candidate> candidates = new ArrayList<>();
        if (siteRow != null && siteRow.valuesUsable() && fieldsChosen) {
            candidates.add(new Candidate(Way.site(), known != null && known.kind() == LoginMethod.Kind.SITE, siteRow.lastUsedAt()));
        }
        for (LoginMethod.Option button : buttons) {
            boolean seen = candidates.stream().map(Candidate::way).filter(way -> !way.siteValues())
                .anyMatch(way -> way.provider().sameProvider(button.site(), button.label()));
            Row row = button.site() == null ? null : providerRows.get(LoginSites.key(button.site()));
            if (seen || (button.site() != null && blockedSite.test(button.site())) || (row != null && !row.enabled())) {
                continue;
            }
            boolean remembered = remembers(known, button);
            if (remembered || (row != null && row.valuesUsable())) {
                candidates.add(new Candidate(new Way(button), remembered, row == null ? null : row.lastUsedAt()));
            }
        }
        // 정렬은 안정 정렬이라 같은 순위는 사이트 자체 아이디, 화면의 단추 차례를 지킨다
        return candidates.stream()
            .sorted(Comparator.comparing((Candidate candidate) -> !candidate.remembered())
                .thenComparing(Candidate::lastUsedAt, Comparator.nullsLast(Comparator.reverseOrder())))
            .limit(MAX_WAYS)
            .map(Candidate::way)
            .toList();
    }


    /**
     * 그 단추가 사이트 줄에 기억한 간편 로그인과 같은 제공자인가. 둘 다 제공자 등록 도메인이 있으면 그것으로, 등록 도메인 없이 기억한 옛 방식은 글이 같거나
     * 판단이 정한 등록 도메인의 이름표가 기억한 이름과 같은 단추다(설계 DECISION41).
     */
    public static boolean remembers(LoginMethod known, LoginMethod.Option button) {
        if (known == null || known.kind() != LoginMethod.Kind.PROVIDER) {
            return false;
        }
        if (known.sameProvider(button.site(), button.label())) {
            return true;
        }
        return known.providerSite() == null && button.site() != null && LoginSites.name(button.site()).equals(known.name());
    }
}
