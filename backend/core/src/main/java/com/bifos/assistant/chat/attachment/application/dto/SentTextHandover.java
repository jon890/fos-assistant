package com.bifos.assistant.chat.attachment.application.dto;

/**
 * {@code with_user_message} 로 보낸 글의 원문을 넘긴 결과다. 넘겼으면 맡길 지시 앞에 붙일 글이, 거절했으면 실패 코드와 한국어 한 줄,
 * 모델이 해 볼 다음 방법이 있다.
 *
 * @param prefix 원문 파일 경로를 적은 머리. 거절이면 null
 * @param code 거절 코드({@code NOT_ALLOWED}, {@code INVALID_INPUT}, {@code NOT_SAVED}). 넘겼으면 null
 * @param message 거절한 까닭. 넘겼으면 null
 * @param next 모델이 해 볼 다음 방법. 넘겼으면 null
 */
public record SentTextHandover(String prefix, String code, String message, String next) {

    public static SentTextHandover passed(String prefix) {
        return new SentTextHandover(prefix, null, null, null);
    }


    public static SentTextHandover rejected(String code, String message, String next) {
        return new SentTextHandover(null, code, message, next);
    }


    public boolean accepted() {
        return code == null;
    }
}
