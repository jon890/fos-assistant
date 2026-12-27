package com.bifos.assistant.mcp.browser.application.dto;

/**
 * 단추를 누르는 것만으로 주문이나 결제가 끝나는지 본 판단이다.
 *
 * @param reason 고른 까닭 한 문장. 도구 결과에만 담고 로그와 실행 기록에 남기지 않는다
 * @param remaining 화면에서 줄어드는 남은 시간의 글자. 없으면 빈 글이다
 */
public record MoneyActionVerdict(Result result, String reason, String remaining) {

    /** 판단의 답이다. */
    public enum Result {
        /** 누르는 것만으로 주문이나 결제가 끝나지 않는다. */
        NONE,
        /** 바로 주문되거나 결제될 수 있다. */
        MAY_CHARGE,
        /** 모른다. 시간 초과, 한도, 실패, 틀린 답도 여기 든다. */
        UNSURE
    }


    public static MoneyActionVerdict unsure() {
        return new MoneyActionVerdict(Result.UNSURE, "", "");
    }
}
