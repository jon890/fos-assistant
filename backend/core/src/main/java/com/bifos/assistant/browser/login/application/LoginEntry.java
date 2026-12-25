package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.login.application.dto.LoginCardMarks;
import com.bifos.assistant.browser.login.application.dto.LoginCardState;
import com.bifos.assistant.browser.login.application.dto.LoginApproval;
import com.bifos.assistant.browser.login.application.dto.LoginCredentials;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.application.dto.LoginValues;
import com.bifos.assistant.browser.login.application.port.LoginKeepRecords;
import com.bifos.assistant.browser.login.domain.JudgeSlot;
import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.LoginJudgment;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.login.domain.LoginValueAnswers;
import com.bifos.assistant.browser.login.domain.type.ButtonUse;
import com.bifos.assistant.browser.login.domain.type.JudgeStage;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.shared.error.FailureCause;
import com.bifos.assistant.shared.util.Sha256;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import lombok.extern.slf4j.Slf4j;
import java.util.concurrent.locks.ReentrantLock;
import java.util.stream.Stream;

/** {@link BrowserLogins} 의 진행 기록 하나다. {@link #lock} 을 쥔 쪽만 칸을 바꾼다. {@link #toString()} 은 값을 내지 않는다. */
@Slf4j
final class LoginEntry {
    private static final SecureRandom RANDOM = new SecureRandom();
    /**
     * 사람의 요청이 잠금을 기다리는 상한이다. 웹이 2초마다 카드를 읽고, 요소가 많은 큰 화면에서는 그 읽기가 잠금을 꽤 쥔다. 바로 거절하면 「로그인을 마쳤어요」 와
     * 「화면 열기」 가 늘 카드 로그인 진행 중으로 거절될 수 있어 잠깐 기다린다.
     */
    static final Duration LOCK_WAIT = Duration.ofSeconds(3);
    /**
     * 사람이 로그인을 마쳤다고 한 요청이 앞선 판단과 뒤 따라가기를 기다리는 상한이다. 뒤 따라가기의 상한({@link LoginCardFollow#LIMIT})에 판단 하나를 더한 값이라,
     * 그 안에서 앞선 일은 끝나거나 카드를 펼친다.
     */
    static final Duration SETTLE_WAIT = LoginCardFollow.LIMIT.plusSeconds(30);
    /** 카드의 「로그인을 마쳤어요」 가 기다리는 상한이다. 웹이 Control Plane 의 답을 기다리는 시간 안에 답하게 {@link #SETTLE_WAIT} 보다 짧다. */
    static final Duration CLOSE_WAIT = Duration.ofSeconds(60);
    /** 카드가 값 칸을 보이는 단계다. 사람이 마쳤다고 하면 그 말을 믿고 닫는다. */
    private static final Set<LoginStep> VALUE_STEPS = Set.of(LoginStep.CREDENTIALS, LoginStep.USERNAME, LoginStep.WRONG, LoginStep.CODE,
        LoginStep.QUESTION, LoginStep.CAPTCHA);
    /** 접힌 카드가 펼쳐졌는지 다시 보는 간격이다. */
    private static final Duration SETTLE_POLL = Duration.ofMillis(200);
    final ReentrantLock lock = new ReentrantLock();
    /** 이 로그인이 도는 브라우저다. */
    final BrowserKey browserKey;
    final Long userId;
    volatile LoginTab tab;
    final Map<String, CompletableFuture<?>> siteDisplayReads = new ConcurrentHashMap<>();
    /** 로그인 탭과 팝업이 모두 닫혀 잠금을 놓았는가. 정리가 겹쳐도 한 번만 놓는다. */
    boolean tabClosed;
    String site = "";
    LoginForm.Progress progress = LoginForm.Progress.FRESH;
    volatile LoginStep step;
    /** 잠금을 쥔 카드 읽기가 마지막으로 돌려준 카드다. 다른 요청이 잠금을 쥔 동안의 읽기가 같은 단계면 이 카드를 돌려준다. */
    volatile LoginCardState viewed;
    /** 로그인 탭이 없는 카드가 비서가 보던 탭에서 마지막으로 보인 단계다. 아직 보인 적이 없으면 null 이다. {@link #step} 은 로그인 탭의 단계라 따로 둔다. */
    LoginStep stuckStep;
    byte[] username;
    byte[] password;
    /**
     * "판단 전" 기본 칸 카드로 받아 아직 사이트에 넣지 않은 아이디와 비밀번호다(in-chat-login 설계 「PR10 저장한 로그인 먼저」). 아이디만 먼저 받는 화면의
     * 다음 칸, 쿠키로 이미 로그인된 화면이나 원격 화면으로 마친 로그인의 저장에 쓴다. 간편 로그인으로 끝나면 쓰지 않는다. {@link #valuesAt} 부터 10분, 끝,
     * 카드 닫힘 가운데 먼저 오는 때 지운다. 없으면 null 이다. 다른 사이트에 넣거나 저장하지 않도록 밖에서는 사이트를 받는 메서드로만 쓴다({@link #heldFor}).
     */
    private byte[] heldUsername;
    private byte[] heldPassword;
    /** 쥔 값을 받은 카드가 보이던 사이트다. 쥔 값이 없으면 null 이다. 값이 아니다. */
    private String heldSite;
    /**
     * 저장 후보 비밀번호({@link #password})를 사이트에 넣지 않고 쥔 값({@link #heldPassword})에서 채웠다. 그 값으로 로그인한 적이 없어 저장 상태가 확인 안
     * 됨이다(in-chat-login 스펙 DECISION112). 사이트에 넣고 제출하거나 원격 화면에서 감지한 비밀번호로 바꾸면 거짓이 된다.
     */
    boolean passwordFromHeld;
    /**
     * 이 흐름의 탭에 넣은 저장 아이디다(다시 로그인, 다시 요청, 간편 로그인 계정 탭). 저장 후보가 아니라 판단 요약에서 가리는 데만 쓰고, 로그인 탭을 닫을
     * 때 지운다. 저장 비밀번호는 넣은 뒤 바로 지워 여기 두지 않는다(설계 「PR8 화면 요약」, 스펙 REQ7).
     */
    byte[] savedUsername;
    /**
     * 이 흐름에서 저장 비밀번호를 넣고 제출한 줄의 사이트다(계정 사이트일 수 있다). 다시 로그인이 인증번호나 휴대폰 승인에서 멈춰 카드가 이어받고 사람이 그
     * 단계를 마치면, 카드 값 없이 끝나도 그 줄의 확인 안 됨을 쓸 수 있음으로 바꾼다(in-chat-login 스펙 REQ39). 넣지 않았으면 null 이다. 값이 아니다.
     */
    String savedValuesSite;
    /**
     * 저장 후보({@link #username}, {@link #password})를 넣고 제출한 줄(등록 도메인)과 그 화면의 호스트다. 끝나면 이 줄에 저장한다. 간편 로그인의 계정
     * 사이트일 수도, 돌아온 원래 사이트일 수도 있다. 사이트에 넣지 않은 후보(판단 전 카드로 쥔 값, 다시 받은 값)면 null 이고 로그인 사이트 줄이다. 값이 아니다.
     */
    String valuesSite;
    String valuesHost;
    /**
     * 아이디나 비밀번호를 마지막으로 넣고 제출한 화면의 줄이다. 저장값, 카드 값, 원격 화면의 제출을 모두 센다. 계정 로그인 탭은 제출 뒤에 다른 도메인으로 옮겨 갈
     * 수 있으므로, 제출의 결과를 다루는 곳은 지금 화면의 사이트 대신 이 값을 본다. 낸 적이 없으면 null 이다. 값이 아니다.
     */
    String credentialsSite;
    /** 원격 화면의 제출 감지를 건 탭과 호스트다. 값을 넣는 탭이 바뀌면 다시 건다. 걸지 않았으면 null 이다. */
    String watchKey;
    /** 원격 화면을 연 뒤에는 판단이 입력 탭을 정하는 즉시 제출 감지를 옮긴다. */
    Runnable refreshWatch = () -> {
    };
    /** 사람이 카드에서 누른 계정 항목이나 동의 단추다. 누른 화면이 아직 그대로인 동안의 판단을 카드로 다시 열지 않는 데 쓴다. 없으면 null 이다. */
    Pressed humanPressed;
    /** 판단을 도는 실행 안에서 부르는가. 다시 로그인이 플러그인 호출이나 MCP 호출 안에서 부를 때 참이고, 카드가 이어받으면 거짓이다. */
    boolean child;
    /** 비서가 로그인 카드를 요청해 시작한 저장 로그인 시도인가. */
    volatile boolean loginRequested;
    /**
     * 비서가 저장 로그인으로 다시 로그인하는 흐름이면 사람이 「직접 할게요」 로 가져갔는지 묻는다. 참이면 다음 값 넣기와 제출을 하지 않는다. 카드에서 사람이 하는
     * 흐름은 늘 거짓이다(browser-lock 설계 「카드에서 사람이 하는 로그인」).
     */
    BooleanSupplier taken = () -> false;
    /** 기억한 간편 로그인 단추의 글이다. 다시 로그인이나 접힌 단추를 펼칠 때 판단에 맥락으로 준다. 없으면 null 이다. */
    String remembered;
    /** 사람이 「다 했어요」 로 원격 화면을 돌려준 횟수다. 판단의 키에 들어가, 사람이 만진 화면에 앞 판단을 다시 쓰지 않게 한다. */
    volatile int handedBack;
    /** 자체 로그인 저장값으로 입력 화면을 찾는 중이다. */
    boolean savedSiteLogin;
    boolean newPassword;
    volatile boolean finished;
    /** 카드가 닫혀 맵에서 빠졌다. 그 뒤에 잠금을 잡은 요청은 새 로그인 탭을 열지 않는다. */
    volatile boolean ended;
    volatile String notice;
    /** 원격 화면의 제출 감지를 멈추는 것이다. 걸지 않았으면 null 이다. */
    Runnable watch;
    /**
     * 사람이 원격 화면을 쥔 동안이다. 그동안 서버는 화면의 단추나 선택을 스스로 누르지 않는다(login-keep 스펙 REQ4). 「다 했어요」 로 화면을 돌려주거나 사람이
     * 카드로 돌아와 값을 넣거나 단추를 누르면 풀린다.
     */
    volatile boolean screenHeld;

    /** 간편 로그인 복귀로 진행 기록을 새로 잡기 전에 제출한 적이 있는가. */
    private boolean submittedBeforeReturn;
    /** 구독 스레드가 받은 값과 그 출처를 함께 바꾼다. */
    final AtomicReference<Captured> captured = new AtomicReference<>();


    /** @param passwordField 비밀번호를 낸 칸의 해시. 어느 칸인지 모르면 null 이다 */
    record Captured(String site, String host, LoginCredentials values, String passwordField) {
        /** 같은 화면의 같은 비밀번호 칸에서 냈는가. 어느 칸인지 모르면 같다고 보지 않는다. */
        boolean samePasswordField(String site, String host, Optional<String> field) {
            return field.isPresent() && field.get().equals(passwordField) && Objects.equals(this.site, site) && Objects.equals(this.host, host);
        }


        void wipe() {
            values.wipe();
        }


        @Override
        public String toString() {
            return "Captured[값 숨김]";
        }
    }


    /** 원격 화면으로 끝났는데 값을 받지 못해 카드가 다시 넣는 칸을 보이는 중이다. 받은 값은 사이트에 넣지 않고 저장으로 간다. */
    boolean reenter;
    /** 카드가 넣을 칸을 찾지 못한 화면(보안 키패드처럼 글자를 직접 받지 않는 칸)에서 원격 화면을 열었다. 저장할 값이 처음부터 없어 다시 넣어 달라고 하지 않는다. */
    boolean screenWithoutFields;
    /** 원격 화면을 저장 없이 마쳤다. 카드 닫기가 승인 완료 저장을 하지 않는다. */
    boolean unsaved;
    /**
     * 판단이 로그인됐는지 확인하지 못했는데 사람이 그대로 이어서 하기를 골랐다. 카드 닫기가 다시 판단하거나 받은 값을 저장하지 않고 작업 주소로만 돌아간다.
     */
    boolean trusted;
    /**
     * "판단 전" 기본 칸 카드의 첫 제출을 받았다. 사이트에 값을 내기 전이어도 판단이 로그인됐다고 보면 끝이다(스펙 DECISION103). 넘어가는 중을 거쳐 다시 판단할 때도
     * 같게 하려고 진행 기록에 둔다.
     */
    boolean firstReceived;
    /**
     * 첫 제출 뒤 연 화면이 아직 넘어가는 중이라 받은 값을 넣을지 정하지 못했다. 화면이 정해지면 {@link LoginCards#resumeFirst} 가 이어서 정한다. 그사이 값을 넣거나
     * 무언가 눌렀거나 사람이 원격 화면을 열면 비운다. 쥔 값의 수명은 이 표시와 상관없다.
     */
    boolean firstWaiting;
    /** 진행 기록을 만들거나 카드 조작 요청을 받은 때다. 점검이 잠금 없이 읽는다. */
    volatile Instant retainedAt;
    /** 사람이 마지막으로 카드에서 조작한 때다. 조회나 자동 로그인만 있었으면 null 이다. */
    volatile Instant humanActivityAt;
    /** 카드나 원격 화면에서 값을 처음 받은 때다. 받은 값은 이때부터 10분 뒤 지운다. 받은 값이 없으면 null 이다. */
    volatile Instant valuesAt;
    /** 카드나 원격 화면에서 아이디나 비밀번호를 마지막으로 받은 때다. 서버가 쥔 값을 다시 넣은 때는 아니다. */
    volatile Instant receivedAt;
    /** 이 로그인 흐름에서 승인 화면을 본 적이 있다. 시간이 지나 로그인 화면으로 돌아온 것을 알아보는 데 쓴다. */
    boolean approvalSeen;
    /** 사람이 마지막으로 다시 요청한 때다. 10초 안에 다시 오면 아무것도 하지 않는다. */
    Instant retriedAt;
    /** 카드에 보인 승인 화면 문서의 {@code timeOrigin} 이다. */
    double approvalOrigin;
    /** 카드에 보인 단추 번호와 그 요소다. 누를 때까지 요소의 서명만 두고 안내 글은 두지 않는다. */
    final Map<String, Pick> actions = new HashMap<>();
    /** 판단 자리다. 같은 지문은 한 번, 한 번에 하나, 모두 20번까지 판단한다. */
    final JudgeSlot judges = new JudgeSlot();
    /** 마지막으로 판단을 시작한 화면의 지문이다. 다음 판단에서 화면이 바뀌었는지를 로그에 남길 때만 본다. */
    volatile String judgedPrint;


    /** 뒤에서 마지막으로 시작한 카드 판단이다. 뒤 따라가기가 화면 글이 바뀐 뒤에도 그 결과를 찾을 때 본다. */
    record StartedJudging(String print, int presses, String tab) {
    }


    StartedJudging started;
    /** 뒤 따라가기가 이번 누르기에서 이어서 받은 판단 실패의 수와 그 누르기 차례다. */
    int followFailures;
    int failurePresses;
    /** 끝이라고 판단한 마지막 화면이다. 로그인이 끝나면 이어 가는 실행이 같은 화면을 다시 판단하지 않게 알린다. 없으면 null 이다. */
    LoginScreenDigest doneScreen;
    /** 사람이 마쳤다고 해 새로 판단한 답이 로그인됐는지 알 수 없는 사람 단계다({@link LoginJudgment#unclearHuman}). 사람이 그대로 이어서 하기를 고를 수 있다. */
    boolean unclearHuman;
    /** 판단한 뒤 화면이 달라진 채로 끝이라는 답을 받은 탭과 문서다. 같은 문서에서 이어서 한 번 더 끝이면 받는다. */
    String doneDocument;
    /** 카드에 마지막으로 보인 판단과 그 요약이다. 값 넣기와 단추 누르기가 이 판단이 고른 요소를 쓴다. 없으면 null 이다. */
    JudgeSlot.Result shown;
    /** {@link #shown} 을 읽은 탭이다. */
    String shownTab;
    /** 판단을 돌릴 실행이다. 그 로그인 넘기기를 낸 실행이고, 모르면 판단하지 않는다. */
    Long judgeOrigin;
    /** 판단이 화면이 넘어가는 중이라고 처음 답한 때다. 넘어가는 중이 아닌 답을 받으면 비운다. */
    Instant movingSince;
    /** 넘어가는 중인 채로 시간이 지난 화면의 판단 열쇠다. 그 화면이 그대로인 동안 큰 화면 열기를 유지한다. 없으면 null 이다. */
    String movingStuck;
    /** 판단의 스스로 누를 단추를 누른 탭, 문서, 단추다. 같은 문서의 같은 단추는 한 번만 누른다. */
    final Set<String> autoPressed = ConcurrentHashMap.newKeySet();
    /** 누르기 요청을 보내지 못해 다시 판단하게 한 자동 누르기다. 같은 문서의 같은 단추는 한 번만 다시 한다. */
    final Set<String> autoMissed = ConcurrentHashMap.newKeySet();
    /** 자동 누르기를 건너뛴 까닭을 이미 로그에 남긴 것이다. 카드를 읽을 때마다 같은 줄을 남기지 않으려고 둔다. */
    final Set<String> autoSkipLogged = ConcurrentHashMap.newKeySet();
    /** 고르거나 기억한 간편 로그인과 같은 글의 단추를 이 흐름에서 찾지 못했다. 카드가 기억한 방식 대신 선택지를 보인다. */
    boolean methodMissing;
    /** 카드에서 고른 간편 로그인의 진행이다. 단추를 누르기 전에는 null 이다. */
    volatile ProviderStage provider;
    /** 카드로 받은 아이디나 비밀번호를 칸에 넣고 제출한 횟수다. 인증번호, 보안 질문의 답, 그림 글자만 넣은 제출은 세지 않는다. */
    int submits;
    /**
     * 2단계 인증 요청 단추를 누른 때의 {@link #submits} 와 그 단추 글이다. 서버는 아이디나 비밀번호 제출 한 번 뒤에 한 번만 누르고(누른 뒤 새 문서가 열리거나
     * 인증번호를 틀려도 다시 누르지 않는다), 사람이 카드에서 누른 요청도 여기 남겨 그 뒤 서버가 누르지 않는다. 서버가 누른 단추는 카드에 "다시 보내기" 로
     * 남긴다(설계 「PR8 2단계 인증 요청」, 스펙 DECISION54).
     */
    int requestedAt = -1;
    String requestedLabel;
    /** 지금 요청에서 넣은 인증번호, 보안 질문의 답, 그림 글자다. 그 요청 안에서 시작한 판단의 요약에서 가리고 요청이 끝나면 비운다(설계 DECISION51). */
    List<byte[]> oneTime = List.of();
    /** 이 로그인을 연 다시 로그인의 실행이다. 저장값을 꺼낸 작업 기록의 맥락이 된다. 사람이 카드에서 연 로그인은 null 이다 */
    Long originExecutionId;
    /**
     * 누르기 차례다. 사람이 누른 모든 누르기(아이디와 비밀번호, 인증번호, 답, 단추)와 서버가 스스로 넣거나 누른 때마다 오른다. 판단 자리의 키에 들어가 누르기
     * 앞뒤의 판단을 섞지 않는다(설계 「PR11 접힌 줄과 서버 단계」 의 누르기를 받을 때, {@link com.bifos.assistant.browser.login.domain.JudgeKeys}).
     */
    volatile int presses;
    /** {@link #message} 를 꺼낸 판단이다. 같은 판단이면 문구를 다시 만들지 않는다. */
    JudgeSlot.Result messageFor;
    /** 사이트 거부나 글 없이 돌아온 카드의 사이트 문구다. 넣은 값으로 가린 글이고 없으면 null 이다. */
    String message;
    /**
     * 받은 값으로 로그인하지 못했다(사이트 거부, 접근 제한, 봇 확인, 로그인하지 않은 홈). 로그인이 끝나거나 카드가 닫히거나 값의 수명이 다하면 확인 안 됨으로 한 번
     * 저장한다({@link LoginCards#saveClosed}). 열쇠는 값을 받은 사이트라, 간편 로그인의 계정 값도 그 계정 사이트의 줄로만 간다. 다시 넣는 값과 따로 쥐므로 같은
     * 값을 다시 넣거나 새 값을 넣어도 남는다.
     */
    private final Map<String, Unfinished> unfinished = new ConcurrentHashMap<>();


    /** @param at 사람이 그 값을 낸 때. 그 뒤에 바뀐 저장값은 덮지 않는다 */
    record Unfinished(String host, LoginCredentials values, Instant at) {

        private boolean holds(byte[] name, byte[] secret) {
            return Arrays.equals(values.username(), name) && Arrays.equals(values.password(), secret);
        }


        @Override
        public String toString() {
            return "Unfinished[값 숨김]";
        }
    }


    /**
     * 로그인 탭에 뜬 브라우저 확인 창(alert)의 글이다. 받은 누르기 차례({@link #dialogPresses})가 지금과 같고 그 탭의 문서가 바뀌지 않은 동안 화면 요약마다
     * 맨 앞에 창 글로 들어간다(설계 「오류 창의 글을 모은다」 2). CDP 사건 스레드가 쓴다.
     */
    volatile String dialogText;
    volatile int dialogPresses;
    /** 창 글을 붙인 문서의 {@code timeOrigin} 이다. 글을 받은 뒤 처음 읽은 요약의 값이고 그 전에는 {@code NaN} 이다. */
    volatile double dialogOrigin = Double.NaN;
    /** 닫지 않은 확인 창(confirm, prompt, beforeunload)이 떠 있다. 요약을 읽지 않고 사람이 할 화면으로 본다. */
    volatile boolean dialogOpen;
    /**
     * 제출 뒤 서버가 비밀번호 칸을 비우면서 사라진 글이다. 사이트가 입력이 바뀐 것으로 보고 거절 안내를 지우거나 "비밀번호를 입력해 주세요" 로 바꿔도
     * 판단이 비우기 전 안내를 보게 한다. 그 누르기의 같은 문서에서만 쓰고, 다음 넣기나 원격 화면 열기에 잊는다.
     */
    private Cleared cleared;


    private record Cleared(int presses, double origin, List<LoginScreenDigest.Text> lost) {

        @Override
        public String toString() {
            return "Cleared[글 숨김]";
        }
    }


    /**
     * 카드에서 누른 종류다(설계 「PR11 접힌 줄과 서버 단계」). 있는 동안 카드는 {@code WORKING} 으로 접히고, 카드 읽기는 잠금 없이 접힌 상태를 돌려주며, 다른 누르기
     * 입구는 바쁨으로 거절한다. 뒤 따라가기({@link LoginCardFollow})가 끝이나 사람이 할 단계를 보면 지운다. 없으면 null 이다.
     */
    volatile String pressedKind;
    /**
     * 접은 요청이 넣고 누른 뒤 만든 카드다. 지금 누르기 차례의 판단으로 만든 것이라, 판단 중이 아니면 뒤 따라가기가 다시 읽지 않고 이 카드로 펼친다. 첫 차례에
     * 비운다.
     */
    LoginCardState folded;
    /** 접은 누르기를 받은 때다. 뒤 따라가기의 120초 상한을 센다. */
    volatile Instant pressedAt;
    /**
     * 사람이 보낸 값을 사이트에 넣지 못했다(판단이 고른 칸을 지금 화면에서 찾지 못했거나 넣기 전 경계가 거절했다). 카드를 접지 않고 {@code unfilled} 안내를
     * 보인다. 다음 넣기에 비운다.
     */
    volatile boolean unfilled;
    /** 사람이 카드에서 고른 간편 로그인 단추를 누르지 못했으면 그 방식의 이름이다. 다음 누르기나 넣기, 원격 화면 열기에 비운다. 없으면 null 이다. */
    volatile String unpressed;
    /**
     * 사람이 낸 값을 사이트에 넣지 않은 까닭의 code({@link LoginCardState.RefusedReason#SITE_CHANGED})다. 카드 읽기마다 붙이고 사람의 다음 제출이나 누르기,
     * 원격 화면 열기, "다 했어요" 에 비운다. 서버가 스스로 단추를 누르거나 저장한 값을 넣을 때는 둔다. 없으면 null 이다.
     */
    volatile String refusedReason;
    /** 값을 넣지 않을 때 로그인 화면이 옮겨 가 있던 등록 도메인이다. 화면 호스트에서 계산한 값이고, {@link #refusedReason} 이 있을 때만 뜻이 있다. */
    volatile String refusedSite;
    /**
     * 기다리다 돌아간 「다 했어요」 의 확인이 로그인의 끝이 아니었거나 실패했다. 웹이 원격 화면을 이미 접었으므로 카드 읽기마다 {@code not_done} 안내를 단다.
     * 다음 누르기나 넣기, 원격 화면 열기, 다시 누른 「다 했어요」 에 비운다.
     */
    volatile boolean notDone;
    /** 마지막으로 넣거나 누른 뒤에 사람이 원격 화면을 열었다. 그 뒤 보이는 화면은 카드로 낸 값의 결과인지 알 수 없다. 다음 누르기에 비운다. */
    boolean screenUsed;
    /** 저장 후보를 낸 뒤 사이트가 그 값을 받아들였는지 모르는 채 사람이 원격 화면을 열었다. 새 값을 내거나 화면에서 값을 받으면 거짓이 된다. */
    private boolean valuesDoubted;
    /** 사이트가 아이디와 비밀번호를 받아들인 뒤에만 나오는 단계다. {@code HUMAN} 은 퍼즐처럼 값을 확인하기 전의 화면도 담아 {@link #accepted} 가 따로 본다. */
    private static final Set<LoginStep> ACCEPTED = Set.of(LoginStep.CODE, LoginStep.QUESTION, LoginStep.CONSENT, LoginStep.ACCOUNT);
    /** 사람이 보낸 값을 받은 요청이 잠금을 쥐고 판단하거나 넣는 중이다. 그 사이의 카드 읽기는 바쁨 대신 판단 중을 받는다. */
    volatile boolean submitting;
    /** 낸 값을 넣지 않은 뒤 로그인 탭이 아직 가 있는 다른 사이트의 등록 도메인이다. 까닭을 지운 뒤에도 그 화면의 칸을 보이지 않게 하고, 탭이 원래 사이트로 돌아오면 비운다. */
    String strayedSite;
    /**
     * 마지막 누르기에서 넣고 제출한 아이디와 비밀번호 칸의 종류({@code username}, {@code password})다. 제출 뒤 판단이 이 칸을 모두 다시 고르면 글 없이 돌아온
     * 것이다(설계 「PR11 사이트 거부의 판단」 의 글 없이 돌아옴). 다음 누르기에 비운다.
     */
    Set<String> lastFilled = Set.of();
    /** 이 진행에서 저장한 값으로 아이디나 비밀번호를 넣고 제출했는가. 저장 값은 넣은 뒤 지워 쥐지 않으므로, 다시 넣을 때 저장소에서 한 번 더 꺼낸다(스펙 DECISION122) */
    boolean savedFilled;
    /** 사이트 거부 카드에서 다시 해 보기로 넣을 값이 없어 칸을 다시 보일 때, 칸 위에 그대로 둘 사이트 문구다(스펙 DECISION117). 다음 누르기에 비운다. */
    String retryMessage;
    /** 누르기 동안 로그인 탭의 브라우저 확인 창을 받는 연결을 멈춘다. 받지 않으면 null 이다. */
    Runnable dialogWatch;
    /** 사이트마다 로그인 값을 저장해도 되는지의 답이다. 값이 아니라 {@link #wipe()} 가 지우지 않는다. */
    volatile LoginValueAnswers saving = new LoginValueAnswers();
    /** 받은 값을 저장하지 않은 사이트다. 까닭은 {@link #saving} 의 답에서 나온다. */
    final Set<String> withheldSites = ConcurrentHashMap.newKeySet();
    /** 이 로그인에서 받은 값을 저장했는가. */
    volatile boolean valuesStored;
    /** 저장값을 처음 넣기 직전에 시도를 세는 일이다. {@link #countAttempt} 가 한 번만 한다. */
    Runnable attemptCounter = () -> {
    };
    /** 마지막 저장값 넣기가 저장하지 않는 사이트라 멈췄는가. 멈췄으면 시도나 실패로 세지 않는다. */
    boolean fillWithheld;
    /**
     * 이 로그인 흐름에서 로그인 상태 유지를 켠 채 제출한 사이트(등록 도메인)다. 켠 차례를 지킨다. 값이 아니라 {@link #wipe()} 가 지우지 않고, 로그인이 끝날 때
     * 실행 사건과 답 끝 안내에 쓴다(login-keep 설계 「켠 사실의 기록」).
     */
    final Set<String> keptSites = Collections.synchronizedSet(new LinkedHashSet<>());
    /** 서버가 유지 선택을 누르는 중이다. 그동안 카드 흐름의 창 받기는 창을 적지도 닫지도 않는다(login-keep 설계 「유지 누르기의 확인 창」). */
    volatile boolean keeping;
    /** 유지 선택을 해 본 문서와 요소다. 한 문서에서 한 번만 해 본다. {@code timeOrigin} 과 요소 번호를 함께 적는다. */
    final Set<String> keepTried = Collections.synchronizedSet(new HashSet<>());
    /**
     * 원격 화면의 제출 감지가 마지막 제출에서 받은 유지 선택의 켜짐이다. 서버가 켜 둔 선택이 없었으면 null 이다. 사건 스레드가 잠금 없이 쓰고, 로그인이 끝날
     * 때 참이면 켠 사이트로 센다(login-keep 설계 DECISION5).
     */
    volatile Boolean keptByScreen;
    /** 단추 번호를 이 진행 기록에 묶는 임의 값이다. */
    private final String salt = HexFormat.of().formatHex(randomBytes());


    LoginEntry(BrowserKey browserKey, Instant createdAt) {
        this.browserKey = browserKey;
        this.userId = browserKey.userId();
        this.retainedAt = createdAt;
    }


    /** 사람이 낸 값을 다른 사이트라 넣지 않았다. 잠금 없이 읽는 쪽이 까닭을 보면 사이트도 보게 사이트를 먼저 둔다. */
    void refuse(String movedTo) {
        refusedSite = movedTo;
        refusedReason = LoginCardState.RefusedReason.SITE_CHANGED;
    }


    /** 사람이 카드에서 조작했다. 진행 기록의 잠금을 쥔 쪽이 부른다. */
    void recordHumanActivity(Instant now) {
        retainedAt = now;
        humanActivityAt = now;
    }


    private static byte[] randomBytes() {
        byte[] bytes = new byte[16];
        RANDOM.nextBytes(bytes);
        return bytes;
    }


    /**
     * 넣거나 누르기 직전에 부른다. 누르기 차례를 올리고 앞서 보인 판단과 창 글을 잊는다. 그 뒤의 판단은 새 차례의 키로만 찾으므로 누르기 앞의 판단을 다시 쓰지
     * 않는다(설계 「PR11 접힌 줄과 서버 단계」 의 누르기를 받을 때).
     */
    void pressed() {
        filling();
        shown = null;
    }


    /**
     * 값을 넣기 직전에 부른다. {@link #pressed} 와 같지만 앞서 보인 판단은 넣을 칸을 찾는 데 쓰므로 남긴다. 부르는 쪽이 넣은 뒤 {@link #shown} 을 비운다.
     */
    void filling() {
        presses++;
        // 카드로 넣거나 눌렀으면 사람이 원격 화면에서 돌아왔다
        screenHeld = false;
        folded = null;
        dialogText = null;
        dialogOrigin = Double.NaN;
        dialogOpen = false;
        cleared = null;
        unfilled = false;
        unpressed = null;
        notDone = false;
        screenUsed = false;
        lastFilled = Set.of();
        retryMessage = null;
        firstWaiting = false;
    }


    /** 사람이 원격 화면을 열었다. 앞서 의심한 값은 화면에서 단계가 넘어가도 그대로 의심한다. */
    void screenOpened() {
        screenUsed = true;
        firstWaiting = false;
        valuesDoubted |= !accepted();
    }


    /** 사이트가 카드로 낸 아이디와 비밀번호를 받아들인 단계인가. 사람이 할 화면은 승인을 기다리는 화면을 본 때만 그렇다. */
    private boolean accepted() {
        return step == LoginStep.HUMAN ? approvalSeen : step != null && ACCEPTED.contains(step);
    }


    /** 저장 후보를 새로 받았다. 카드로 냈거나 원격 화면에서 감지한 값이다. */
    void valuesRenewed() {
        valuesDoubted = false;
    }


    /**
     * 로그인이 끝났는데 원격 화면에서 받은 값이 없으면 의심한 저장 후보를 지운다. QR 이나 보안 키패드처럼 제출을 감지하지 못하는 방법으로 로그인했을 수 있어,
     * 앞서 카드로 낸 틀린 값을 확인된 값으로 저장하지 않으려는 것이다. 사이트에 내지 않고 쥐기만 한 값은 확인 안 됨으로 저장하므로 둔다.
     */
    void dropDoubted() {
        if (valuesDoubted && captured.get() == null && password != null && !passwordFromHeld) {
            wipeCurrent();
        }
    }


    /** 접은 누르기를 마쳤다. 누른 종류를 지우고 확인 창 받기를 멈춘다. */
    void unfold() {
        pressedKind = null;
        pressedAt = null;
        folded = null;
        stopDialogs();
    }


    /** 브라우저 확인 창 받기를 멈춘다. */
    void stopDialogs() {
        Runnable stop = dialogWatch;
        dialogWatch = null;
        if (stop != null) {
            stop.run();
        }
    }


    /** 서버가 칸을 비우기 앞뒤의 화면을 비교해 사라진 글을 적어 둔다. 진행 기록의 잠금을 쥔 쪽이 부른다. */
    void cleared(LoginScreenDigest before, LoginScreenDigest after) {
        cleared = before.timeOrigin() == after.timeOrigin()
            ? new Cleared(presses, after.timeOrigin(), before.textsMissingIn(after)) : null;
    }


    /** 칸을 비우며 사라진 글을 잊는다. 사람이 원격 화면에서 직접 하면 그 뒤의 글은 사람이 한 일의 결과다. */
    void forgetCleared() {
        cleared = null;
    }


    /** 이번 누르기에서 사이트가 띄운 브라우저 확인 창의 글을 받았는가. */
    boolean dialogReceived() {
        return dialogText != null && dialogPresses == presses;
    }


    /**
     * 판단에 보일 요약이다. 칸을 비우며 사라진 글을 되살리고 브라우저 확인 창의 글을 붙인다. 비밀번호 칸이 사라졌으면 같은 문서에서 다음 단계로 넘어간
     * 것이라 앞 안내를 돌려놓지 않는다.
     */
    LoginScreenDigest withDialog(LoginScreenDigest read) {
        Cleared change = cleared;
        boolean same = change != null && change.presses() == presses && change.origin() == read.timeOrigin() && read.passwords() > 0;
        return withAlert(same ? read.beforeClear(change.lost()) : read);
    }


    /** 브라우저 확인 창의 글을 붙인 요약이다. 글이 없거나, 다른 누르기 차례에 받았거나, 그 탭의 문서가 바뀌었으면 받은 요약 그대로다. */
    private LoginScreenDigest withAlert(LoginScreenDigest digest) {
        String text = dialogText;
        if (text == null || dialogPresses != presses) {
            return digest;
        }
        if (Double.isNaN(dialogOrigin)) {
            dialogOrigin = digest.timeOrigin();
        } else if (dialogOrigin != digest.timeOrigin()) {
            dialogText = null;
            return digest;
        }
        return digest.withDialog(text);
    }


    /**
     * 칸을 판정하고 값을 넣을 탭이다. 간편 로그인이 계정 단계를 마치고 원래 사이트로 돌아왔으면 돌아온 탭, 계정 로그인 탭이 있으면 그 탭, 아니면 로그인
     * 탭이다(docs/features/browser/in-chat-login/flow.md 의 「간편 로그인」).
     */
    LoginTab working() {
        if (provider != null && provider.backOnSite()) {
            return provider.returned;
        }
        return provider != null && provider.account != null ? provider.account : tab;
    }


    /**
     * 판단하고 카드의 "화면 열기" 로 보일 탭이다. 간편 로그인의 계정 단계가 끝나 원래 사이트로 돌아왔으면 그 사이트 탭, 아니면 마지막으로 고른 판단할 탭, 그것도
     * 없으면 값을 넣는 탭({@link #working()})이다.
     */
    LoginTab judgedTab() {
        if (provider == null) {
            return working();
        }
        return provider.returned != null ? provider.returned : provider.current != null ? provider.current : working();
    }


    /**
     * 그 화면의 판단이 로그인 값을 저장해도 된다고 했는지 적는다. 답은 화면을 연 사이트의 것이고, 제공자 화면이 아닌데 {@code NEVER} 면 로그인 주소의
     * 도메인이 달라도 이 로그인의 원래 사이트에도 적는다. {@code ALLOWED} 는 다른 사이트로 넓히지 않는다. 답이 없으면 앞 답을 바꾸지 않는다.
     */
    void noteValueSaving(String host, LoginJudgment judgment) {
        String screen = LoginSites.site(host).orElse(host);
        if (judgment.valueSaving() == LoginJudgment.ValueSaving.ALLOWED) {
            saving.allow(screen);
        } else if (judgment.valueSaving() == LoginJudgment.ValueSaving.NEVER) {
            saving.never(screen);
            ProviderStage stage = provider;
            if (site != null && judgment.flow().service() != LoginJudgment.Service.PROVIDER && (stage == null || !stage.isAccount(screen))) {
                saving.never(site);
            }
        }
    }


    /** 이 시도를 센다. 여러 번 불러도 한 번만 센다. */
    void countAttempt() {
        Runnable count = attemptCounter;
        attemptCounter = () -> {
        };
        count.run();
    }


    /** 그 사이트에서 받아 낸 값으로 로그인하지 못했다. 사본을 나중에 저장할 값으로 쥔다. 같은 사이트에서 앞서 쥔 값은 지우고, 이미 쥔 값이면 그대로 둔다. */
    void keepUnfinished(String site, String host, byte[] name, byte[] secret, Instant now) {
        if (keepsSame(site, name, secret)) {
            return;
        }
        dropUnfinished(site);
        unfinished.put(LoginSites.key(site), new Unfinished(host, new LoginCredentials(name.clone(), secret.clone()), receivedAt != null ? receivedAt : now));
    }


    /** 이미 쥔 그 값인가. 같은 값을 사람이 나중에 다시 냈으면 받은 때가 달라 거짓이다. */
    boolean keepsSame(String site, byte[] name, byte[] secret) {
        Unfinished kept = unfinished.get(LoginSites.key(site));
        return kept != null && kept.holds(name, secret) && (receivedAt == null || receivedAt.equals(kept.at()));
    }


    /** 판단 전 카드로 받아 쥔 값을 넣을 수 없는 화면을 만났다. 아이디와 비밀번호가 다 있으면 나중에 저장할 값으로 쥔다. */
    void keepHeld(Instant now) {
        if (holdsCredentials(site)) {
            keepUnfinished(site, tab.loginHost(), heldUsername, heldPassword, now);
        }
    }


    /** 끝나거나 닫힐 때 확인 안 됨으로 저장할 값을 쥐고 있는가. */
    boolean keepsUnverified() {
        return !unfinished.isEmpty();
    }


    /** 나중에 저장할 값을 사이트마다 돌려준다. */
    Map<String, Unfinished> unfinished() {
        return Map.copyOf(unfinished);
    }


    /** 그 사이트에서 나중에 저장할 값을 쥐고 있는가. */
    boolean keepsUnfinished(String site) {
        return unfinished.containsKey(LoginSites.key(site));
    }


    /** 그 사이트에서 나중에 저장할 값이 없어졌다. 그 사이트에 값을 저장했거나 저장하지 않을 값이다. */
    void dropUnfinished(String site) {
        Optional.ofNullable(unfinished.remove(LoginSites.key(site))).ifPresent(kept -> kept.values().wipe());
    }


    /** 사이트가 틀린 값이라고 했거나 낸 칸으로 돌아왔다. 마지막에 낸 값이 나중에 저장할 값과 같으면 저장하지 않는다. */
    void rejectUnfinished() {
        String site = valuesSite != null ? valuesSite : workingSite();
        Unfinished kept = unfinished.get(LoginSites.key(site));
        if (kept != null && kept.holds(username, password)) {
            dropUnfinished(site);
        }
    }


    /** 카드에 보일 저장 표시다. 저장하지 않기로 했으면 {@link LoginCardState#withValueSaving} 이 뺀다. */
    String savedMark() {
        return keepsUnverified() ? LoginCardMarks.UNVERIFIED : null;
    }


    /** 로그인하지 못한 값을 지금 값을 넣는 화면에 다시 넣으려고 쥔 값으로 둔다. 그 화면의 사이트에서 받은 값이 없으면 그대로 두고 거짓이다. */
    boolean reholdRejected() {
        String site = workingSite();
        Unfinished kept = unfinished.get(LoginSites.key(site));
        if (kept == null || provider != null && (provider.account == null || provider.backOnSite())) {
            return false;
        }
        wipeCurrent();
        heldUsername = kept.values().username().clone();
        heldPassword = kept.values().password().clone();
        heldSite = site;
        return true;
    }


    /**
     * 지금 값을 넣는 화면의 줄(등록 도메인)이다. 간편 로그인의 계정 화면이면 계정 사이트이고, 원래 사이트로 돌아온 뒤면 돌아온 화면의 등록 도메인이다. 값 넣기의
     * 경계가 이 줄 밖의 화면을 거절하므로, 계정 사이트의 값과 원래 사이트의 값이 서로의 화면에 들어가지 않는다.
     */
    String workingSite() {
        if (provider != null && provider.backOnSite()) {
            return provider.returnedSite != null ? provider.returnedSite : site;
        }
        return provider != null && provider.account != null ? provider.accountSite : site;
    }


    /**
     * 저장 후보(아이디와 비밀번호)를 넣은 줄과 호스트를 적는다. 후보가 다른 줄의 것이면 참이고, 부르는 쪽이 앞 후보를 그 줄에 저장하거나 지운 뒤 새 값을
     * 둔다. 계정 사이트 비밀번호 뒤에 원래 사이트 비밀번호를 받아도 두 값이 한 줄에 섞이지 않는다.
     */
    boolean valuesElsewhere(String nextSite) {
        return valuesSite != null && !valuesSite.equals(nextSite) && (password != null || (username != null && username.length > 0));
    }


    /** 잠금을 {@link #LOCK_WAIT} 까지 기다려 잡는다. 잡았으면 참이고 부르는 쪽이 푼다. */
    boolean lockSoon() {
        return lockWithin(LOCK_WAIT);
    }


    /** 잠금을 그 시간까지 기다려 잡는다. 잡았으면 참이고 부르는 쪽이 푼다. */
    private boolean lockWithin(Duration wait) {
        try {
            return lock.tryLock(wait.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return false;
        }
    }


    /**
     * 앞선 요청의 판단과 접힌 카드의 뒤 따라가기가 끝나기를 {@code wait} 까지 기다려 잠금을 잡는다. 잡았으면 참이고 부르는 쪽이 푼다. 뒤 따라가기는 잠금을
     * 잠깐씩만 잡으므로, 접힌 표시가 남아 있으면 잡은 잠금을 놓고 다시 기다린다. 기록이 닫혔거나 로그인이 끝났으면 접힌 표시를 기다리지 않는다.
     */
    boolean lockSettled(Duration wait) {
        long deadline = System.nanoTime() + wait.toNanos();
        while (lockWithin(Duration.ofNanos(Math.max(0, deadline - System.nanoTime())))) {
            if (pressedKind == null || ended || finished) {
                return true;
            }
            lock.unlock();
            if (System.nanoTime() >= deadline) {
                return false;
            }
            BrowserLoginDriver.sleep(SETTLE_POLL);
        }
        return false;
    }


    /** 사람 할 일이 남은 카드다. 사람이 마쳤다고 하면 로그인 탭을 다시 판단한다. */
    boolean pendingApproval() {
        return tab != null && step == LoginStep.HUMAN && !finished && !reenter && !unsaved;
    }


    /**
     * 카드를 닫기 전에 로그인 탭의 판단이 끝을 봐야 하는가. 로그인 탭이 있으면 값 칸을 보이는 단계만 빼고 모두 그렇다. 새 문서로 바뀐 직후에는 판단이 아직 없어
     * 판정 식의 단계({@code LEFT} 등)만 남으므로, 확인할 단계를 하나씩 고르지 않는다. 사람의 말만으로 닫으면 로그인하지 않은 채 일이 이어진다.
     * 탭이 다른 사이트로 옮겨 갔으면({@link #strayedSite}) 단계가 값 칸이어도 카드는 칸을 가리고 보이므로 확인한다.
     */
    boolean unconfirmed() {
        return tab != null && !finished && !reenter && !unsaved && (strayedSite != null || !asksValues(step));
    }


    /** 카드가 값 칸을 보이는 단계인가. */
    static boolean asksValues(LoginStep step) {
        return step != null && VALUE_STEPS.contains(step);
    }


    /** 받은 값이 그 때보다 먼저 왔는가. 잠금 없이 읽는 점검이 다른 요청의 바꾸기와 겹쳐도 한 번만 읽는다. */
    boolean valuesOutlived(Instant cutoff) {
        Instant at = valuesAt;
        return at != null && at.isBefore(cutoff);
    }


    /**
     * 카드에 올린 단추 하나다. 판단한 문서({@code origin})의 요소이고, 다시 보내는 단추인지를 함께 둔다. {@code account} 는 계정 고르기 항목이면 그 안의 글
     * 덩어리이고 아니면 빈 목록이다. 사람이 그 항목을 누르면 기억할 HMAC 을 만든다. 덩어리는 {@link #toString()} 에 내지 않는다.
     */
    record Pick(LoginScreenDigest.Element element, LoginScreenDigest.Doc doc, boolean resend, List<String> account) {

        Pick {
            account = List.copyOf(account);
        }


        /** 계정 항목이 아닌 단추다. */
        Pick(LoginScreenDigest.Element element, LoginScreenDigest.Doc doc, boolean resend) {
            this(element, doc, resend, List.of());
        }


        @Override
        public String toString() {
            return "Pick[" + element.n() + ", 글 숨김]";
        }
    }

    /**
     * 사람이 카드에서 누른 화면 단추의 자리다. 탭, 문서({@code timeOrigin}), 요소 번호와 글, 누른 때({@link System#nanoTime()})다. 글은
     * {@link #toString()} 에 내지 않는다.
     */
    record Pressed(String tab, double origin, int n, String label, long at) {

        @Override
        public String toString() {
            return "Pressed[" + n + ", 글 숨김]";
        }
    }


    /**
     * 판단이 승인 화면이라고 본 결과로 카드에 보일 승인 화면을 정해 돌려준다. 승인 화면이 아니면 null 이다. 시간 지남은 판단의 {@code expired} 만 정한다. 안내 글은
     * 요약의 글 덩어리를 100자에서 자르고, 남은 초는 판단한 뒤 지난 시간을 뺀다. 단추 번호는 (탭, 문서, 차례, 글)과 이 기록의 임의 값으로 만들어 같은
     * 문서의 같은 단추는 다시 읽어도 같다. 로그인 탭이 없으면 누를 곳이 없어 단추를 내지 않는다. 기록에는 요소만 둔다(설계 「PR6 승인 화면 읽기」, 「PR8 단계와 카드」).
     */
    LoginApproval approval(String tab, JudgeSlot.Result result, Instant now) {
        actions.clear();
        LoginJudgment judgment = result.judgment();
        if (judgment == null || !judgment.login() || judgment.stage() != JudgeStage.APPROVAL) {
            return null;
        }
        LoginScreenDigest digest = result.digest();
        approvalSeen = true;
        approvalOrigin = digest.timeOrigin();
        List<String> guide = judgment.guide().stream().map(n -> digest.texts().stream().filter(text -> text.n() == n).findFirst())
            .flatMap(Optional::stream).map(text -> text.text().length() <= 100 ? text.text() : text.text().substring(0, 100)).toList();
        Integer remaining = judgment.remainingSeconds() == null ? null
            : (int)Math.max(0, judgment.remainingSeconds() - Duration.between(result.judgedAt(), now).toSeconds());
        List<LoginApproval.Action> shown = new ArrayList<>();
        for (LoginJudgment.Button button : judgment.pressable()) {
            Optional<LoginScreenDigest.Element> element = digest.element(button.n()).filter(found -> pressable(found, digest));
            Optional<String> label = element.flatMap(found -> shownLabel(result, found.n()));
            if (this.tab == null || label.isEmpty()) {
                continue;
            }
            boolean resend = button.use() == ButtonUse.RESEND || Integer.valueOf(button.n()).equals(judgment.resend());
            String id = elementId("approval", tab, digest.timeOrigin(), button.n(), element.get().label());
            actions.put(id, new Pick(element.get(), digest.docOf(element.get()).orElseThrow(), resend));
            shown.add(new LoginApproval.Action(id, label.get(), resend, button.use() == null ? null : button.use().name()));
        }
        return new LoginApproval(guide, remaining, judgment.expired(), shown);
    }


    /**
     * 승인 화면 밖의 사람 할 일에서 판단이 고른 화면 단추를 카드 단추로 만든다(docs/features/browser/in-chat-login/flow.md 의 「로그인 고리」). 금지 쓰임은
     * 빼고, 누를 수 있는 요소이며 글이 있는 단추만이다. 사람이 고르면 같은 문서의 같은 단추를 누르도록 진행 기록에 둔다. 로그인 탭이 없으면 빈 목록이다.
     */
    List<LoginApproval.Action> choices(String tab, JudgeSlot.Result result) {
        LoginJudgment judgment = result.judgment();
        if (judgment == null || this.tab == null) {
            return List.of();
        }
        LoginScreenDigest digest = result.digest();
        List<LoginApproval.Action> shown = new ArrayList<>();
        for (LoginJudgment.Button button : judgment.pressable()) {
            Optional<LoginScreenDigest.Element> element = digest.element(button.n()).filter(found -> pressable(found, digest));
            Optional<String> label = element.flatMap(found -> shownLabel(result, found.n()));
            if (label.isEmpty()) {
                continue;
            }
            boolean resend = button.use() == ButtonUse.RESEND;
            String id = elementId("choice", tab, digest.timeOrigin(), button.n(), element.get().label());
            actions.put(id, new Pick(element.get(), digest.docOf(element.get()).orElseThrow(), resend));
            shown.add(new LoginApproval.Action(id, label.get(), resend, button.use() == null ? null : button.use().name()));
        }
        return shown;
    }


    /**
     * 카드 단추에 보일 화면 글이다. 쥔 값(아이디 등)이 든 자리는 가린 표시로 바꾼다. 가린 표시뿐이거나 대소문자만 다른 쥔 값이 남은 글이면 빈 값이고 그 단추는
     * 카드에 올리지 않는다.
     */
    private Optional<String> shownLabel(JudgeSlot.Result result, int n) {
        List<String> held = LoginJudging.held(this);
        return result.masked().masked(held).element(n).map(LoginScreenDigest.Element::label)
            .filter(label -> LoginScreenDigest.shownText(label.replace(LoginScreenDigest.MASK, " "), held, Integer.MAX_VALUE).isPresent());
    }


    /** 승인 화면에서 누를 수 있는 요소인가. 단추 모양이거나 같은 호스트로 가는 링크다. 다른 호스트로 가는 링크는 누르지 않는다. */
    static boolean pressable(LoginScreenDigest.Element element, LoginScreenDigest digest) {
        return !element.disabled() && digest.docOf(element).isPresent()
            && (element.button() || (element.link() && (element.href().isEmpty() || element.href().equals(digest.hostOf(element)))));
    }


    /** 다시 보내는 단추다. 판단의 {@code resend} 이거나 쓰임이 다시 보내기인 단추이고, 없으면 빈 값이다. */
    Optional<Pick> resend() {
        return Optional.ofNullable(shown).filter(result -> result.judgment() != null && result.judgment().login()).flatMap(result -> {
            LoginJudgment judgment = result.judgment();
            Integer n = judgment.resend() != null ? judgment.resend()
                : judgment.buttons().stream().filter(button -> button.use() == ButtonUse.RESEND).map(LoginJudgment.Button::n).findFirst().orElse(null);
            return result.digest().element(n).filter(element -> pressable(element, result.digest()))
                .flatMap(element -> result.digest().docOf(element).map(doc -> new Pick(element, doc, true)));
        });
    }


    /**
     * 카드에 올린 화면 단추의 번호다. (탭, 문서, 요소 번호, 글)과 이 기록의 임의 값으로 만들어 같은 문서의 같은 단추는 다시 읽어도 같고, 다른 기록이나 화면의
     * 번호로는 누르지 못한다.
     */
    String elementId(String kind, String tab, double origin, int n, String label) {
        return Sha256.hex16(salt + "\n" + kind + "\n" + tab + "\n" + origin + "\n" + n + "\n" + label);
    }


    /** 가리기용으로 쥔 저장 아이디를 지운다. 로그인 탭을 닫을 때 부른다. */
    void forgetSaved() {
        if (savedUsername != null) {
            Arrays.fill(savedUsername, (byte)0);
        }
        savedUsername = null;
    }


    /** 승인 화면의 기억을 모두 지운다. 사람이 값을 다시 넣었거나 처음부터 다시 할 때다. */
    void forgetApproval() {
        approvalSeen = false;
        actions.clear();
    }


    /** 판단 전 카드로 받은 아이디와 비밀번호를 그 카드가 보이던 사이트와 함께 쥔다. 다른 사이트에서 받아 쥔 값과는 섞지 않는다. */
    void hold(LoginValues values, String site) {
        heldFor(site);
        values.get("username").ifPresent(value -> heldUsername = replace(heldUsername, value));
        values.get("password").ifPresent(value -> heldPassword = replace(heldPassword, value));
        heldSite = site;
    }


    /**
     * 쥔 값을 그 사이트에 쓸 수 있는가. 쥔 값을 넣거나 저장하는 길은 모두 여기를 거친다. 값을 받은 카드의 사이트가 다르면 다시 쓰이지 않게 지운다. 로그인 탭을
     * 열어 사이트가 정해질 때도 불러 다른 사이트의 값을 바로 지운다.
     */
    boolean heldFor(String site) {
        if (heldUsername == null && heldPassword == null) {
            return false;
        }
        if (LoginSites.key(heldSite).equals(LoginSites.key(site))) {
            return true;
        }
        dropHeld();
        return false;
    }


    /** 그 사이트에서 받아 쥔 칸({@code username}, {@code password})이 있는가. */
    boolean holds(String site, String kind) {
        return heldFor(site) && heldValue(kind) != null;
    }


    /** 그 사이트에서 받아 쥔 아이디와 비밀번호가 모두 있는가. 빈 아이디는 없는 것으로 본다. */
    boolean holdsCredentials(String site) {
        return holds(site, "username") && heldUsername.length > 0 && holds(site, "password");
    }


    /** 그 사이트에서 받아 쥔 칸들의 복사본이다. 칸 하나라도 없으면 빈 값이다. 부르는 쪽이 쓴 뒤 지운다. */
    Optional<LoginValues> heldCopy(String site, String... kinds) {
        if (!Stream.of(kinds).allMatch(kind -> holds(site, kind))) {
            return Optional.empty();
        }
        Map<String, byte[]> copies = new HashMap<>();
        for (String kind : kinds) {
            copies.put(kind, heldValue(kind).clone());
        }
        return Optional.of(new LoginValues(copies));
    }


    private byte[] heldValue(String kind) {
        return "username".equals(kind) ? heldUsername : heldPassword;
    }


    /** 판단 입력과 카드 글에서 가릴 쥔 값이다. 로그인하지 못해 따로 쥔 값도 가린다. 사이트에 넣거나 저장하는 데 쓰지 않는다. */
    List<byte[]> heldToMask() {
        return Stream.concat(Stream.of(heldUsername, heldPassword).filter(Objects::nonNull),
            unfinished.values().stream().flatMap(kept -> Stream.of(kept.values().username(), kept.values().password()))).toList();
    }


    /** 판단 전 카드로 받아 쥔 아이디와 비밀번호를 0 으로 채워 지운다. */
    void dropHeld() {
        for (byte[] value : new byte[][] {heldUsername, heldPassword}) {
            if (value != null) {
                Arrays.fill(value, (byte)0);
            }
        }
        heldUsername = null;
        heldPassword = null;
        heldSite = null;
    }


    /**
     * 쥔 아이디와 비밀번호를 저장 후보가 빈 칸에만 옮긴다. 사이트에 넣지 않고 마친 로그인을 저장할 때 쓴다. 카드로 고쳐 실제로 제출한 값이 있으면 그 값이
     * 먼저다.
     *
     * @param site 저장 후보를 저장할 줄. 쥔 값을 받은 사이트가 다르면 옮기지 않고 지운다
     */
    void useHeld(String site) {
        if (!heldFor(site)) {
            return;
        }
        if (heldUsername != null && (username == null || username.length == 0)) {
            username = heldUsername.clone();
        }
        if (heldPassword != null && password == null) {
            password = heldPassword.clone();
            passwordFromHeld = true;
        }
    }


    /**
     * 사이트에 넣고 제출했거나 원격 화면에서 감지한 비밀번호로 저장 후보를 바꾼다. 앞선 값은 지운다. 새 값이 앞서 넣은 저장값을 대신하므로 저장값 확인 표시도 지운다.
     * 새 값이 수명 10분이 지나 지워진 뒤 끝나도 넣었던 저장값을 확인된 것으로 기록하지 않게 하려는 것이다.
     */
    void usePassword(byte[] value) {
        password = replace(password, value);
        passwordFromHeld = false;
        savedValuesSite = null;
    }


    /**
     * 카드로 받아 그 사이트에 낸 아이디로 저장 후보를 바꾼다. 비밀번호 없이 다른 아이디만 냈으면 앞 아이디와 함께 받은 비밀번호, 쥔 값, 저장값 확인 표시를 지운다.
     * 휴대폰 승인처럼 비밀번호를 내지 않고 끝나면 새 아이디가 앞 계정의 비밀번호와 한 쌍으로 저장되기 때문이다.
     *
     * @param alone 비밀번호 없이 아이디만 냈는가
     */
    void useUsername(byte[] value, String site, boolean alone) {
        if (alone && !Arrays.equals(username, value)) {
            if (password != null) {
                Arrays.fill(password, (byte)0);
            }
            password = null;
            passwordFromHeld = false;
        }
        if (alone && heldUsername != null && !Arrays.equals(heldUsername, value)) {
            dropHeld();
        }
        if (alone && site.equals(savedValuesSite) && !Arrays.equals(savedUsername, value)) {
            savedValuesSite = null;
        }
        username = replace(username, value);
    }


    /** 앞선 값을 지우고 새 값의 사본을 돌려준다. */
    static byte[] replace(byte[] old, byte[] value) {
        if (old != null) {
            Arrays.fill(old, (byte)0);
        }
        return value.clone();
    }


    /**
     * 끝난 로그인에서 서버가 켠 사이트를 origin 실행에 적고 켠 사이트를 비운다(login-keep 설계 「켠 사실의 기록」). 같은 로그인을 두 끝 자리(저장한 로그인을
     * 넣은 끝과 카드의 끝)가 함께 지나도 한 번만 적게 하려는 것이다. origin 은 다시 로그인의 실행이 있으면 그것이고 없으면 카드를 낸 실행이다. 둘 다
     * 없거나 켠 사이트가 없으면 적지 않는다. 적기가 실패해도 로그인 흐름을 막지 않는다.
     */
    void reportKept(LoginKeepRecords records) {
        List<String> sites;
        synchronized (keptSites) {
            sites = List.copyOf(keptSites);
            keptSites.clear();
        }
        Long origin = originExecutionId != null ? originExecutionId : judgeOrigin;
        if (origin == null || sites.isEmpty()) {
            return;
        }
        try {
            records.kept(userId, origin, sites);
        } catch (RuntimeException ex) {
            log.warn("login keep record failed sites={} cause={}", sites.size(), FailureCause.trace(ex));
        }
    }


    /**
     * 제출 감지가 보낸 값을 둔다. CDP 사건 스레드가 부른다. 아이디를 모르면 빈 바이트다. 앞서 받은 값은 지운다. 그 제출의 유지 선택이 켜져 있지 않으면 앞서 켠 사이트
     * 기록에서 그 사이트를 뺀다. 아이디 없는 제출은 앞 제출과 같은 비밀번호 칸일 때만 비밀번호를 바꾸고 앞 아이디를 이어받는다. 로그인 뒤의 2차 비밀번호나
     * PIN 처럼 다른 칸이면 앞 값과 유지 기록을 그대로 둔다.
     */
    void capture(LoginValues values, Instant now) {
        capture(values, now, null, null);
    }


    /**
     * @param site 감지를 건 화면의 줄(등록 도메인). 모르면 null 이고 저장할 때 로그인 사이트 줄이다
     * @param host 감지를 건 화면의 호스트
     */
    synchronized void capture(LoginValues values, Instant now, String site, String host) {
        try {
            Optional<byte[]> password = values.get("password");
            Optional<byte[]> typedName = values.get("username");
            Captured before = captured.get();
            boolean otherField = typedName.isEmpty() && before != null && !before.samePasswordField(site, host, values.passwordField());
            if (password.isPresent() && !otherField && !ended && !finished
                && (site == null || site.equals(workingSite()))
                && (host == null || host.equals(working().loginHost()))) {
                valuesAt = valuesAt == null ? now : valuesAt;
                receivedAt = now;
                keptByScreen = values.keep().orElse(null);
                if (!Boolean.TRUE.equals(keptByScreen)) {
                    // 사람이 유지를 끄고 냈거나 켜짐을 모르는 제출이다. 앞서 카드 제출에서 켠 기록도 이 제출로 무효다(login-keep 설계 「원격 화면」)
                    keptSites.remove(site != null ? site : workingSite());
                }
                byte[] username = typedName.orElseGet(() -> before == null ? new byte[0] : before.values().username()).clone();
                String field = values.passwordField().orElse(null);
                Captured next = new Captured(site, host, new LoginCredentials(username, password.get().clone()), field);
                if (captured.compareAndSet(before, next)) {
                    Optional.ofNullable(before).ifPresent(Captured::wipe);
                } else {
                    // 그사이 다른 스레드가 앞 값을 꺼내 갔다. 이어받은 아이디가 이미 지워진 바이트일 수 있어 이번에 낸 것만 둔다
                    next.wipe();
                    byte[] own = typedName.orElseGet(() -> new byte[0]).clone();
                    captured.set(new Captured(site, host, new LoginCredentials(own, password.get().clone()), field));
                }
            }
        } finally {
            values.wipe();
        }
    }


    /** 진행 기록이 든 카드 값 가운데 고른 칸의 복사본이다. 칸 하나라도 값이 없으면 비어 있다. 부르는 쪽이 넣은 뒤 지운다. */
    /**
     * 판단이 고른 아이디, 비밀번호 칸을 이 진행이 앞서 넣었고 그 값을 다시 넣을 수 있는가. 받은 값을 쥐고 있거나, 저장 값으로 넣은 진행이고 {@code savedRefillable} 이 참(저장 값이 있고 시도 상한 아래)이면 참이다. 저장 값은 넣을 때
     * 저장소에서 꺼내 시도 상한에 센다. 간편 로그인 진행이나 고른 칸이 없으면 거짓이다.
     */
    boolean canJoin(List<String> fields, BooleanSupplier savedRefillable) {
        if (fields.isEmpty() || provider != null || !lastFilled.containsAll(fields)) {
            return false;
        }
        boolean held = fields.stream().allMatch(kind -> {
            byte[] value = "username".equals(kind) ? username : "password".equals(kind) ? password : null;
            return value != null && value.length > 0;
        });
        // 저장 값으로 넣은 진행도 상한(1시간 3번)에 닿았으면 다시 꺼내지 못한다. 그때 답만 받으면 같은 카드가 되풀이된다
        return held || savedFilled && savedRefillable.getAsBoolean();
    }


    Optional<LoginValues> heldValues(List<String> fields) {
        Map<String, byte[]> values = new HashMap<>();
        for (String kind : fields) {
            byte[] value = "username".equals(kind) ? username : "password".equals(kind) ? password : null;
            if (value == null || value.length == 0) {
                values.values().forEach(copy -> Arrays.fill(copy, (byte)0));
                return Optional.empty();
            }
            values.put(kind, value.clone());
        }
        return values.isEmpty() ? Optional.empty() : Optional.of(new LoginValues(values));
    }


    /**
     * 제공자 계정에서 받은 값을 별도 저장 후보로 분리한다. 원래 사이트에 새 입력을 받기 전에는 제공자 값을 사이트에 저장하지 않는다. 제공자 화면으로 갔다가 다시
     * 돌아올 수 있어, 계정 사이트가 받은 값만 옮기고 원래 사이트가 받은 값과 앞서 분리한 표시는 그대로 둔다.
     */
    synchronized void providerReturned(LoginTab returned, LoginForm.Progress fresh) {
        // 원래 사이트의 새 화면에는 아직 낸 값이 없다
        following = false;
        boolean again = provider.separated;
        provider.separated = true;
        dropDoubted();
        // 값을 낸 뒤 계정 로그인 탭이 다른 등록 도메인으로 바뀌었을 수 있다. 지금 계정 사이트가 아니라 값을 받은 사이트의 줄에 둔다
        boolean mine = valuesSite == null || provider.isAccount(valuesSite);
        String receivedSite = valuesSite != null ? valuesSite : provider.accountSite;
        Captured capturedValues = captured.get();
        // 돌아온 사이트 화면에 감지를 건 뒤 받은 값은 원래 사이트의 것이라 감지에 남긴다
        if (capturedValues != null && (capturedValues.site() == null || provider.isAccount(capturedValues.site()))
            && captured.compareAndSet(capturedValues, null)) {
            if (capturedValues.site() != null && !capturedValues.site().equals(receivedSite)) {
                // 카드로 낸 값과 다른 사이트의 화면에서 받았다. 섞지 않고 받은 사이트의 줄에 따로 둔다
                receive(capturedValues.site(), capturedValues.host(), capturedValues.values());
            } else if (mine) {
                LoginCredentials got = capturedValues.values();
                if (got.username().length > 0) {
                    username = replace(username, got.username());
                }
                usePassword(got.password());
            }
            capturedValues.wipe();
        }
        if (mine) {
            boolean typed = submits > 0 || username != null || password != null;
            if (receivedSite != null) {
                ProviderStage.AccountRow row = provider.row(receivedSite);
                row.typed = again ? row.typed || username != null || password != null : typed;
                if (provider.account != null && (username != null || password != null)) {
                    row.receive(valuesHost != null ? valuesHost : provider.account.loginHost(), username, password, newPassword);
                }
            }
            for (byte[] value : new byte[][] {username, password}) {
                if (value != null) {
                    Arrays.fill(value, (byte)0);
                }
            }
            username = null;
            password = null;
            passwordFromHeld = false;
            valuesSite = null;
            valuesHost = null;
        }
        if (provider.isAccount(savedValuesSite)) {
            provider.row(savedValuesSite).savedUsed = true;
            savedValuesSite = null;
        } else if (!again) {
            savedValuesSite = null;
        }
        dropHeld();
        if (Boolean.TRUE.equals(keptByScreen)) {
            keptSites.add(workingSite());
        }
        keptByScreen = null;
        provider.returned = returned;
        keepSubmitted();
        progress = fresh;
        newPassword = false;
        if (!again) {
            submits = 0;
            provider.accountSubmits = 0;
        } else if (mine) {
            provider.accountSubmits = submits;
        }
        savedFilled = false;
        requestedAt = -1;
        requestedLabel = null;
        forgetApproval();
        // 서버가 복귀를 알아챈 것이지 사람이 원격 화면에서 돌아온 것이 아니다. 쥔 표시를 그대로 둔다(login-keep 스펙 REQ4)
        boolean held = screenHeld;
        pressed();
        screenHeld = held;
    }


    /** 원격 화면에서 받은 계정 사이트의 값을 받은 사이트의 줄에 둔다. */
    private void receive(String site, String host, LoginCredentials got) {
        ProviderStage.AccountRow row = provider.row(site);
        row.typed = true;
        row.receive(host, got.username().length > 0 ? got.username() : null, got.password(), newPassword);
    }


    /** 값을 내고 그 결과를 따라가는 중인가. 진행 기록이 바뀌기 전에도 판단에 냈다고 알리려고 둔다. */
    boolean following;


    /** 값을 냈다는 것만 적는다. 진행 기록은 바꾸지 않는다. */
    void markSubmitted() {
        submittedBeforeReturn = true;
    }


    /** 진행 기록을 새로 잡기 전에, 앞 화면에 냈으면 이 흐름에서 냈다는 것을 남긴다. */
    void keepSubmitted() {
        submittedBeforeReturn = submittedInFlow();
    }


    /** 이 로그인 흐름에서 한 번이라도 값을 제출했는가. 화면이 돌아오거나 옮겨 가기 전의 제출도 센다. 유지 켜기와 유지 질문 누르기, 한 번 쓰는 값의 경계가 본다. */
    boolean submittedInFlow() {
        return submittedBeforeReturn || progress.submitted().isPresent();
    }


    /** 지금 값을 넣는 화면이 아이디나 비밀번호를 마지막으로 낸 사이트의 것인가. */
    boolean submittedHere() {
        return workingSite().equals(credentialsSite);
    }


    /** 저장 후보가 계정 사이트의 것이면 그 사이트의 자리로 옮긴다. 같은 사이트의 값이 두 곳에 남아 옛 값이 새 값을 덮지 않게 한다. */
    void moveToAccountRow(String host) {
        if (provider == null || !provider.isAccount(valuesSite) || passwordFromHeld || (username == null && password == null)) {
            return;
        }
        ProviderStage.AccountRow row = provider.row(valuesSite);
        row.typed = true;
        row.receive(host, username, password, newPassword);
        for (byte[] value : new byte[][] {username, password}) {
            if (value != null) {
                Arrays.fill(value, (byte)0);
            }
        }
        username = null;
        password = null;
    }


    /** 쥔 값을 모두 지운다. 저장할 값이 있으면 부르는 쪽이 먼저 {@link LoginCards#saveClosed} 를 부른다. */
    void wipe() {
        unfinished.keySet().forEach(this::dropUnfinished);
        forgetValues();
    }


    /** 다음 로그인에 쓰지 않을 저장 후보를 지운다. 로그인하지 못해 나중에 저장할 값과 그 수명은 남긴다. */
    void forgetValues() {
        if (provider != null) {
            provider.wipeValues();
        }
        wipeCurrent();
        valuesAt = unfinished.isEmpty() ? null : valuesAt;
    }


    /** 현재 사이트가 거부한 값만 지운다. 앞서 인증한 제공자 후보와 그 만료 시각은 유지한다. */
    void wipeCurrent() {
        Optional.ofNullable(captured.getAndSet(null)).ifPresent(Captured::wipe);
        for (byte[] value : new byte[][] {username, password}) {
            if (value != null) {
                Arrays.fill(value, (byte)0);
            }
        }
        username = null;
        password = null;
        passwordFromHeld = false;
        dropHeld();
        valuesSite = null;
        valuesHost = null;
    }


    @Override
    public String toString() {
        return "BrowserLogins.LoginEntry[값 숨김]";
    }
}
