package com.bifos.assistant.browser.login.application.dto;

import com.bifos.assistant.browser.login.domain.LoginMethod;
import com.bifos.assistant.browser.login.domain.SavedLoginHistory;
import com.bifos.assistant.browser.login.domain.type.SavedLoginKind;
import com.bifos.assistant.browser.login.domain.type.SavedLoginSafety;
import com.bifos.assistant.browser.login.domain.type.SavedLoginStatus;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * 「저장한 로그인」 목록이다(docs/features/browser/in-chat-login/design.md 의 「PR2 목록 API」). 비밀번호는 없다.
 *
 * @param available 설정 값이 켜져 있고 KEK 를 쓸 수 있는가. 거짓이면 화면이 「지금은 저장한 로그인을 쓰지 않아요」 를 보인다
 * @param items 값이나 로그인 방식이 있는 줄
 * @param deleted 값과 방식을 지운 줄. 스위치와 기록을 보이고, 쿠키 삭제가 대기 중이면 다시 지울 수 있다
 */
public record SavedLoginList(boolean available, List<Item> items, List<Deleted> deleted) {

    /**
     * 값이나 로그인 방식이 있는 줄 하나다.
     *
     * @param kind 줄의 종류. 스위치와 끊기 요청에 그대로 돌려보낸다
     * @param username 아이디. 풀지 못했거나 방식만 있는 줄, 간편인증 줄이면 빈 글이다
     * @param method 기록한 로그인 방식. 없으면 null 이다. 스위치가 꺼진 줄의 방식은 쓰지 않지만 보인다
     * @param identity 간편인증 줄에 보일 본인 정보. 로그인 줄이거나 풀지 못했으면 null 이다
     * @param guide 펼쳤을 때 보일 설명. 목록을 다 합친 뒤 붙이므로 그 전에는 null 이다
     */
    public record Item(
        String site,
        String siteName,
        SavedLoginKind kind,
        String username,
        Instant savedAt,
        Instant lastUsedAt,
        SavedLoginStatus status,
        boolean enabled,
        List<History> history,
        LoginMethod method,
        Identity identity,
        Guide guide) {

        /** 설명을 붙이기 전의 줄이다. */
        public Item(String site, String siteName, SavedLoginKind kind, String username, Instant savedAt, Instant lastUsedAt, SavedLoginStatus status,
            boolean enabled, List<History> history, LoginMethod method, Identity identity) {
            this(site, siteName, kind, username, savedAt, lastUsedAt, status, enabled, history, method, identity, null);
        }


        /** 설명을 붙이기 전의 로그인 줄이다. */
        public Item(String site, String siteName, String username, Instant savedAt, Instant lastUsedAt, SavedLoginStatus status, boolean enabled,
            List<History> history, LoginMethod method) {
            this(site, siteName, SavedLoginKind.LOGIN, username, savedAt, lastUsedAt, status, enabled, history, method, null);
        }


        public Item withGuide(Guide value) {
            return new Item(site, siteName, kind, username, savedAt, lastUsedAt, status, enabled, history, method, identity, value);
        }
    }

    /**
     * 저장한 로그인 줄을 펼쳤을 때 보일 설명이다(docs/features/connectors/connection-guide/design.md 의 「계약」).
     *
     * @param abilities 할 수 있는 일. 비지 않는다
     * @param notices 작업 지식 {@code terms} 절의 첫 줄. 없으면 빈 목록이다
     * @param safety 안전하게 지키는 방법. 화면에 보일 차례다
     */
    public record Guide(List<Ability> abilities, List<String> notices, List<SafetyLine> safety) {

        public Guide {
            abilities = List.copyOf(abilities);
            notices = List.copyOf(notices);
            safety = List.copyOf(safety);
        }
    }

    /**
     * 할 수 있는 일 한 덩어리다.
     *
     * @param name 작업 지식 제목. 서버의 공통 글이면 null 이다
     * @param text {@code name} 이 있으면 관리자가 쓴 Markdown, 없으면 서버의 공통 글이다
     */
    public record Ability(String name, String text) {
    }

    /** 안전 줄 하나다. 화면은 {@code text} 만 그리고 {@code id} 는 테스트와 순서 유지에 쓴다. */
    public record SafetyLine(SavedLoginSafety id, String text) {
    }

    /**
     * 간편인증 줄에 보이는 본인 정보다. 주민등록번호 뒷자리, 생년월일, 성별 숫자는 어느 응답에도 없다(chat-service-connection 설계 「PR8 본인 정보 저장」).
     *
     * @param name 이름. 저장하지 않았으면 빈 글이다
     * @param phoneLast4 휴대폰 번호의 뒤 네 자리. 저장하지 않았으면 빈 글이다
     * @param app 고른 인증 앱의 화면 이름
     */
    public record Identity(String name, String phoneLast4, String app) {
    }

    /**
     * 지운 줄 하나다.
     *
     * @param cookieClearPending 브라우저 쿠키 삭제가 아직 끝나지 않았는가. 참이면 화면이 다시 지우기를 보인다
     */
    public record Deleted(String site, String siteName, SavedLoginKind kind, boolean enabled, List<History> history, boolean cookieClearPending) {

        /** 로그인 줄이다. */
        public Deleted(String site, String siteName, boolean enabled, List<History> history, boolean cookieClearPending) {
            this(site, siteName, SavedLoginKind.LOGIN, enabled, history, cookieClearPending);
        }
    }

    /**
     * 기록 한 항목이다. 같은 날 같은 종류와 까닭의 사건은 {@code count} 로 묶인다.
     *
     * @param kind {@code SavedLoginEvent} 의 이름
     * @param result 고정 까닭 코드(소문자). 까닭이 없는 종류는 비어 있다
     */
    public record History(LocalDate day, String kind, String result, int count, Instant lastAt) {

        /** 목록에 보일 기록이다. 마지막 사건이 늦은 것부터다. */
        public static List<History> of(SavedLoginHistory history, Instant now) {
            return history.pruned(now).days().stream()
                .map(day -> new History(day.day(), day.kind().name(), day.result() == null ? null : day.result().code(), day.count(), day.lastAt()))
                .toList();
        }
    }
}
