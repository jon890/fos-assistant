package com.bifos.assistant.browser.login.application.dto;

/**
 * 로그인 판단 실행 하나의 요청이다(docs/features/browser/in-chat-login/design.md 의 「PR8 판단 호출」). {@link #toString()} 은 지시문과 입력을 내지 않는다.
 *
 * @param userId 판단을 부른 사용자
 * @param originExecutionId 그 로그인 넘기기를 낸 실행. 그 실행의 에이전트 profile 로 판단한다
 * @param child 도는 실행 안에서 부르는 판단인가. 참이면 그 사용자 한도의 자식 자리, 아니면 백그라운드 자리로 센다
 * @param instructions 고정 지시문
 * @param input 물음과 맥락, {@code <external-data>} 로 감싼 화면 요약
 * @param toolless 도구를 모두 거절하는 판단인가. 사이트 글을 읽고 돈이 나가는 단추를 정하는 판단이 쓴다
 * @param loginScreen 로그인 화면의 단계를 고르는 실행인가
 */
public record LoginJudgeRun(Long userId, Long originExecutionId, boolean child, String instructions, String input, boolean toolless, boolean loginScreen) {

    public LoginJudgeRun(Long userId, Long originExecutionId, boolean child, String instructions, String input) {
        this(userId, originExecutionId, child, instructions, input, false, false);
    }


    public LoginJudgeRun(Long userId, Long originExecutionId, boolean child, String instructions, String input, boolean toolless) {
        this(userId, originExecutionId, child, instructions, input, toolless, false);
    }


    public static LoginJudgeRun screen(Long userId, Long originExecutionId, boolean child, String instructions, String input) {
        return new LoginJudgeRun(userId, originExecutionId, child, instructions, input, false, true);
    }


    @Override
    public String toString() {
        return "LoginJudgeRun[userId=" + userId + ", originExecutionId=" + originExecutionId + ", child=" + child + "]";
    }
}
