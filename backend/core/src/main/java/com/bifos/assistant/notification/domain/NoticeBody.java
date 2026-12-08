package com.bifos.assistant.notification.domain;

import java.util.Objects;

/**
 * 알림을 만드는 자리가 넘기는 본문과 그 성격이다. 문장만 받는 사람의 말투로 고르고 부를 이름을 붙인다. 규칙은
 * {@code docs/features/memory/user-profile/design.md} 의 「알림 본문의 호칭과 말투(PR1)」 가 갖는다.
 *
 * <p>{@code String} 본문을 받는 길을 두지 않아 새 생성 자리는 성격을 골라야 컴파일된다.
 *
 * @param kind 본문의 성격
 * @param polite 존댓말 글. 문장이 아니면 그대로 쓸 글이다
 * @param casual 반말 글. 문장만 갖는다
 */
public record NoticeBody(Kind kind, String polite, String casual) {

    public NoticeBody {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(polite, "polite");
    }


    /** 서버가 쓴 문장이다. 존댓말과 반말 두 벌을 준다. */
    public static NoticeBody sentence(String polite, String casual) {
        return new NoticeBody(Kind.SENTENCE, polite, Objects.requireNonNull(casual, "casual"));
    }


    /** 이름표나 데이터(도구 이름, 메일 제목, 실패 까닭)다. 그대로 쓴다. */
    public static NoticeBody label(String text) {
        return new NoticeBody(Kind.LABEL, text, null);
    }


    /** 모델이 쓴 글이다. 모델이 프로필 구역을 받고 썼으므로 그대로 쓴다. */
    public static NoticeBody model(String text) {
        return new NoticeBody(Kind.MODEL, text, null);
    }


    /** 빈 본문이다. 호칭만 있는 본문을 만들지 않는다. */
    public static NoticeBody empty() {
        return new NoticeBody(Kind.EMPTY, "", null);
    }


    /**
     * 받는 사람에게 보일 글이다. 문장이면 반말을 고른 사람에게 반말을, 아니면 존댓말을 쓰고 부를 이름이 있으면 앞에 붙인다(존댓말 「지수님, 」, 반말 「지수, 」).
     */
    public String textFor(NoticeVoice voice) {
        if (kind != Kind.SENTENCE) {
            return polite;
        }
        String text = voice.casual() ? casual : polite;
        if (voice.name() == null || voice.name().isBlank()) {
            return text;
        }
        return voice.name() + (voice.casual() ? ", " : "님, ") + text;
    }


    /** 본문의 성격이다. */
    public enum Kind {
        SENTENCE,
        LABEL,
        MODEL,
        EMPTY
    }
}
