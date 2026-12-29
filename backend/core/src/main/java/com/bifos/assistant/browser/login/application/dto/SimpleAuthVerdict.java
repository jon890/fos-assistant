package com.bifos.assistant.browser.login.application.dto;

import com.bifos.assistant.browser.login.domain.SimpleAuthPlan;
import java.util.List;

/**
 * 간편인증 카드 요청의 판정이다(chat-service-connection 설계 「PR8 간편인증 카드」).
 *
 * @param plan 카드로 받을 수 있으면 넣고 누를 요소. 아니면 null 이다
 * @param reason 원격 화면으로 넘기는 판정과 값이 없는 칸 정보, 또는 빠진 고를 칸의 이름표
 * @param toggles 비서가 필수 동의를 고를 칸. {@link Kind#MISSING_AGREE} 에서만 있다
 * @param site 그 화면의 등록 도메인. 읽지 못했으면 빈 글이다
 */
public record SimpleAuthVerdict(Kind kind, SimpleAuthPlan plan, String site, String reason, List<SimpleAuthToggle> toggles) {


    public static final String GENDER_CONTROL_UNSUPPORTED = "gender_control_unsupported";
    public static final String GENDER_CHOICES_HIDDEN = "gender_choices_hidden";

    public SimpleAuthVerdict {
        toggles = List.copyOf(toggles);
    }


    public SimpleAuthVerdict(Kind kind, SimpleAuthPlan plan, String site, String reason) {
        this(kind, plan, site, reason, List.of());
    }


    public enum Kind {
        /** 카드로 받는다. */
        CARD,
        /** 화면에 카드가 받지 못하는 칸이 있다. {@code reason} 이 그 까닭이고 비서가 직접 인계하거나 다른 길을 고른다. */
        UNSUPPORTED,
        /** 화면에 있는 고를 칸을 비서가 적지 않았다. {@code reason} 은 그 칸의 이름표다. 사이트가 쓴 글이다. 칸을 더해 다시 청한다. */
        MISSING_SELECT,
        /** 화면에 켜고 끄는 칸이 있는데 비서가 필수 동의를 아직 고르지 않았다. 고른 뒤 다시 청한다. */
        MISSING_AGREE,
        /** 비서가 적은 요소가 그 화면에 없거나 종류가 맞지 않는다. 화면을 다시 읽고 다시 청한다. */
        INVALID,
        /** {@code https} 최상위 공개 웹 화면이 아니다. 값을 넣지 않는다. */
        BLOCKED,
        /** 화면을 읽지 못했다. */
        UNREADABLE
    }


    public static SimpleAuthVerdict of(Kind kind, String site) {
        return new SimpleAuthVerdict(kind, null, site, null);
    }
}
