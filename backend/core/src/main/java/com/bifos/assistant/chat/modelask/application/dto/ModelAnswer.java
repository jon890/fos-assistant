package com.bifos.assistant.chat.modelask.application.dto;

/**
 * 모델에게 한 번 물은 결과다. {@link #toString()} 은 답 글을 내지 않는다.
 *
 * @param value 읽은 답. 실패했거나 모델이 답 글을 내지 않았으면 null 일 수 있다
 * @param executionId 실행 줄의 번호. 줄을 만들지 못했으면 null 이다
 * @param failureCode 실패한 까닭. 실행 줄이 있으면 그 줄에 적은 오류 코드다. 성공이면 null 이다
 * @param cause 실패를 낸 예외. 실행이 실패로 끝난 결과를 받았거나 답을 읽지 못한 것이면 null 이다
 * @param prepared 모델을 정하고 실행 줄과 표시까지 남겨 보낼 준비를 마쳤는가. 거짓이면 Hermes 에 보내려 하지 않았다
 * @param unanswered 시간 초과나 연결 실패로 답을 받지 못했다. 다시 물으면 답을 받을 수 있다. 실패로 끝난 실행, 거절당한 요청, 사람이 멈춘 실행은 아니다
 */
public record ModelAnswer<T>(T value, Long executionId, String failureCode, RuntimeException cause, boolean prepared, boolean unanswered) {

    public static <T> ModelAnswer<T> answered(Long executionId, T value) {
        return new ModelAnswer<>(value, executionId, null, null, true, false);
    }


    /** 보냈거나 보내려다 실패했다. */
    public static <T> ModelAnswer<T> failed(Long executionId, String code, RuntimeException cause, boolean unanswered) {
        return new ModelAnswer<>(null, executionId, code, cause, true, unanswered);
    }


    /** 보낼 준비를 하지 못했다. 실행 줄을 만들지 못했으면 {@code executionId} 는 null 이다. */
    public static <T> ModelAnswer<T> notPrepared(Long executionId, String code, RuntimeException cause) {
        return new ModelAnswer<>(null, executionId, code, cause, false, false);
    }


    public boolean succeeded() {
        return failureCode == null;
    }


    @Override
    public String toString() {
        return "ModelAnswer[executionId=" + executionId + ", failureCode=" + failureCode + "]";
    }
}
