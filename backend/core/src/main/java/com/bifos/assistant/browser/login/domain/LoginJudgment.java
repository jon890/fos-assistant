package com.bifos.assistant.browser.login.domain;

import com.bifos.assistant.browser.login.domain.type.ButtonUse;
import com.bifos.assistant.browser.login.domain.type.JudgeStage;
import com.bifos.assistant.browser.login.domain.type.JudgeStatus;
import java.util.List;

/**
 * 확인을 지난 로그인 판단 하나다(docs/features/browser/in-chat-login/design.md 의 「PR8 판단 호출」 의 판단 결과와 결과 확인). 번호는 모두 판단한
 * {@link LoginScreenDigest} 의 글 덩어리나 요소 번호이고, 가리키는 요소의 종류는 확인했다. 글은 담지 않는다. 카드에 보일 글은 코드가 그 번호의
 * 화면 글에서 꺼낸다(설계 DECISION35).
 *
 * @param login 로그인 화면인가. 거짓이면 다른 칸은 비어 있다
 * @param stage 로그인 화면의 단계. 로그인 화면이 아니면 null 이다
 * @param username 아이디 칸
 * @param password 비밀번호 칸
 * @param submit 값을 넣은 뒤 누를 제출 단추
 * @param providers 간편 로그인 단추와 그 제공자의 등록 도메인
 * @param code 2단계 인증 번호 칸
 * @param codeRequests 2단계 인증 번호를 보내 달라는 단추
 * @param guide 승인 안내 글 덩어리
 * @param remainingSeconds 승인의 남은 초. 0 부터 1800 밖이거나 없으면 null 이다
 * @param expired 승인 시간이 지났다는 화면인가
 * @param buttons 승인 화면에서 카드에 올릴 단추와 그 쓰임
 * @param resend 다시 보내는 단추
 * @param error 틀렸다는 글 덩어리
 * @param consent 정보 제공 동의의 항목 글과 허용 단추. 없으면 null 이다
 * @param accounts 계정 고르기의 계정 항목
 * @param blocked 제공자가 로그인을 막았다는 화면인가
 * @param question 보안 질문 글 덩어리
 * @param answer 보안 질문의 답 칸
 * @param captcha 그림 글자 보안문자의 그림, 글자 칸, "다른 그림" 단추. 없으면 null 이다
 * @param keep 유지 선택(docs/features/browser/login-keep/design.md 의 「판단 결과」). 로그인 칸 단계({@code credentials}, {@code wrong},
 * {@code rejected})면 로그인 상태 유지 체크 상자나 스위치, 인증 단계({@code code}, {@code approval})면 기기 기억 체크 상자, {@code keep_ask} 면 유지
 * 단추다. 없거나 모양이 단계와 맞지 않으면 null 이다
 * @param method 사람이 할 일의 방식을 판단이 쓴 자유 글(예: 휴대폰 앱 승인, 퍼즐). 서버는 분기에 쓰지 않고 기록에만 쓴다. 없으면 null 이다
 * @param message 사람에게 보일 안내 한 줄. 판단이 쓴 글이고 넣은 값으로 가린 뒤 카드에 보인다. 없으면 null 이다
 */
public record LoginJudgment(
    boolean login, JudgeStage stage, Integer username, Integer password, Integer submit, List<Provider> providers, Integer code,
    List<Integer> codeRequests, List<Integer> guide, Integer remainingSeconds, boolean expired, List<Button> buttons, Integer resend,
    Integer error, Consent consent, List<Integer> accounts, boolean blocked, Integer question, Integer answer, Captcha captcha, Integer keep,
    String method, String message) {

    public LoginJudgment {
        providers = List.copyOf(providers);
        codeRequests = List.copyOf(codeRequests);
        guide = List.copyOf(guide);
        buttons = List.copyOf(buttons);
        accounts = List.copyOf(accounts);
    }


    /** 방식과 안내 한 줄이 없는 판단이다. */
    public LoginJudgment(
        boolean login, JudgeStage stage, Integer username, Integer password, Integer submit, List<Provider> providers, Integer code,
        List<Integer> codeRequests, List<Integer> guide, Integer remainingSeconds, boolean expired, List<Button> buttons, Integer resend,
        Integer error, Consent consent, List<Integer> accounts, boolean blocked, Integer question, Integer answer, Captcha captcha, Integer keep) {
        this(login, stage, username, password, submit, providers, code, codeRequests, guide, remainingSeconds, expired, buttons, resend, error, consent,
            accounts, blocked, question, answer, captcha, keep, null, null);
    }


    /**
     * 서버가 다음 칸을 고르는 상태다(docs/features/browser/in-chat-login/flow.md 의 「로그인 고리」). 로그인 화면이 아니라는 답은 이 흐름에서 값을 넣었거나
     * 사람이 화면에서 무언가 했으면 끝이고, 아니면 비서가 잘못 알린 화면이다. 유지 질문({@code keep_ask})은 로그인을 마친 뒤의 화면이라 끝이다.
     *
     * @param judgment 확인을 지난 판단
     * @param acted 이 흐름에서 값을 넣고 제출했거나 사람이 원격 화면이나 카드로 무언가 했는가
     */
    public static JudgeStatus statusOf(LoginJudgment judgment, boolean acted) {
        if (!judgment.login() || judgment.stage() == null) {
            return acted ? JudgeStatus.DONE : JudgeStatus.NOT_LOGIN;
        }
        return switch (judgment.stage()) {
            case DONE, KEEP_ASK -> acted ? JudgeStatus.DONE : JudgeStatus.NOT_LOGIN;
            case WRONG, REJECTED -> JudgeStatus.WRONG_VALUES;
            case APPROVAL, HUMAN -> JudgeStatus.HUMAN;
            case CREDENTIALS, CODE, QUESTION, CAPTCHA, CONSENT, ACCOUNT -> JudgeStatus.NEEDS_VALUES;
        };
    }


    /** 로그인 화면이 아니라는 판단이다. */
    public static LoginJudgment notLogin() {
        return new LoginJudgment(false, null, null, null, null, List.of(), null, List.of(), List.of(), null, false, List.of(), null, null, null,
            List.of(), false, null, null, null, null);
    }


    /** 승인 화면의 단추 하나다. {@code use} 는 쓰임 목록 밖이면 null 이다. */
    public record Button(int n, ButtonUse use) {
    }

    /** 간편 로그인 단추 하나다. {@code site} 는 등록 도메인이다. */
    public record Provider(int n, String site) {
    }

    /** 그림 글자 보안문자다. {@code image} 는 그림 요소, {@code field} 는 글자 칸, {@code refresh} 는 "다른 그림" 단추이고 없으면 null 이다. */
    public record Captcha(int image, int field, Integer refresh) {
    }

    /** 정보 제공 동의의 항목 글 덩어리와 허용 단추다. */
    public record Consent(List<Integer> items, Integer allow) {

        public Consent {
            items = List.copyOf(items);
        }
    }
}
