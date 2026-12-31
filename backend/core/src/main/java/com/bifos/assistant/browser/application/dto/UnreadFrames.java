package com.bifos.assistant.browser.application.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * 화면에 보이는데 함께 읽지 못한 화면 영역을 까닭마다 센 것이다. 브라우저 서비스의 {@code frames.ts} 가 원본이다.
 *
 * @param count 그 까닭으로 읽지 못한 화면의 수
 * @param sites 다른 사이트의 화면이면 그 호스트. 주소의 나머지는 받지 않는다. 다른 까닭이면 빈 목록이다
 */
@JsonInclude(JsonInclude.Include.NON_EMPTY)
public record UnreadFrames(Reason reason, int count, List<String> sites) {

    public enum Reason {

        /** 화면 가운데 하나에 결제, 주문, 이체, 인증 신호가 있거나 구매를 맡긴 탭이라 끼워진 화면을 모두 주지 않는다. */
        PROTECTED,
        /** 등록 도메인이 다르다. */
        OTHER_SITE,
        /** 아직 뜨는 중이거나 읽는 사이 바뀌었다. */
        LOADING,
        /** 함께 읽는 수를 넘었다. */
        LIMIT,
        /** 읽지 않는 방식으로 끼웠거나 열지 못했거나 플러그인이 맡는 사이트다. */
        UNSUPPORTED,
        /** 열린 웹 컴포넌트에서 읽지 못한 영역을 관측했다. 전부라는 뜻은 아니다. */
        OPEN_SHADOW;


        /** 서비스가 보내고 비서 도구가 내보내는 이름이다. */
        @JsonValue
        public String code() {
            return name().toLowerCase(Locale.ROOT);
        }


        public static Optional<Reason> of(String code) {
            return Arrays.stream(values()).filter(reason -> reason.code().equals(code)).findFirst();
        }
    }


    public UnreadFrames {
        sites = reason == Reason.OPEN_SHADOW ? List.of() : List.copyOf(sites);
    }
}
