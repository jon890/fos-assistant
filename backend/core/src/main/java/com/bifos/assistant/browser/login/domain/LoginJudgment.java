package com.bifos.assistant.browser.login.domain;

import com.bifos.assistant.browser.login.domain.type.ButtonUse;
import com.bifos.assistant.browser.login.domain.type.JudgeStage;
import com.bifos.assistant.browser.login.domain.type.JudgeStatus;
import java.util.List;
import java.util.function.UnaryOperator;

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
 * @param title 사람이 할 일이 남은 화면(승인, 사람 할 일)의 이름인 글 덩어리. 카드 제목이 "무엇이 떴는지" 를 화면 글 그대로 보인다. 없으면 null 이다
 * @param flow 고리의 경로를 고르는 답(넘어가는 중, 어느 서비스의 화면, 끝, 스스로 누를 단추). docs/features/browser/in-chat-login/flow.md 의 「로그인 고리」
 * @param ways 고를 로그인 방법과 앱에 옮길 코드, QR. 없으면 {@link JudgedWays#NONE} 이다
 */
public record LoginJudgment(
    boolean login, JudgeStage stage, Integer username, Integer password, Integer submit, List<Provider> providers, Integer code,
    List<Integer> codeRequests, List<Integer> guide, Integer remainingSeconds, boolean expired, List<Button> buttons, Integer resend,
    Integer error, Consent consent, List<Integer> accounts, boolean blocked, Integer question, Integer answer, Captcha captcha, Integer keep,
    String method, String message, Integer title, Flow flow, ValueSaving valueSaving, JudgedWays ways) {

    public LoginJudgment {
        flow = flow == null ? Flow.NONE : flow;
        ways = ways == null ? JudgedWays.NONE : ways;
        providers = List.copyOf(providers);
        codeRequests = List.copyOf(codeRequests);
        guide = List.copyOf(guide);
        buttons = List.copyOf(buttons);
        accounts = List.copyOf(accounts);
    }


    /** 로그인 값을 저장해도 되는지 답하지 않은 판단이다. 답이 없으면 저장하지 않는다. */
    public LoginJudgment(
        boolean login, JudgeStage stage, Integer username, Integer password, Integer submit, List<Provider> providers, Integer code,
        List<Integer> codeRequests, List<Integer> guide, Integer remainingSeconds, boolean expired, List<Button> buttons, Integer resend,
        Integer error, Consent consent, List<Integer> accounts, boolean blocked, Integer question, Integer answer, Captcha captcha, Integer keep,
        String method, String message, Integer title, Flow flow) {
        this(login, stage, username, password, submit, providers, code, codeRequests, guide, remainingSeconds, expired, buttons, resend, error, consent,
            accounts, blocked, question, answer, captcha, keep, method, message, title, flow, null, JudgedWays.NONE);
    }


    /** 방식과 안내 한 줄이 없는 판단이다. */
    public LoginJudgment(
        boolean login, JudgeStage stage, Integer username, Integer password, Integer submit, List<Provider> providers, Integer code,
        List<Integer> codeRequests, List<Integer> guide, Integer remainingSeconds, boolean expired, List<Button> buttons, Integer resend,
        Integer error, Consent consent, List<Integer> accounts, boolean blocked, Integer question, Integer answer, Captcha captcha, Integer keep) {
        this(login, stage, username, password, submit, providers, code, codeRequests, guide, remainingSeconds, expired, buttons, resend, error, consent,
            accounts, blocked, question, answer, captcha, keep, null, null, null, Flow.NONE);
    }


    /** 화면 이름 글이 없는 판단이다. */
    public LoginJudgment(
        boolean login, JudgeStage stage, Integer username, Integer password, Integer submit, List<Provider> providers, Integer code,
        List<Integer> codeRequests, List<Integer> guide, Integer remainingSeconds, boolean expired, List<Button> buttons, Integer resend,
        Integer error, Consent consent, List<Integer> accounts, boolean blocked, Integer question, Integer answer, Captcha captcha, Integer keep,
        String method, String message) {
        this(login, stage, username, password, submit, providers, code, codeRequests, guide, remainingSeconds, expired, buttons, resend, error, consent,
            accounts, blocked, question, answer, captcha, keep, method, message, null, Flow.NONE);
    }


    /**
     * 서버가 다음 칸을 고르는 상태다(docs/features/browser/in-chat-login/flow.md 의 「로그인 고리」). 로그인 화면이 아니라는 답은 이 흐름에서 값을 넣었거나
     * 사람이 화면에서 무언가 했으면 끝이고, 아니면 비서가 잘못 알린 화면이다. 원래 사이트의 유지 질문({@code keep_ask})은 로그인을 마친 뒤의 화면이라 끝이다.
     * 제공자 화면의 끝과 유지 질문은 제공자 로그인만 마친 것이라 원래 사이트의 끝이 아니고, 사람이 할 일이 남은 화면이다.
     *
     * @param judgment 확인을 지난 판단
     * @param acted 이 흐름에서 값을 넣고 제출했거나 사람이 원격 화면이나 카드로 무언가 했는가
     */
    public static JudgeStatus statusOf(LoginJudgment judgment, boolean acted) {
        Flow flow = judgment.flow() == null ? Flow.NONE : judgment.flow();
        if (flow.moving()) {
            return JudgeStatus.MOVING;
        }
        // 끝은 판단의 답(done, 또는 원래 사이트 화면에서 로그인을 마친 단계)만 정한다. 로그인 화면이 아니라는 답을 서버가 끝으로 읽지 않는다
        boolean finished = judgment.login() && (judgment.stage() == JudgeStage.DONE || judgment.stage() == JudgeStage.KEEP_ASK);
        if (flow.done() || (finished && flow.service() != Service.PROVIDER)) {
            return acted ? JudgeStatus.DONE : JudgeStatus.NOT_LOGIN;
        }
        if (!judgment.login() || judgment.stage() == null) {
            return JudgeStatus.NOT_LOGIN;
        }
        return switch (judgment.stage()) {
            case WRONG, REJECTED -> JudgeStatus.WRONG_VALUES;
            // 끝 단계는 제공자 화면일 때만 여기로 온다
            case APPROVAL, HUMAN, DONE, KEEP_ASK -> JudgeStatus.HUMAN;
            case CREDENTIALS, CODE, QUESTION, CAPTCHA, CONSENT, ACCOUNT -> JudgeStatus.NEEDS_VALUES;
        };
    }


    /**
     * 원래 사이트 화면을 사람 단계({@code human})로 보았다. 판단은 사람이 풀 화면뿐 아니라 로그인됐는지 알 수 없는 화면도 이 단계로 답하므로, 로그인이 남았다는
     * 근거로 쓰지 않는다. 휴대폰 승인과 제공자 화면은 남은 일이 분명해 여기에 들지 않는다.
     */
    public boolean unclearHuman() {
        return login() && stage() == JudgeStage.HUMAN && (flow() == null || flow().service() != Service.PROVIDER);
    }


    /**
     * 로그인 칸이나 간편 로그인 단추, 다른 로그인 방법은 없고, 로그인 화면으로 들어가는 단추(가린 안내 창을 닫는 단추 포함)를 스스로 누를 단추로 골랐다. 사람에게 넘기지 않고
     * 서버가 누른다.
     */
    public boolean entrance() {
        return login && stage == JudgeStage.CREDENTIALS && !blocked && username == null && password == null && code == null && captcha == null
            && consent == null && providers.isEmpty() && ways.equals(JudgedWays.NONE) && flow.auto() != null;
    }


    /** 로그인 화면이 아닌데 로그인됐다는 근거도 없다. 비서가 로그인을 요청한 화면에서는 로그인 화면을 아직 열지 못했다는 뜻이다. */
    public boolean unopened() {
        return !login && !flow.done() && !flow.moving();
    }


    /** 판단이 고른 단추 가운데 카드에 올리거나 누를 수 있는 단추다. 금지 쓰임은 뺀다. */
    public List<Button> pressable() {
        return buttons.stream().filter(button -> button.use() == null || !button.use().forbidden()).toList();
    }


    /** 로그인 화면이 아니라는 판단이다. */
    public static LoginJudgment notLogin() {
        return notLogin(Flow.NONE, null, null);
    }


    /** 로그인 화면이 아니라는 판단이다. 고리의 답과 화면 이름 글, 물음 한 줄은 둔다. */
    public static LoginJudgment notLogin(Flow flow, Integer title, String message) {
        return new LoginJudgment(false, null, null, null, null, List.of(), null, List.of(), List.of(), null, false, List.of(), null, null, null,
            List.of(), false, null, null, null, null, null, message, title, flow);
    }


    /** 로그인 값을 저장해도 되는지의 답만 바꾼 판단이다. */
    public LoginJudgment withValueSaving(ValueSaving answered) {
        return new LoginJudgment(login, stage, username, password, submit, providers, code, codeRequests, guide, remainingSeconds, expired, buttons, resend,
            error, consent, accounts, blocked, question, answer, captcha, keep, method, message, title, flow, answered, ways);
    }


    /** 고를 로그인 방법만 바꾼 판단이다. */
    public LoginJudgment withWays(JudgedWays chosen) {
        return new LoginJudgment(login, stage, username, password, submit, providers, code, codeRequests, guide, remainingSeconds, expired, buttons, resend,
            error, consent, accounts, blocked, question, answer, captcha, keep, method, message, title, flow, valueSaving, chosen);
    }


    /** 판단이 쓴 글과 고른 안내, 이름에서 앱에 넣을 코드가 든 것을 뺀 판단이다. {@code kept} 는 코드가 든 글이면 null 을 준다. */
    LoginJudgment withoutCode(UnaryOperator<String> kept, List<Integer> texts) {
        List<JudgedWays.Option> options = ways.options().stream()
            .map(option -> option.text() != null && texts.contains(option.text()) ? new JudgedWays.Option(option.kind(), option.press(), null, option.site()) : option).toList();
        return new LoginJudgment(login, stage, username, password, submit, providers, code, codeRequests,
            guide.stream().filter(n -> !texts.contains(n)).toList(), remainingSeconds, expired, buttons, resend, error, consent, accounts, blocked, question,
            answer, captcha, keep, kept.apply(method), kept.apply(message), title != null && texts.contains(title) ? null : title, flow, valueSaving,
            new JudgedWays(options, kept.apply(ways.why()), ways.code(), ways.refresh(), ways.qr(), ways.confirm()));
    }


    /**
     * 고리의 경로를 고르는 답이다(docs/features/browser/in-chat-login/flow.md 의 「로그인 고리」).
     *
     * @param moving 화면이 아직 넘어가는 중인가. 참이면 서버가 1초 뒤 다시 본다
     * @param service 이 화면이 원래 사이트의 것인가 간편 로그인 제공자의 것인가. 모르면 null 이다
     * @param done 원래 사이트에 로그인됐는가
     * @param auto 사용자가 정할 선택이 아닌 뻔한 이어 가기 단추. 판단의 단추 가운데 쓰임이 이어 가기({@code continue})이거나, 인증번호 화면에서
     * 하나뿐인 요청 단추({@code buttons} 에 없거나 쓰임이 null)다. 없으면 null 이다
     * @param autoDropped 판단은 번호를 골랐지만 위 조건이 아니어서 버렸는가. 로그의 까닭을 나누는 데만 쓴다
     * @param pageError 그 주소의 화면을 보여 주지 못한다는 사이트의 오류 페이지인가. 비서가 로그인을 요청한 물음에만 답한다
     */
    public record Flow(boolean moving, Service service, boolean done, Integer auto, boolean autoDropped, boolean pageError) {
        public Flow(boolean moving, Service service, boolean done, Integer auto) {
            this(moving, service, done, auto, false, false);
        }


        public static final Flow NONE = new Flow(false, null, false, null);
    }

    /**
     * 이 화면의 서비스에 넣은 로그인 값을 저장해도 되는가다(docs/features/connectors/card-statement/design.md 의 「누가 정하는가」). 답이 없거나 아는 값이
     * 아니면 판단에 null 로 두고, 저장하는 쪽이 저장하지 않는다.
     */
    public enum ValueSaving {
        /** 돈을 옮기거나 빌리거나 금융 거래 내역을 볼 수 있는 서비스가 아니다. */
        ALLOWED,
        /** 그런 서비스라 저장하지 않는다. */
        NEVER
    }

    /** 화면이 어느 서비스의 것인가다. */
    public enum Service {
        /** 로그인하려는 원래 사이트다. */
        SITE,
        /** 간편 로그인 제공자(계정 사이트)다. */
        PROVIDER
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
