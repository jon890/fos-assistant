package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.login.application.dto.CardLoginRevision;
import com.bifos.assistant.browser.login.application.dto.CardFill;
import com.bifos.assistant.browser.login.application.dto.ReceivedLogin;
import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.login.application.dto.LoginCardMarks;
import com.bifos.assistant.browser.login.application.dto.LoginCardState;
import com.bifos.assistant.browser.login.application.dto.LoginApproval;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.application.dto.LoginValues;
import com.bifos.assistant.browser.login.application.port.LoginKeepRecords;
import com.bifos.assistant.browser.login.domain.JudgeSlot;
import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.LoginJudgment;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.login.domain.type.ButtonUse;
import com.bifos.assistant.browser.login.domain.type.JudgeStage;
import com.bifos.assistant.browser.login.domain.type.JudgeStatus;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.shared.error.FailureCause;
import com.bifos.assistant.shared.util.Sha256;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;
import java.util.concurrent.locks.ReentrantLock;
import java.util.stream.Stream;

/** {@link BrowserLogins} 의 진행 기록 하나다. {@link #lock} 을 쥔 쪽만 칸을 바꾼다. {@link #toString()} 은 값을 내지 않는다. */
@Slf4j
final class LoginEntry {
    /** 사람이 직접 해야 끝나는 단계다. 화면을 열지 않았어도 다시 로그인이 여기서 멈춘다. */
    private static final Set<LoginStep> PERSON_STEPS = EnumSet.of(LoginStep.CODE, LoginStep.HUMAN, LoginStep.QUESTION, LoginStep.CAPTCHA, LoginStep.CONSENT);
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
    /** 원격 화면에서 받은 비밀번호를 저장하기 전에, 그 화면의 늦은 판단을 기다리는 상한이다. */
    static final Duration SCREEN_JUDGE_WAIT = Duration.ofSeconds(30);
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
    /** 카드의 첫 제출 전부터 끝까지 유지한다. 화면을 다시 열거나 승인 표시가 사라져도 되돌리지 않는다. */
    private CardLoginRevision stopped;
    private Instant cardStarted;
    private String cardSite;
    private volatile boolean cannotResume;
    private volatile LoginJudgment freshSuccess;
    private volatile boolean passwordSubmitted;

    /** 잠금을 쥔 카드 읽기가 마지막으로 돌려준 카드다. 다른 요청이 잠금을 쥔 동안의 읽기가 같은 단계면 이 카드를 돌려준다. */
    volatile LoginCardState viewed;
    /** 로그인 탭이 없는 카드가 비서가 보던 탭에서 마지막으로 보인 단계다. 아직 보인 적이 없으면 null 이다. {@link #step} 은 로그인 탭의 단계라 따로 둔다. */
    LoginStep stuckStep;
    /** 사람이 마지막으로 낸 값이다. 로그인이 끝나면 받은 사이트의 줄에 저장한다. 바꿀 때는 {@link #submitted} 처럼 새 묶음으로 바꾼다. 없으면 null 이다. */
    volatile ReceivedLogin current;
    /**
     * "판단 전" 기본 칸 카드로 받아 아직 사이트에 넣지 않은 값이다(in-chat-login 설계 「PR10 저장한 로그인 먼저」). 아이디만 먼저 받는 화면의 다음 칸, 쿠키로 이미
     * 로그인된 화면이나 원격 화면으로 마친 로그인의 저장에 쓴다. 간편 로그인으로 끝나면 쓰지 않는다. 받은 때부터 10분, 끝, 카드 닫힘 가운데 먼저 오는 때
     * 지운다. 없으면 null 이다. 다른 사이트에 넣거나 저장하지 않도록 밖에서는 사이트를 받는 메서드로만 쓴다({@link #heldFor}).
     */
    private volatile ReceivedLogin held;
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
     * 비서가 저장 로그인으로 다시 로그인하는 흐름이면 시작한 뒤 사람이 카드의 원격 화면을 열었는지 묻는다. 참이면 다음 값 넣기와 제출, 누르기를 하지 않는다.
     * 카드에서 사람이 하는 흐름은 늘 거짓이다.
     */
    volatile BooleanSupplier taken = () -> false;
    /** 로그인 입구를 눌러 들어온 로그인 탭이다. 처음 주소로 다시 열면 입구부터 다시 들어간다({@link LoginEntrance#reenter}). */
    boolean entered;
    /** 입구를 눌러도 로그인 화면으로 들어가지 못해 처음 화면으로 돌아왔는가. 카드가 그 화면을 읽으며 같은 입구를 또 누르면 간편 로그인 단추가 사라지므로 더 누르지 않는다. */
    boolean entranceLeft;
    /** 사람이 원격 화면에 마지막으로 입력한 시각을 읽는다({@link ProviderSteps#screenInput}). 카드의 진행 기록에만 붙인다. 붙이지 않았으면 알 수 없는 것이라 null 이다. */
    Supplier<Optional<Instant>> screenInput;
    /** 그때 뒤에 같은 브라우저의 다른 로그인이 끝났거나 아직 끝날 수 있는가. 카드의 진행 기록에만 붙인다. */
    Predicate<Instant> otherLogin = since -> false;
    /** 카드로 낸 {@link #current} 를 사이트에 넣은 기록이다. 값과 함께 바꾸고 지운다. 낸 값이 없거나 원격 화면에서 받은 값이면 null 이다. */
    private CardFill cardFill;
    /** 이 카드가 값이나 번호를 사이트에 마지막으로 넣기 시작한 때다. 다른 카드가 잠금 없이 읽는다. */
    volatile Instant filledAt;
    /** 값이나 번호를 넣기 시작한 뒤 바뀐 화면의 단계를 아직 판단하지 못했는가. 그동안 {@link #step} 은 넣기 전이나 판정 식의 단계다. {@link #filledAt} 보다 먼저 적는다. */
    volatile boolean unsettled;
    /** 기억한 간편 로그인 단추의 글이다. 다시 로그인이나 접힌 단추를 펼칠 때 판단에 맥락으로 준다. 없으면 null 이다. */
    String remembered;
    /** 사람이 「다 했어요」 로 원격 화면을 돌려준 횟수다. 판단의 키에 들어가, 사람이 만진 화면에 앞 판단을 다시 쓰지 않게 한다. */
    volatile int handedBack;
    /** 자체 로그인 저장값으로 입력 화면을 찾는 중이다. */
    boolean savedSiteLogin;
    boolean newPassword;
    volatile boolean finished;
    /** 이 기록을 쓰는 카드의 넘기기 공개 번호다. 카드에 넘기기 전의 다시 로그인이면 null 이다. */
    volatile UUID card;
    /** 화면을 판단한 모델이 사이트가 로그인을 막았다고 보았는가. 다시 로그인이 방식마다 새로 만든 기록은 같은 표시를 함께 쓴다. 한 번 참이면 되돌리지 않는다. */
    AtomicBoolean siteBlocked = new AtomicBoolean();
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
    final AtomicReference<ReceivedLogin> captured = new AtomicReference<>();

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
    /** 이 로그인 흐름에서 승인 화면을 본 적이 있다. 시간이 지나 로그인 화면으로 돌아온 것을 알아보는 데 쓴다. */
    boolean approvalSeen;
    /** 카드로 낸 값 뒤에 로그인 비밀번호가 아닌 비밀번호를 묻는 화면을 보았다. 사이트가 낸 값을 받아들인 것이다. */
    boolean secondPasswordSeen;
    /** 마지막으로 비밀번호를 묻는다고 판단한 화면이 2차 비밀번호 화면이다. 원격 화면이 같은 주소로 새 탭을 열어도 이어진다. 참인 동안 낸 값은 로그인 비밀번호로 세지 않는다. */
    private boolean onSecondPassword;
    /** 서버가 저장한 값을 넣은 뒤 사이트가 그 값을 받아들인 단계(인증번호, 승인, 2차 비밀번호 등)를 판단했다. */
    private boolean savedAccepted;
    /** 저장한 값을 넣은 뒤에 사람이 원격 화면을 열었다. 그 뒤의 단계는 사람이 다른 값이나 방법으로 넘어온 것일 수 있다. */
    private boolean screenAfterSaved;
    /** 어느 것이 로그인 비밀번호인지 모르는 값을 받았다. 받은 값을 저장하지 않고 끝에서 다시 묻는다. */
    private volatile boolean mixed;
    /** 판단이 로그인 비밀번호를 묻는다고 답한 화면들이다({@link LoginScreenDigest#passwordScreen}). 원격 화면에서 낸 비밀번호가 그 화면의 것인지 비교한다. */
    private final Set<String> loginPasswordScreens = new HashSet<>();
    /** 한 번이라도 2차 비밀번호 화면으로 판단한 화면들이다. 로그인이 끝날 때까지 {@link #loginPasswordScreens} 에 있어도 믿지 않는다. */
    private final Set<String> secondPasswordScreens = new HashSet<>();
    /** {@link #captured} 의 비밀번호를 낸 화면들이다. 카드로 받은 로그인 비밀번호와 같은 값이면 비어 있다. */
    private Set<String> capturedScreens = Set.of();
    /** 앞서 낸 비밀번호 없이 보안 키패드라 값을 읽지 못한 비밀번호 칸을 지났다. */
    private boolean passwordUnread;
    /** 로그인 비밀번호를 받지 못한 채 2차 비밀번호만 보았다. 끝나도 저장할 값을 다시 묻지 않는다. */
    volatile boolean onlySecondPassword;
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
    /** 이 흐름이 저장한 비밀번호를 넣고 제출했는가. 아이디만 낸 때는 거짓이고, 원래 사이트로 돌아와 {@link #submits} 가 0 이 돼도 지우지 않는다. */
    boolean savedPasswordSent;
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
    private final Map<String, ReceivedLogin> unfinished = new ConcurrentHashMap<>();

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
    /**
     * 사이트 거부 카드의 "다시 해 보기" 가 로그인 화면을 다시 열지 못했다. 탭에는 이전 양식이 남아 있어 다시 판단하지 않고, 카드 읽기마다 {@code no_response}
     * 안내와 "다시 해 보기" 를 보인다. 다음 누르기나 넣기, 원격 화면 열기에 비운다.
     */
    volatile boolean unanswered;
    /** 마지막으로 넣거나 누른 뒤에 사람이 원격 화면을 열었다. 그 뒤 보이는 화면은 카드로 낸 값의 결과인지 알 수 없다. 다음 누르기에 비운다. */
    boolean screenUsed;
    /** 저장 후보를 낸 뒤 사이트가 그 값을 받아들였는지 모르는 채 사람이 원격 화면을 열었다. 새 값을 내거나 화면에서 값을 받으면 거짓이 된다. */
    private boolean valuesDoubted;
    /** 사이트가 아이디와 비밀번호를 받아들인 뒤에만 나오는 단계다. {@code HUMAN} 은 퍼즐처럼 값을 확인하기 전의 화면도 담아 {@link #accepted} 가 따로 본다. */
    /** 저장한 아이디와 비밀번호를 사이트가 받아들인 뒤에 나오는 판단의 단계다. */
    private static final Set<JudgeStage> PASSED = Set.of(JudgeStage.CODE, JudgeStage.QUESTION, JudgeStage.CONSENT, JudgeStage.APPROVAL);
    private static final Set<LoginStep> ACCEPTED = Set.of(LoginStep.CODE, LoginStep.QUESTION, LoginStep.CONSENT);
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
    /** 끝난 로그인에서 원래 사이트의 아이디와 비밀번호를 확인된 값으로 저장했는가. 참이면 그 줄에 간편 로그인 방식을 기록하지 않는다. */
    boolean ownLoginStored;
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


    void beginCard(SavedLogins logins, Instant now) {
        if (cardStarted == null && card != null && provider == null && site != null) {
            cardStarted = now;
            cardSite = site;
            stopped = logins.stoppedLogin(userId, site).orElse(null);
        }
        if (step != null && (PERSON_STEPS.contains(step) || step == LoginStep.UNKNOWN)) {
            cannotResume = true;
        }
    }


    void preventResume() {
        cannotResume = true;
    }


    /** 제출 뒤 시작한 판단만 받는다. 앞 화면에서 늦게 온 성공이나 캐시된 성공은 근거가 아니다. */
    boolean judgingSubmittedPassword() {
        return passwordSubmitted;
    }


    void judgedForBriefing(LoginJudgment judgment, boolean afterPassword) {
        if (judgment == null) {
            preventResume();
            return;
        }
        JudgeStatus status = LoginJudgment.statusOf(judgment, true);
        if (judgment.captcha() != null || judgment.consent() != null || judgment.blocked()
            || judgment.flow() != null && judgment.flow().secondPassword()
            || status == JudgeStatus.HUMAN || status == JudgeStatus.NOT_LOGIN
            || judgment.stage() != null && judgment.stage() != JudgeStage.CREDENTIALS && judgment.stage() != JudgeStage.DONE
                && judgment.stage() != JudgeStage.KEEP_ASK) {
            preventResume();
        }
        freshSuccess = status == JudgeStatus.DONE && afterPassword ? judgment : null;
    }


    void cardPasswordSubmitted() {
        if (passwordSubmitted) {
            preventResume();
        }
        passwordSubmitted = true;
    }


    void recordSavedUse(SavedLogins logins, String usedSite) {
        CardLoginRevision revision = usedSite.equals(site) && usedSite.equals(savedValuesSite) && savedUsername != null && savedPasswordSent
            ? resumeAfterCard() : null;
        if (revision == null) {
            logins.recordValuesUsed(userId, usedSite);
        } else {
            logins.recordValuesUsed(userId, usedSite, revision);
        }
    }


    CardLoginRevision resumeAfterCard() {
        if (stopped == null || !cardSite.equals(site) || !passwordSubmitted || cannotResume || provider != null || screenHeld || screenUsed || taken.getAsBoolean()
            || approvalSeen || secondPasswordSeen || mixed || newPassword || siteBlocked.get() || tab == null || shown == null
            || freshSuccess == null || freshSuccess != shown.judgment() || !tab.tab().equals(shownTab)
            || !shown.digest().https() || !LoginSites.belongs(shown.digest().host(), site) || typedSince(cardStarted) || otherLogin.test(cardStarted)) {
            return null;
        }
        return stopped;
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
        unanswered = false;
        screenUsed = false;
        lastFilled = Set.of();
        retryMessage = null;
        firstWaiting = false;
    }


    /** 사람이 원격 화면을 열었다. 앞서 의심한 값은 화면에서 단계가 넘어가도 그대로 의심한다. */
    synchronized void screenOpened() {
        preventResume();
        screenAfterSaved = true;
        screenUsed = true;
        unanswered = false;
        if (provider != null) {
            provider.screenUsed = true;
        }
        firstWaiting = false;
        refuseReturned();
        valuesDoubted |= !accepted();
    }


    /** 사이트가 카드로 낸 아이디와 비밀번호를 받아들인 단계인가. 사람이 할 화면은 승인을 기다리는 화면이나 2차 비밀번호를 묻는 화면을 본 때만 그렇다. */
    private boolean accepted() {
        return step == LoginStep.HUMAN ? approvalSeen || secondPasswordSeen : step != null && ACCEPTED.contains(step);
    }


    /** 저장 후보를 새로 받았다. 카드로 냈거나 원격 화면에서 감지한 값이다. */
    void valuesRenewed() {
        valuesDoubted = false;
    }


    /**
     * 로그인이 끝났는데 원격 화면에서 받은 값이 없으면 의심한 저장 후보를 지운다. QR 이나 보안 키패드처럼 제출을 감지하지 못하는 방법으로 로그인했을 수 있어,
     * 앞서 카드로 낸 틀린 값을 확인된 값으로 저장하지 않으려는 것이다. 사이트에 내지 않고 쥐기만 한 값은 확인 안 됨으로 저장하므로 둔다.
     * 어느 것이 로그인 비밀번호인지 모르는 값을 받았으면({@link #mixed}) 카드로 낸 값까지 모두 지운다. 받아들였는지 모르는 저장값도 이 로그인을 끝낸 값으로 보지 않는다.
     */
    void dropDoubted() {
        if (mixed || valuesDoubted && captured.get() == null && hasPassword() && current.state() != ReceivedLogin.State.HELD) {
            wipeCurrent();
        }
        if ((screenAfterSaved || mixed) && !savedAccepted) {
            // 넣은 저장값을 사이트가 받아들였는지 모르는 채 사람이 화면에서 로그인했다. 저장값을 확인된 값으로 바꾸지 않는다
            savedValuesSite = null;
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
     * 서버가 원래 사이트에서 제공자의 단추를 눌러 시작한 간편 로그인이 지금 {@code site} 의 계정 단계에 있는가. 원래 사이트로 돌아왔거나, 계정 탭이 다른 등록 도메인으로 옮겨
     * 갔거나, 제공자를 거치지 않은 팝업이면 거짓이다. 진행 기록과 함께 메모리에만 있어 흐름이 끝나면 사라진다.
     *
     * @param site 값을 넣으려는 제공자의 등록 도메인
     */
    boolean providerSignInStarted(String site) {
        return provider != null && !provider.sameSite && provider.returned == null && provider.account != null && site.equals(provider.accountSite);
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


    /** 받은 값으로 로그인하지 못했다. 사본을 나중에 저장할 값으로 쥔다. 같은 사이트에서 앞서 쥔 값은 지우고, 이미 쥔 묶음이면 그대로 둔다. */
    void keepUnfinished(ReceivedLogin login) {
        if (!keepsSame(login)) {
            dropUnfinished(login.site());
            unfinished.put(LoginSites.key(login.site()), login.answered(ReceivedLogin.State.REJECTED));
        }
    }


    /** 이미 쥔 그 묶음인가. 같은 값을 사람이 나중에 다시 냈으면 받은 때가 달라 거짓이다. */
    boolean keepsSame(ReceivedLogin login) {
        ReceivedLogin kept = unfinished.get(LoginSites.key(login.site()));
        return kept != null && kept.sameValues(login) && kept.at().equals(login.at());
    }


    /** 판단 전 카드로 받아 쥔 값을 넣을 수 없는 화면을 만났다. 아이디와 비밀번호가 다 있으면 나중에 저장할 값으로 쥔다. */
    void keepHeld() {
        if (holdsCredentials(site)) {
            keepUnfinished(new ReceivedLogin(site, tab.loginHost(), held.username(), held.password(), Set.of(), held.at(), held.state(),
                held.passwordField()));
        }
    }


    /** 끝나거나 닫힐 때 확인 안 됨으로 저장할 값을 쥐고 있는가. */
    boolean keepsUnverified() {
        return !unfinished.isEmpty();
    }


    /** 나중에 저장할 값이다. 사이트마다 하나다. */
    Collection<ReceivedLogin> unfinished() {
        return List.copyOf(unfinished.values());
    }


    /** 그 사이트에서 나중에 저장할 값을 쥐고 있는가. */
    boolean keepsUnfinished(String site) {
        return unfinished.containsKey(LoginSites.key(site));
    }


    /** 그 사이트에서 나중에 저장할 값이 없어졌다. 그 사이트에 값을 저장했거나 저장하지 않을 값이다. */
    void dropUnfinished(String site) {
        Optional.ofNullable(unfinished.remove(LoginSites.key(site))).ifPresent(ReceivedLogin::wipe);
    }


    /** 마지막에 낸 값을 받은 화면이 그 값의 칸을 다시 묻는가. 아이디를 먼저 받는 사이트의 다음 비밀번호 칸처럼 아직 내지 않은 칸이 있으면 거짓이다. */
    boolean returned(List<String> asked) {
        ReceivedLogin last = current;
        return last != null && last.from(workingSite()) && !asked.isEmpty() && last.sent().containsAll(asked);
    }


    /** 사이트가 마지막에 낸 값을 틀렸다고 했거나 새로 연 화면이 낸 칸을 다시 물었다. 나중에 저장할 값이나 계정 사이트에서 앞서 통과한 값이 그 값이면 저장하지 않는다. */
    void wrong() {
        refused(ReceivedLogin.State.WRONG);
        if (provider != null && current != null && current.state() == ReceivedLogin.State.WRONG && provider.isAccount(current.site())) {
            provider.row(current.site()).wrong(current);
        }
    }


    /**
     * 제출한 화면이 새로 열리지 않은 채 낸 칸이 글 없이 그대로 보인다. 응답이 느린 사이트일 수 있어 틀렸다고 확정하지 않는다({@link ReceivedLogin.State#RETURNED}).
     * 이미 틀렸다고 나온 값은 그대로 둔다.
     */
    void returnedInPlace() {
        if (current != null && current.state() == ReceivedLogin.State.SUBMITTED) {
            refused(ReceivedLogin.State.RETURNED);
        }
    }


    /** 글 없이 돌아온 채 결과를 모르는 값을 쥐고 있는가. */
    boolean awaitsAnswer() {
        return current != null && current.state() == ReceivedLogin.State.RETURNED;
    }


    /** 글 없이 돌아온 값의 결과를 앞으로도 알 수 없다. 틀린 값으로 확정해, 뒤에 로그인이 끝나도 저장하지 않는다. */
    void refuseReturned() {
        answerReturned(ReceivedLogin.State.WRONG);
    }


    /**
     * 새로 낸 값 없이 로그인이 끝났거나, 계정 단계를 지났거나, 사이트가 값을 받아들인 단계로 넘어갔다. 글 없이 돌아온 줄 알았던 값은 응답이 느렸을 뿐 통과한 값이다. 값을 낸 뒤 사람이 어느 원격 화면에든 입력했으면
     * 그 입력으로 끝났을 수 있어 틀린 값으로 확정한다.
     */
    private void passReturned() {
        if (awaitsAnswer()) {
            answerReturned(typedSince(cardFill != null && cardFill.namedAt().isBefore(current.at()) ? cardFill.namedAt() : current.at()) ? ReceivedLogin.State.WRONG : ReceivedLogin.State.SUBMITTED);
        }
    }


    /** 판단으로 단계를 정한 뒤 부른다. 인증번호나 승인처럼 사이트가 값을 받아들인 단계면 글 없이 돌아온 줄 알았던 값의 결과를 여기서 정한다. 뒤에 다시 요청하거나 화면을 열어도 맞는 값을 잃지 않는다. */
    void passOnceAccepted() {
        if (accepted()) {
            passReturned();
            if (cardFill != null && !cardFill.accepted() && !endedElsewhere()) {
                cardFill = cardFill.acceptedBySite();
            }
        }
    }


    /** 카드로 값을 넣은 뒤 사람이 원격 화면에 입력했거나 다른 로그인이 움직였는가. 참이면 어느 값으로 끝난 로그인인지 알 수 없다. 이어받은 아이디는 그 뒤에 바뀌었을 수 있어 낸 때부터 본다. */
    private boolean endedElsewhere() {
        return typedSince(cardFill.namedAt()) || otherLogin.test(cardFill.at());
    }


    /** 로그인이나 계정 단계가 끝났다. 카드로 낸 값으로 끝났는지 알 수 없으면 틀린 값으로 확정해 저장하지 않는다. */
    private void refuseUnsure() {
        if (current != null && current.state() == ReceivedLogin.State.SUBMITTED && cardFill != null && !cardFill.accepted() && endedElsewhere()) {
            answer(ReceivedLogin.State.WRONG);
        }
    }


    /** 사람이 카드에서 인증번호나 다른 방법으로 로그인하기를 골랐다. 사이트가 앞서 낸 값을 받아들인 것을 보지 못했으면 그 값과 넣은 저장값은 이 로그인을 끝낸 값이 아니다. */
    synchronized void choseOtherWay() {
        preventResume();
        if (accepted() || cardFill != null && cardFill.accepted()) {
            return;
        }
        refuseReturned();
        if (current != null && current.state() == ReceivedLogin.State.SUBMITTED) {
            answer(ReceivedLogin.State.WRONG);
        }
        dropCaptured(captured.get());
        if (!savedAccepted) {
            savedValuesSite = null;
        }
    }


    /** 그때나 그 뒤에 사람이 원격 화면에 입력했는가. 시각을 알 수 없으면 참이다. */
    private boolean typedSince(Instant at) {
        return screenInput == null || at == null || screenInput.get().filter(input -> !input.isBefore(at)).isPresent();
    }


    private void answerReturned(ReceivedLogin.State answer) {
        if (awaitsAnswer()) {
            answer(answer);
        }
    }


    private void answer(ReceivedLogin.State answer) {
        ReceivedLogin last = current;
        current = last.answered(answer);
        last.wipe();
    }


    private void refused(ReceivedLogin.State answer) {
        ReceivedLogin last = current;
        if (last == null || !last.from(workingSite())) {
            return;
        }
        ReceivedLogin kept = unfinished.get(LoginSites.key(last.site()));
        ReceivedLogin asked = provider == null ? last.copy() : provider.withAccountUsername(last);
        if (kept != null && kept.covers(asked)) {
            dropUnfinished(last.site());
        }
        asked.wipe();
        current = last.answered(answer);
        last.wipe();
    }


    /** 카드에 보일 저장 표시다. 저장하지 않는 사이트면 {@link LoginCardState#withSavesLogin} 이 뺀다. */
    String savedMark() {
        return keepsUnverified() ? LoginCardMarks.UNVERIFIED : null;
    }


    /**
     * 사람이 다시 요청했다. 로그인을 처음부터 다시 하는 길은 모두 앞서 낸 값을 지우므로, 지우기 전에 여기서 한 번 확인 안 됨으로 저장할 값으로 옮긴다. 새로 연 화면에도
     * 그 값을 다시 넣는다. 탭을 다시 열지 못하거나 단추를 누르지 못하거나 넣을 칸이 없어도 값이 남고, 다시 넣어 통과하면 확인된 값을 저장하며 버린다. 틀렸다고 나온 값은
     * 옮기지 않는다.
     */
    void keepForRetry() {
        ReceivedLogin last = lastSubmitted();
        if (provider != null) {
            // 다시 들른 계정 화면이 틀렸다고 한 답을 앞서 통과한 값의 자리에도 적은 뒤 고른다
            moveToAccountRow();
            provider.rows().stream().filter(ProviderStage.AccountRow::storable).forEach(row -> keepUnfinished(row.login));
        }
        if (last == null) {
            return;
        }
        if (!newPassword && last.whole() && !last.refused()) {
            keepUnfinished(last);
        }
        last.wipe();
    }


    /** 사람이 마지막에 낸 값의 사본이다. 원격 화면에서 받아 아직 거두지 않은 값이 카드로 낸 값보다 나중 것이다. */
    private ReceivedLogin lastSubmitted() {
        ReceivedLogin got = captured.get();
        if (got == null || !trustsCaptured()) {
            return current == null ? null : current.copy();
        }
        return got.after(current != null && current.from(got.site()) ? current : null);
    }


    /**
     * 로그인을 처음부터 다시 시작했다. 로그인 화면을 새로 열었거나 간편 로그인 단추를 눌렀다. 앞서 낸 값과 앞서 넣은 저장값은 이제부터 할 로그인을 끝낸 값이 될 수 없어
     * 지운다. 다시 넣거나 나중에 저장할 값({@link #keepForRetry}, {@link #keepUnfinished})은 따로 쥐고 있어 남는다. 다시 넣어 제출하면 그때 다시 낸 값이 된다.
     */
    void startedOver() {
        Optional.ofNullable(captured.getAndSet(null)).ifPresent(ReceivedLogin::wipe);
        dropCurrent();
        savedValuesSite = null;
    }


    /** 간편 로그인 단추를 눌렀다. 이제부터는 그 계정으로 하는 로그인이라, 원래 사이트에 앞서 낸 값이 이 로그인을 끝낸 값으로 저장되지 않게 처음부터 다시 시작한다. */
    void choseProvider(ProviderStage stage) {
        startedOver();
        forgetSecondPassword();
        provider = stage;
    }


    /**
     * 이번 로그인을 끝낸 값들이다. 받은 사이트마다 하나이고 받은 차례다. 끝난 로그인의 값을 저장하는 자리는 이것만 묻는다. 다시 시작할 때마다 앞서 낸 값을 지우므로
     * ({@link #startedOver}) 남은 값은 마지막 시작 뒤에 받은 것이고, 그 가운데 사이트에 내서 통과한 값({@link ReceivedLogin#passed})만 고른다. 사이트에 내지 않고 쥐기만 한 값({@link ReceivedLogin.State#HELD})도 들며, 그 값은 확인되지
     * 않았다.
     */
    List<ReceivedLogin> finishedWith() {
        List<ReceivedLogin> finished = new ArrayList<>();
        passReturned();
        refuseUnsure();
        if (provider == null) {
            // 판단 전 카드로 받은 값은 빈 저장 후보에만 채운다. 사이트가 아이디를 기억해 비밀번호만 제출한 로그인도 받은 아이디로 저장한다
            useHeld(valuesSite());
        } else {
            // 받은 값은 받은 사이트의 줄에만 저장한다. 계정 로그인 탭이 거친 사이트마다 자리가 따로 있다
            moveToAccountRow();
            provider.rows().stream().filter(ProviderStage.AccountRow::storable).map(row -> row.login).sorted(Comparator.comparing(ReceivedLogin::at))
                .forEach(finished::add);
        }
        if (!newPassword && current != null && (current.passed() || current.whole() && current.state() == ReceivedLogin.State.HELD)) {
            finished.add(current);
        }
        return finished;
    }


    /** 끝난 로그인의 값을 저장할 줄이다. 마지막에 낸 값을 받은 사이트이고, 낸 값이 없으면 지금 값을 넣는 화면의 줄이다. */
    String valuesSite() {
        return current != null ? current.site() : workingSite();
    }


    /** 그 사이트의 새로 연 화면에 다시 넣을 값을 쥐고 있는가. 참이면 저장소의 옛 값을 넣지 않는다. */
    boolean refills(String site) {
        return keepsUnfinished(site);
    }


    /**
     * 사람이 낸 값을 지금 값을 넣는 화면에 다시 넣으려고 쥔 값으로 둔다. 마지막에 낸 값이 먼저이고, 없으면 로그인하지 못한 값이다. 받은 때는 그대로다. 그 화면의
     * 사이트에서 받은 값이 없으면 그대로 두고 거짓이다.
     */
    boolean reholdRejected() {
        String site = workingSite();
        if (!refills(site) || provider != null && (provider.account == null || provider.backOnSite())) {
            return false;
        }
        ReceivedLogin again = unfinished.get(LoginSites.key(site)).copy();
        dropHeld();
        held = again;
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
     * 그 호스트의 화면에 아이디와 비밀번호를 받거나 넣어도 되는가. 새로 연 계정 로그인 탭이 그 계정 사이트에 있거나, 원래 사이트의 화면일 때만 참이다. 카드가 칸을
     * 보일지와 카드로 받은 값, 저장값을 넣을지가 모두 이 답을 쓴다.
     */
    boolean takesValues(String host) {
        return (provider == null || !provider.notFresh()) && LoginSites.belongs(host, workingSite());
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


    /** 받은 지 오래된 값이 있는가. 묶음마다 센다. 잠금 없이 읽는 점검이 다른 요청의 바꾸기와 겹쳐도 한 번만 읽는다. */
    boolean valuesOutlived(Instant cutoff) {
        return Stream.concat(Stream.of(Optional.ofNullable(current), Optional.ofNullable(held), Optional.ofNullable(captured.get()))
            .flatMap(Optional::stream), Stream.concat(unfinished.values().stream(), provider == null ? Stream.empty() : provider.received()))
            .anyMatch(login -> login.before(cutoff));
    }


    /** 받은 지 오래된 값만 지운다. 저장할 값이 있으면 부르는 쪽이 먼저 {@link LoginCards#saveOutlived} 를 부른다. */
    void wipeOutlived(Instant cutoff) {
        if (current != null && current.before(cutoff)) {
            dropCurrent();
        }
        if (held != null && held.before(cutoff)) {
            dropHeld();
        }
        ReceivedLogin got = captured.get();
        if (got != null && got.before(cutoff) && captured.compareAndSet(got, null)) {
            got.wipe();
        }
        unfinished().stream().filter(login -> login.before(cutoff)).forEach(login -> dropUnfinished(login.site()));
        if (provider != null) {
            provider.wipeOutlived(cutoff);
        }
    }


    /**
     * 카드에 올린 단추 하나다. 판단한 문서({@code origin})의 요소이고, 다시 보내는 단추인지를 함께 둔다. {@code account} 는 계정 고르기 항목이면 그 안의 글
     * 덩어리이고 아니면 빈 목록이다. 사람이 그 항목을 누르면 기억할 HMAC 을 만든다. 덩어리는 {@link #toString()} 에 내지 않는다. {@code use} 는 판단이 고른
     * 쓰임이고 없으면 null 이다.
     */
    record Pick(LoginScreenDigest.Element element, LoginScreenDigest.Doc doc, boolean resend, List<String> account, ButtonUse use) {

        Pick {
            account = List.copyOf(account);
        }


        /** 계정 항목이 아닌 단추다. */
        Pick(LoginScreenDigest.Element element, LoginScreenDigest.Doc doc, boolean resend) {
            this(element, doc, resend, List.of(), null);
        }


        /** 판단이 쓰임을 고른 단추다. */
        Pick(LoginScreenDigest.Element element, LoginScreenDigest.Doc doc, boolean resend, ButtonUse use) {
            this(element, doc, resend, List.of(), use);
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
        preventResume();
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
            actions.put(id, new Pick(element.get(), digest.docOf(element.get()).orElseThrow(), resend, button.use()));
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
            actions.put(id, new Pick(element.get(), digest.docOf(element.get()).orElseThrow(), resend, button.use()));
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


    /** 승인 화면과 2차 비밀번호 화면의 기억을 모두 지운다. 사람이 값을 다시 넣었거나 처음부터 다시 할 때다. */
    void forgetApproval() {
        approvalSeen = false;
        secondPasswordSeen = false;
        actions.clear();
    }


    /**
     * 원격 화면에서 낸 비밀번호를 처음부터 다시 센다. 사람이 카드로 아이디나 비밀번호를 다시 냈거나 처음부터 다시 할 때만 부른다. {@link #forgetApproval} 은 화면을
     * 쥔 동안의 카드 읽기에서도 불려, 거기서 지우면 읽지 못한 칸과 2차 비밀번호 화면을 잊는다.
     */
    synchronized void forgetSecondPassword() {
        onSecondPassword = false;
        mixed = false;
        passwordUnread = false;
        onlySecondPassword = false;
    }


    /**
     * 판단이 답한 화면이 2차 비밀번호 화면인지, 사이트가 서버가 넣은 저장값을 받아들였는지 기억한다. 2차 비밀번호 화면이면 판단을 시작한 뒤에 받은 하나뿐인 값도 그
     * 화면에서 낸 것이라 지운다. 저장값을 거절했다는 답이면 그 뒤에 낸 비밀번호를 처음부터 다시 센다.
     *
     * @param screen 판단한 화면
     * @param asked 그 화면의 판단을 시작한 때
     */
    synchronized void judgedPassword(LoginJudgment judgment, LoginScreenDigest screen, Instant asked) {
        boolean second = judgment.flow() != null && judgment.flow().secondPassword();
        if (second) {
            // 2차 비밀번호라는 답은 칸을 고르지 않는다. 그 화면의 비밀번호 칸을 모두 믿지 않는다
            secondPasswordScreens.addAll(screen.passwordScreens());
        } else if (judgment.login()) {
            screen.passwordScreen(judgment.password()).ifPresent(loginPasswordScreens::add);
        }
        ReceivedLogin got = captured.get();
        if (savedValuesSite != null && !screenAfterSaved && got == null && !mixed
            && (second || judgment.login() && PASSED.contains(judgment.stage()))) {
            savedAccepted = true;
        }
        if (second) {
            onSecondPassword = true;
            if (got != null && got.at().isAfter(asked) && passwordBefore(got.site(), null).isEmpty()) {
                boolean named = got.username() != null;
                // 이미 낸 아이디와 함께 냈으면 생년월일이 아니라 로그인 값이다. 어느 비밀번호인지 확실하지 않아 끝에서 묻는다
                mixed = sameUsername(got.site(), got.username());
                dropCaptured(got);
                onlySecondPassword = !mixed && (!named || usedUsername(got.site()));
            }
        } else if (judgment.login() && (judgment.password() != null || judgment.username() != null)) {
            onSecondPassword = false;
        }
        if (savedValuesSite != null && judgment.login() && (judgment.stage() == JudgeStage.WRONG || judgment.stage() == JudgeStage.REJECTED)) {
            savedValuesSite = null;
            forgetSecondPassword();
        }
    }


    /** 이 흐름이 그 사이트 줄의 저장 비밀번호를 넣고 제출했다. 받아들였는지는 뒤의 판단({@link #judgedPassword})이 정한다. */
    synchronized void savedFilledOn(String site) {
        savedValuesSite = site;
        savedAccepted = false;
        screenAfterSaved = false;
    }


    /** 원격 화면을 열 때 그 화면의 판단을 새로 시작해야 하는가. 비밀번호 칸이 없거나, 이미 판단했거나, 판단이 돌고 있으면 거짓이다. */
    synchronized boolean needsJudging(LoginScreenDigest screen) {
        Set<String> screens = screen.passwordScreens();
        return !screens.isEmpty() && !judges.running()
            && screens.stream().noneMatch(each -> loginPasswordScreens.contains(each) || secondPasswordScreens.contains(each));
    }


    /**
     * 원격 화면에서 받은 비밀번호를 저장하기 직전에 부른다. 그 화면의 판단이 아직 돌고 있으면 {@link #SCREEN_JUDGE_WAIT} 까지 기다리고, 끝내 로그인 비밀번호 화면이라는
     * 답이 없으면 값을 버려 끝에서 다시 묻게 한다. 판단이 답을 적는 동안 막지 않게 기다림은 이 기록의 모니터 밖에서 한다.
     */
    void settleCaptured() {
        if (!trustsCaptured()) {
            try {
                judges.awaitIdle(SCREEN_JUDGE_WAIT);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        }
        dropUnjudged();
    }


    /** 저장할 값으로 확인한 원격 화면의 값을 꺼낸다. 확인하지 못한 값은 버리고 null 을 돌려준다. */
    synchronized ReceivedLogin takeCaptured() {
        dropUnjudged();
        return captured.getAndSet(null);
    }


    /**
     * 사람이 카드로 새 값을 낸 뒤 앞서 원격 화면에서 받은 값을 꺼낸다. 로그인 비밀번호인지 확인하지 못한 값은 지우고 빈 값이다. 새 값이 있으므로 {@link #takeCaptured} 와 달리
     * 다시 묻게 하지 않는다.
     */
    synchronized Optional<ReceivedLogin> takeTrusted() {
        if (!trustsCaptured()) {
            dropCaptured(captured.get());
        }
        return Optional.ofNullable(captured.getAndSet(null));
    }


    /** 원격 화면에서 받은 값이 없거나, 받은 비밀번호가 로그인 비밀번호인 것을 아는가. */
    synchronized boolean trustsCaptured() {
        return captured.get() == null || capturedScreens.isEmpty() || capturedScreens.stream().anyMatch(this::loginPasswordScreen);
    }


    private synchronized void dropUnjudged() {
        if (!trustsCaptured()) {
            dropCaptured(captured.get());
            mixed = true;
            onlySecondPassword = false;
        }
    }


    /** 판단이 로그인 비밀번호를 묻는다고 답했고, 2차 비밀번호를 묻는다고 답한 적은 없는 화면인가. */
    private boolean loginPasswordScreen(String screen) {
        return loginPasswordScreens.contains(screen) && !secondPasswordScreens.contains(screen);
    }


    private void dropCaptured(ReceivedLogin got) {
        if (got != null && captured.compareAndSet(got, null)) {
            got.wipe();
        }
    }


    /** 판단 전 카드로 받은 아이디와 비밀번호를 그 카드가 보이던 사이트와 함께 쥔다. 다른 사이트에서 받아 쥔 값과는 섞지 않는다. */
    void hold(LoginValues values, String site, Instant now) {
        heldFor(site);
        ReceivedLogin before = held;
        held = ReceivedLogin.of(site, null, values.get("username").orElse(null), values.get("password").orElse(null), now, ReceivedLogin.State.HELD)
            .after(before);
        Optional.ofNullable(before).ifPresent(ReceivedLogin::wipe);
    }


    /**
     * 쥔 값을 그 사이트에 쓸 수 있는가. 쥔 값을 넣거나 저장하는 길은 모두 여기를 거친다. 값을 받은 카드의 사이트가 다르면 다시 쓰이지 않게 지운다. 로그인 탭을
     * 열어 사이트가 정해질 때도 불러 다른 사이트의 값을 바로 지운다.
     */
    boolean heldFor(String site) {
        if (held == null) {
            return false;
        }
        if (held.from(site)) {
            return true;
        }
        dropHeld();
        return false;
    }


    /** 그 사이트에서 받아 쥔 칸({@code username}, {@code password})이 있는가. */
    boolean holds(String site, String kind) {
        return heldFor(site) && held.value(kind) != null;
    }


    /** 그 사이트에서 받아 쥔 아이디와 비밀번호가 모두 있는가. */
    boolean holdsCredentials(String site) {
        return heldFor(site) && held.whole();
    }


    /** 그 사이트에서 받아 쥔 칸들의 복사본이다. 칸 하나라도 없으면 빈 값이다. 부르는 쪽이 쓴 뒤 지운다. */
    Optional<LoginValues> heldCopy(String site, String... kinds) {
        if (!Stream.of(kinds).allMatch(kind -> holds(site, kind))) {
            return Optional.empty();
        }
        return Optional.of(held.values(List.of(kinds)));
    }


    /** 쥔 값을 받은 때다. 다시 넣어도 이때가 그대로 간다. */
    Instant heldAt() {
        return held.at();
    }


    /** 판단 입력과 카드 글에서 가릴 값이다. 사람에게 받아 진행 기록이 든 모든 묶음의 것이다. 사이트에 넣거나 저장하는 데 쓰지 않는다. */
    List<byte[]> receivedToMask() {
        return Stream.concat(Stream.of(Optional.ofNullable(current), Optional.ofNullable(held),
            Optional.ofNullable(captured.get())).flatMap(Optional::stream),
            Stream.concat(unfinished.values().stream(), provider == null ? Stream.empty() : provider.received()))
            .flatMap(login -> Stream.of(Optional.ofNullable(login.username()), Optional.ofNullable(login.password())).flatMap(Optional::stream)).toList();
    }


    /** 판단 전 카드로 받아 쥔 아이디와 비밀번호를 0 으로 채워 지운다. */
    void dropHeld() {
        Optional.ofNullable(held).ifPresent(ReceivedLogin::wipe);
        held = null;
    }


    /** 마지막에 낸 비밀번호가 있는가. */
    boolean hasPassword() {
        return current != null && current.password() != null;
    }


    /** 마지막에 낸 값을 지운다. */
    void dropCurrent() {
        Optional.ofNullable(current).ifPresent(ReceivedLogin::wipe);
        current = null;
        cardFill = null;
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
        ReceivedLogin last = current;
        String host = last == null ? working().loginHost() : last.host();
        byte[] name = last == null || last.username() == null ? held.username() : last.username();
        boolean submitted = last != null && last.password() != null;
        current = new ReceivedLogin(site, host, name, submitted ? last.password() : held.password(), last == null ? Set.of() : last.sent(),
            submitted ? last.at() : held.at(), submitted ? last.state() : ReceivedLogin.State.HELD,
            submitted ? last.passwordField() : held.passwordField()).copy();
        Optional.ofNullable(last).ifPresent(ReceivedLogin::wipe);
    }


    /**
     * 사람이 낸 값을 사이트에 넣고 제출했거나 원격 화면에서 감지했다. 같은 사이트에서 앞서 낸 값에 이어 붙이고({@link ReceivedLogin#after}), 다른 사이트의 값이면
     * 계정 사이트의 자리로 옮기거나 지운다. 새 값이 앞서 넣은 저장값을 대신하므로 저장값 확인 표시도 지운다. 새 값이 10분이 지나 지워진 뒤 끝나도 넣었던 저장값을
     * 확인된 것으로 기록하지 않게 하려는 것이다. 같은 사이트에 아이디만 냈어도, 그 아이디가 저장값과 같아도 지운다. 사이트가 아이디부터 다시 물은 새 시도라 휴대폰 승인처럼
     * 비밀번호를 내지 않고 끝나면 저장한 비밀번호로 끝난 것이 아니다. 비밀번호 없이 다른 아이디만 냈으면 쥔 값도 지운다. 새 아이디가 앞 계정의 비밀번호와 한 쌍으로
     * 저장되기 때문이다.
     */
    void submitted(ReceivedLogin login) {
        if (current != null && !current.from(login.site())) {
            refuseUnsure();
            moveToAccountRow();
            dropCurrent();
            valuesRenewed();
        }
        boolean alone = login.password() == null;
        if (alone && held != null && held.username() != null && !Arrays.equals(held.username(), login.username())) {
            dropHeld();
        }
        if (!alone || login.from(savedValuesSite)) {
            savedValuesSite = null;
        }
        ReceivedLogin before = current;
        current = login.after(before);
        cardFill = null;
        Optional.ofNullable(before).ifPresent(ReceivedLogin::wipe);
    }


    /** 카드로 받은 값을 사이트에 넣고 제출했다. {@link #submitted} 와 같고, 넣은 때를 적어 뒤에 다른 곳에서 끝난 로그인인지 본다. */
    void submittedByCard(ReceivedLogin login, Instant sent) {
        CardFill fill = CardFill.of(sent, login.username() == null ? inheritedNameAt(login.site()) : null);
        submitted(login);
        cardFill = fill;
    }


    /** 비밀번호만 낸 값이 이어받을 아이디를 낸 때다. 이어받을 아이디가 없으면 null 이다. */
    private Instant inheritedNameAt(String site) {
        if (current != null && current.from(site) && current.username() != null) {
            return cardFill != null ? cardFill.namedAt() : current.at();
        }
        return provider == null ? null
            : provider.received().filter(row -> row.from(site) && row.username() != null).map(ReceivedLogin::at).findFirst().orElse(null);
    }


    /**
     * 이 카드의 로그인이 그때 뒤에 끝났거나 앞으로 끝날 수 있는가. 다른 카드가 묻는다. 그때나 그 뒤에 값을 냈거나, 낸 값의 결과를 아직 모르거나, 승인이나 번호를 기다리면
     * 참이다. 아이디와 비밀번호를 다시 묻거나 사이트가 거부한 화면에 머물면 사람이 다시 내야 끝나므로 거짓이다. 그런 화면에서 다시 낸 값은 새 단계를 판단할 때까지
     * 결과를 모르는 것이다.
     */
    boolean mayFinish(Instant since) {
        Instant filled = filledAt;
        return !finished && (accepted() || filled != null && (!filled.isBefore(since) || unsettled || !asksValues(step) && step != LoginStep.REJECTED));
    }


    /**
     * 값을 낸 뒤 따라가는 동안 계정 단계를 지나 원래 사이트로 돌아온 적이 있다. 지금 다시 계정 화면이어도 그 값은 통과한 값이라 계정 사이트의 자리로 옮긴다. 어느
     * 값으로 돌아왔는지 알 수 없으면 틀린 값으로 옮긴다.
     */
    void passedAccount() {
        refuseUnsure();
        moveToAccountRow();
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
     * 기록에서 그 사이트를 뺀다. 저장할 값인지는 {@link #loginPassword} 가 정하고, 아니면 유지 기록을 그대로 둔다. 아이디 없는 제출은 앞 아이디를
     * 이어받는다. 값 없이 온 것은 읽지 못한 비밀번호 칸이 있었다는 알림이다.
     *
     * @param site 감지를 건 화면의 줄(등록 도메인)
     * @param host 감지를 건 화면의 호스트
     */
    synchronized void capture(LoginValues values, Instant now, String site, String host) {
        preventResume();
        try {
            Optional<byte[]> password = values.get("password");
            Optional<byte[]> typedName = values.get("username");
            if (ended || finished || !site.equals(workingSite()) || !host.equals(working().loginHost())) {
                return;
            }
            if (password.isEmpty()) {
                if (!mixed && passwordBefore(site, captured.get()).isEmpty()) {
                    // 키패드로만 넣는 사이트는 저장해도 자동으로 넣지 못한다. 뒤에 읽은 값이 없으면 저장할 값을 다시 묻지 않는다
                    passwordUnread = true;
                    onlySecondPassword = true;
                }
                return;
            }
            ReceivedLogin before = captured.get();
            ReceivedLogin earlier = passwordBefore(site, before).orElse(null);
            if (loginPassword(before, typedName.orElse(null), password.get(), values, site, host)) {
                onlySecondPassword = false;
                keptByScreen = values.keep().orElse(null);
                if (!Boolean.TRUE.equals(keptByScreen)) {
                    // 사람이 유지를 끄고 냈거나 켜짐을 모르는 제출이다. 앞서 카드 제출에서 켠 기록도 이 제출로 무효다(login-keep 설계 「원격 화면」)
                    keptSites.remove(site);
                }
                // 값이 같아서 같은 제출로 본 때는 앞 값의 칸을 그대로 둔다. 다른 칸에 잘못 넣은 것이면 그 칸의 다음 값이 로그인 비밀번호가 된다
                boolean repeated = earlier != null && !earlier.samePasswordField(site, host, values.passwordField());
                String field = repeated ? earlier.passwordField() : values.passwordField().orElse(null);
                String from = repeated ? earlier.host() : host;
                byte[] typed = typedName.orElse(null);
                ReceivedLogin next = ReceivedLogin.of(site, from, typed != null ? typed : before == null ? null : before.username(),
                    password.get(), now, ReceivedLogin.State.SUBMITTED).inPasswordField(field);
                if (captured.compareAndSet(before, next)) {
                    Optional.ofNullable(before).ifPresent(ReceivedLogin::wipe);
                } else {
                    // 그사이 다른 스레드가 앞 값을 꺼내 갔다. 이어받은 아이디가 이미 지워진 바이트일 수 있어 이번에 낸 것만 둔다
                    next.wipe();
                    captured.set(ReceivedLogin.of(site, from, typed, password.get(), now, ReceivedLogin.State.SUBMITTED).inPasswordField(field));
                }
            }
        } finally {
            values.wipe();
        }
    }


    /**
     * 원격 화면에서 온 비밀번호를 저장할 값으로 두는가. 이 판정은 여기서만 한다. 판단이 로그인 비밀번호 화면이라고 답한 곳에서 냈거나 카드로 받은 로그인 비밀번호와
     * 같아야 한다. 판단은 값보다 늦게 올 수 있어, 낸 화면을 함께 들고 있다가 저장하기 직전에 {@link #settleCaptured} 가 확인한다. 그 위에, 이번 로그인에서 그 사이트에 처음 낸 비밀번호이고 아이디를 알거나, 앞 비밀번호와 같은 칸에
     * 다시 낸 것일 때만 그렇다. 사이트가 받아들였는지 모르는 저장값을 넣었으면 그 아이디와 함께 낸 것만 그렇다. 2차 비밀번호로
     * 판단한 화면의 값과, 사이트가 받아들인 저장값을 넣은 뒤의 값은 세지 않는다. 그 밖에는 어느 것이 로그인 비밀번호인지 몰라 받은 값을 모두 버리고 끝에서 다시 묻는다(docs/features/browser/in-chat-login/design.md 의 「PR11 저장하는 때」).
     *
     * @param before 앞서 원격 화면에서 받은 값
     * @param name 함께 온 아이디. 없으면 null 이다
     * @param values 비밀번호를 낸 칸과 화면을 함께 가진 값
     */
    private boolean loginPassword(ReceivedLogin before, byte[] name, byte[] password, LoginValues values, String site, String host) {
        if (mixed || savedAccepted && site.equals(savedValuesSite)) {
            return false;
        }
        Optional<String> field = values.passwordField();
        ReceivedLogin earlier = passwordBefore(site, before).orElse(null);
        // 칸에 이름이 없는 사이트는 누르기와 제출이 같은 값을 한 번씩 보낸다. 값이 똑같으면 같은 제출이다
        boolean sameField = earlier != null && earlier.samePasswordField(site, host, field);
        boolean same = earlier != null && (sameField || sameValues(earlier, name, password));
        if (onSecondPassword) {
            // 값이 같아도 다른 칸이면 로그인 비밀번호를 이 화면에 잘못 넣은 것이라 앞 값은 그대로 둔다
            boolean otherField = earlier != null && !sameField && field.isPresent() && earlier.passwordField() != null;
            if (before != null && !otherField && passwordBefore(site, null).isEmpty()) {
                // 하나뿐인 앞 값도 이 화면에서 낸 것일 수 있다. 같은 칸이면 2차 비밀번호이고, 칸을 모르면 버리고 다시 묻는다
                dropCaptured(before);
                earlier = null;
                mixed = !sameField;
            }
            mixed = mixed || earlier == null && sameUsername(site, name);
            onlySecondPassword = earlier == null && !mixed && (name == null || usedUsername(site));
            return false;
        }
        boolean first = earlier == null && !passwordUnread && (name != null || cardUsername(site));
        // 받아들였는지 모르는 저장값을 넣었으면 그 아이디로 낸 것만 로그인 값이다. 다른 글자는 생년월일이나 계좌번호일 수 있다
        boolean otherName = site.equals(savedValuesSite) && (name == null || !Arrays.equals(name, savedUsername));
        // 처음 낸 값도 2차 비밀번호일 수 있다. 이미 받은 로그인 비밀번호와 같지 않으면 낸 화면을 함께 들고 있다가 그 화면의 판단으로 확인한다
        boolean repeated = before != null && sameValues(before, name, password);
        boolean received = repeated && capturedScreens.isEmpty()
            || Stream.of(Optional.ofNullable(earlier).filter(login -> login != before), Optional.ofNullable(current), Optional.ofNullable(held))
                .flatMap(Optional::stream).anyMatch(login -> login.from(site) && sameValues(login, name, password));
        Set<String> screens = new HashSet<>();
        if (!received) {
            values.passwordScreen().filter(each -> !secondPasswordScreens.contains(each)).ifPresent(screens::add);
            if (repeated) {
                // 같은 값을 다시 냈다. 앞서 낸 화면이 로그인 비밀번호 화면이어도 이 값을 안다
                screens.addAll(capturedScreens);
            }
        }
        boolean taken = (received || !screens.isEmpty()) && (same || first) && !otherName;
        capturedScreens = screens;
        if (!taken) {
            dropCaptured(before);
            mixed = true;
            onlySecondPassword = false;
        }
        return taken;
    }


    /** 앞서 받은 값과 비밀번호가 같고, 아이디가 함께 왔으면 아이디도 같은가. */
    private static boolean sameValues(ReceivedLogin login, byte[] name, byte[] password) {
        return Arrays.equals(password, login.password()) && (name == null || Arrays.equals(name, login.username()));
    }


    /** 이 로그인에서 카드로 그 사이트에 낸 아이디가 있는가. 내지 않고 쥐기만 한 값은 세지 않는다. */
    private boolean cardUsername(String site) {
        return current != null && current.state() != ReceivedLogin.State.HELD && current.username() != null && current.from(site);
    }


    /** 이 로그인에서 카드나 저장한 값으로 아이디를 이미 냈는가. 그 뒤에 함께 온 글자는 아이디가 아니라 생년월일이나 계좌번호로 본다. */
    private boolean usedUsername(String site) {
        return savedUsername != null || cardUsername(site);
    }


    /** 함께 온 글자가 이 로그인에서 카드나 저장한 값으로 낸 아이디와 같은가. */
    private boolean sameUsername(String site, byte[] name) {
        return name != null && (Arrays.equals(name, savedUsername) || cardUsername(site) && Arrays.equals(name, current.username()));
    }


    /**
     * 그 사이트에서 앞서 낸 비밀번호의 묶음이다. 원격 화면에서 받은 것, 카드로 낸 것, 계정 사이트의 자리에 옮긴 것 차례로 본다. 사이트에 내지 않고 쥐기만 한 값은 세지
     * 않는다. 카드로 아이디만 냈으면 다음 화면의 비밀번호를 기다리는 새 시도라, 계정 사이트의 자리에 남은 앞 시도의 비밀번호는 보지 않는다.
     */
    private Optional<ReceivedLogin> passwordBefore(String site, ReceivedLogin before) {
        if (before != null) {
            return Optional.of(before);
        }
        ReceivedLogin last = current;
        boolean trying = last != null && last.from(site);
        ReceivedLogin moved = trying || provider == null ? null : provider.received(site);
        return Stream.of(Optional.ofNullable(trying ? last : null), Optional.ofNullable(moved)).flatMap(Optional::stream)
            .filter(login -> login.password() != null && login.from(site) && login.state() != ReceivedLogin.State.HELD).findFirst();
    }


    /**
     * 판단이 고른 아이디, 비밀번호 칸을 이 진행이 앞서 넣었고 그 값을 다시 넣을 수 있는가. 받은 값을 쥐고 있거나, 저장 값으로 넣은 진행이고 {@code savedRefillable} 이 참(저장 값이 있고 시도 상한 아래)이면 참이다. 저장 값은 넣을 때
     * 저장소에서 꺼내 시도 상한에 센다. 간편 로그인 진행이나 고른 칸이 없으면 거짓이다.
     */
    boolean canJoin(List<String> fields, BooleanSupplier savedRefillable) {
        if (fields.isEmpty() || provider != null || !lastFilled.containsAll(fields)) {
            return false;
        }
        boolean held = current != null && fields.stream().allMatch(kind -> current.value(kind) != null);
        // 저장 값으로 넣은 진행도 상한(1시간 3번)에 닿았으면 다시 꺼내지 못한다. 그때 답만 받으면 같은 카드가 되풀이된다
        return held || savedFilled && savedRefillable.getAsBoolean();
    }


    /** 마지막에 낸 값 가운데 고른 칸의 복사본이다. 칸 하나라도 값이 없으면 비어 있다. 부르는 쪽이 넣은 뒤 지운다. */
    Optional<LoginValues> currentValues(List<String> fields) {
        return current == null || fields.isEmpty() || fields.stream().anyMatch(kind -> current.value(kind) == null) ? Optional.empty()
            : Optional.of(current.values(fields));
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
        dropUnjudged();
        dropDoubted();
        // 값을 낸 뒤 계정 로그인 탭이 다른 등록 도메인으로 바뀌었을 수 있다. 지금 계정 사이트가 아니라 값을 받은 사이트의 줄에 둔다
        boolean mine = current == null || provider.isAccount(current.site());
        if (mine) {
            passReturned();
            refuseUnsure();
        }
        provider.returns++;
        String receivedSite = current != null ? current.site() : provider.accountSite;
        ReceivedLogin capturedValues = captured.get();
        // 돌아온 사이트 화면에 감지를 건 뒤 받은 값은 원래 사이트의 것이라 감지에 남긴다
        if (capturedValues != null && provider.isAccount(capturedValues.site()) && captured.compareAndSet(capturedValues, null)) {
            if (!capturedValues.from(receivedSite)) {
                // 카드로 낸 값과 다른 사이트의 화면에서 받았다. 섞지 않고 받은 사이트의 줄에 따로 둔다
                provider.receive(capturedValues, newPassword);
            } else if (mine) {
                submitted(capturedValues);
            }
            capturedValues.wipe();
        }
        if (mine) {
            boolean typed = submits > 0 || current != null;
            if (receivedSite != null) {
                ProviderStage.AccountRow row = provider.row(receivedSite);
                row.typed = again ? row.typed || current != null : typed;
                if (provider.account != null && current != null) {
                    row.receive(current, newPassword);
                }
            }
            dropCurrent();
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
        // 계정 사이트에서 센 것을 원래 사이트로 가져오지 않는다. 섞인 값은 위의 dropDoubted 가 이미 지웠다
        forgetSecondPassword();
        // 서버가 복귀를 알아챈 것이지 사람이 원격 화면에서 돌아온 것이 아니다. 쥔 표시를 그대로 둔다(login-keep 스펙 REQ4)
        boolean held = screenHeld;
        pressed();
        screenHeld = held;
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
    void moveToAccountRow() {
        ReceivedLogin last = current;
        if (provider == null || last == null || !provider.isAccount(last.site()) || last.state() == ReceivedLogin.State.HELD) {
            return;
        }
        provider.receive(last, newPassword);
        dropCurrent();
    }


    /** 쥔 값을 모두 지운다. 저장할 값이 있으면 부르는 쪽이 먼저 {@link LoginCards#saveClosed} 를 부른다. */
    void wipe() {
        unfinished.keySet().forEach(this::dropUnfinished);
        forgetValues();
    }


    /** 다음 로그인에 쓰지 않을 저장 후보를 지운다. 로그인하지 못해 나중에 저장할 값은 남긴다. */
    void forgetValues() {
        if (provider != null) {
            provider.wipeValues();
        }
        wipeCurrent();
    }


    /** 현재 사이트가 거부한 값만 지운다. 앞서 인증한 제공자 후보와 그 만료 시각은 유지한다. */
    void wipeCurrent() {
        Optional.ofNullable(captured.getAndSet(null)).ifPresent(ReceivedLogin::wipe);
        dropCurrent();
        dropHeld();
    }


    @Override
    public String toString() {
        return "BrowserLogins.LoginEntry[값 숨김]";
    }


    /**
     * 사람이 카드의 화면을 열어 다시 로그인을 멈췄는가. 사이트의 로그인 실패가 아니라 사이트 줄에 적지 않는다. 적으면 사람 없는 실행이 그 사이트의 자동 로그인을 건너뛴다.
     * 인증번호처럼 사람이 할 단계까지 갔거나, 저장한 비밀번호를 이미 제출해 결과를 모르면 거짓이다. 적지 않으면 사람 없는 실행이 같은 비밀번호를 또 낸다.
     */
    boolean stoppedByOpenedScreen(LoginStep step) {
        return taken.getAsBoolean() && !savedPasswordSent && !PERSON_STEPS.contains(step);
    }
}
