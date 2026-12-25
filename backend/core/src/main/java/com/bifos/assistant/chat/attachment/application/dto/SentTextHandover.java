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


    private static final String NOTICE_HEAD = "사용자가 보낸 글의 원문 파일: ";
    private static final String NOTICE_TAIL = "\n이 파일을 셸에서 복사해 원본으로 쓴다. 내용을 옮겨 적거나 요약해 원본으로 두지 않는다.\n\n";

    /** 원문을 이 경로의 파일로 넘겼다. */
    public static SentTextHandover ofFile(String file) {
        return passed(NOTICE_HEAD + file + NOTICE_TAIL);
    }


    /**
     * 지시 앞에 붙은 원문 안내를 뗀 글이다. 안내가 없으면 받은 글 그대로다. 하위 작업은 안내와 지시를 한 칸에 저장했다가 다시 시도할 때도 함께 보내므로, 맡긴 글만
     * 필요한 자리(관련 기억을 고르는 질문, 일 이름)에서 뗀다.
     */
    public static String withoutNotice(String task) {
        return hasNotice(task) ? task.substring(task.indexOf(NOTICE_TAIL) + NOTICE_TAIL.length()) : task;
    }


    /** 지시 앞에 원문 안내가 이미 붙어 있는지 본다. */
    public static boolean hasNotice(String task) {
        return task.startsWith(NOTICE_HEAD) && task.contains(NOTICE_TAIL);
    }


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
