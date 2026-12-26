package com.bifos.assistant.quality.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.application.AgentProfileChanges;
import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.browser.login.application.dto.LoginJudgeAnswer;
import com.bifos.assistant.browser.login.application.dto.LoginJudgeRun;
import com.bifos.assistant.chat.conversation.application.ConversationSessions;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.type.ConversationPurpose;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.modelask.application.ModelAskRuns;
import com.bifos.assistant.chat.modelask.application.TestModelAskRuns.Judging;
import com.bifos.assistant.chat.modelask.application.TestModelAskRuns;
import com.bifos.assistant.chat.modelchoice.application.ModelExecutionStart;
import com.bifos.assistant.chat.modelchoice.application.ModelTierService;
import com.bifos.assistant.chat.modelchoice.application.PersonalRunFailures;
import com.bifos.assistant.chat.modelchoice.application.dto.ResolvedModelTier;
import com.bifos.assistant.chat.modelchoice.application.dto.StartedModelExecution;
import com.bifos.assistant.chat.modelchoice.application.port.PersonalCredentialFailures;
import com.bifos.assistant.chat.nextturn.application.MidTurnJudgeRuns;
import com.bifos.assistant.chat.nextturn.application.dto.MidTurnJudged;
import com.bifos.assistant.chat.room.application.RoomContext;
import com.bifos.assistant.chat.starter.application.StarterSuggestionService;
import com.bifos.assistant.chat.starter.config.StarterProperties;
import com.bifos.assistant.chat.turn.config.MidTurnProperties;
import com.bifos.assistant.connector.handoff.application.HandoffLoginJudgeRuns;
import com.bifos.assistant.connector.handoff.application.LoginJudgePurge;
import com.bifos.assistant.connector.handoff.config.LoginJudgeProperties;
import com.bifos.assistant.deploy.application.DeployIntake;
import com.bifos.assistant.deploy.application.dto.Admission;
import com.bifos.assistant.hermes.application.port.HermesRequestRejected;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.runtime.application.AgentRuntimes;
import com.bifos.assistant.runtime.application.dto.RunCommand;
import com.bifos.assistant.runtime.application.dto.RunResult;
import com.bifos.assistant.runtime.application.port.AgentRuntime;
import com.bifos.assistant.runtime.domain.RuntimeTarget;
import com.bifos.assistant.runtime.application.dto.RunOutcome;
import com.bifos.assistant.runtime.domain.type.RuntimeKind;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.TestAgentProfileChanges;
import com.bifos.assistant.usage.execution.application.ExecutionRecorder;
import com.bifos.assistant.usage.execution.application.LoginJudgeExecutions;
import com.bifos.assistant.usage.execution.application.LostRunRelease;
import com.bifos.assistant.usage.execution.application.MidTurnJudgeExecutions;
import com.bifos.assistant.usage.execution.application.UserExecutionLimiter;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.ConversationSessionExecutions;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.invocation.InvocationOnMock;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * 모델에게 한 번 묻는 다섯 곳이 상황마다 무엇을 어떤 순서로 하는지 표로 고정한다. 기다리는 한도, 결과를 받지 못한 실행의 정리, 실행 줄의 칸과 실패
 * 코드가 자리마다 다르다. 실행을 한 모듈로 모으기 전의 코드에서 뽑은 표라, 어긋나면 어느 자리의 동작이 바뀐 것이다.
 *
 * <p>다섯 곳을 모두 볼 수 있는 가장 위 패키지에 둔다.
 */
class ModelAskCallersTest {

    private static final CurrentUser USER = new CurrentUser(5L, "member@example.com", "사용자", 1L, UserRole.MEMBER);
    private static final Instant NOW = Instant.parse("2026-01-02T03:00:00Z");
    private static final Long ORIGIN = 40L;
    private static final RuntimeTarget TARGET = new RuntimeTarget(RuntimeKind.HERMES, "http://hermes", "dad");
    private static final ModelChoice CHOICE = ModelChoice.of("p1", "m1", null);


    /** 묻는 다섯 곳과 그 자리가 읽을 수 있는 답이다. */
    enum Place {
        LOGIN("{\"login\": true}"),
        MID_TURN("{\"intent\": \"new\"}"),
        SUMMARY("요약"),
        STARTER("[\"일정 정리해 줘\"]"),
        MEANING("{\"conditions\": [{\"condition\": \"같다\", \"reason\": \"같은 말\", \"met\": true}]}");


        private final String good;


        Place(String good) {
            this.good = good;
        }
    }

    /** 묻는 동안 생길 수 있는 일이다. */
    enum Case {
        /** 읽을 수 있는 답 */
        GOOD,
        /** 성공했는데 읽을 수 없는 답 */
        UNREADABLE,
        /** 성공했는데 빈 답 */
        BLANK,
        /** 실패로 끝난 실행 */
        FAILED,
        /** provider 계정이 막혀 실패로 끝난 실행 */
        BLOCKED,
        /** 기다리다 시간 초과 */
        LATE,
        /** 오류 코드가 없는 예외 */
        BROKEN,
        /** 보냈는데 런타임이 거절 */
        REJECTED,
        /** 고른 모델을 그룹이 숨김 */
        HIDDEN,
        /** 모델을 정하지 못함 */
        UNRESOLVED,
        /** 에이전트가 꺼짐 */
        DISABLED,
        /** 사용자 실행 한도에 닿음 */
        BUSY,
        /** 성공했는데 실행 줄을 끝내지 못함 */
        UNSAVED
    }


    private final List<String> trace = new ArrayList<>();


    @ParameterizedTest(name = "{0}")
    @EnumSource(Place.class)
    @DisplayName("묻는 자리마다 기다리는 한도, 정리, 실행 줄의 칸과 실패 코드가 정한 표와 같다")
    void keepsEachPlaceBehaviour(Place place) throws IOException {
        Map<String, String> actual = new TreeMap<>();
        for (Case situation : Case.values()) {
            trace.clear();
            String outcome = new World(place, situation).ask();
            actual.put(situation.name(), String.join(" > ", trace) + " => " + outcome);
        }

        assertThat(lines(actual)).isEqualTo(expected(place));
    }


    private static String lines(Map<String, String> rows) {
        return rows.entrySet().stream().map(row -> row.getKey() + ": " + row.getValue()).collect(Collectors.joining("\n"));
    }


    /** 한 자리에서 한 상황을 겪는 대역 한 벌이다. 남길 일을 {@link #trace} 에 차례로 적는다. */
    private final class World {

        private final Place place;
        private final Case situation;
        private final Agent agent = mock(Agent.class);
        private final AgentExecution execution = mock(AgentExecution.class);
        private final AgentExecution origin = mock(AgentExecution.class);
        private final AgentExecutionRepository rows = mock(AgentExecutionRepository.class);
        private final ModelTierService tiers = mock(ModelTierService.class, call -> switch (call.getMethod().getName()) {
            case "judgeChoice", "ownerDetachedChoice", "resolveAutomatic" -> choose(call);
            case "requireRunnable" -> hidden();
            default -> null;
        });
        private final ExecutionRecorder recorder = mock(ExecutionRecorder.class, this::record);
        private final MidTurnJudgeExecutions midTurnRows = mock(MidTurnJudgeExecutions.class, this::record);
        private final AgentRuntime runtime = mock(AgentRuntime.class, this::remote);
        private final AgentRuntimes runtimes = mock(AgentRuntimes.class, call -> runtime);
        private final UserExecutionLimiter limiter = mock(UserExecutionLimiter.class, this::note);
        private final PersonalRunFailures personal = mock(PersonalRunFailures.class, call -> {
            note(call);
            return Optional.empty();
        });
        private final LoginJudgeExecutions marks = mock(LoginJudgeExecutions.class, this::note);
        private final LoginJudgePurge purge = mock(LoginJudgePurge.class, this::note);
        private final LostRunRelease lostRuns = mock(LostRunRelease.class, this::note);
        private final DeployIntake intake = mock(DeployIntake.class, call -> {
            if (call.getMethod().getName().equals("admitAuto")) {
                return Optional.of(mock(Admission.class));
            }
            return note(call);
        });
        private final AgentProfileChanges changes = TestAgentProfileChanges.lockedOn(agent);
        private final ModelExecutionStart starts = new ModelExecutionStart(changes, provider(PersonalCredentialFailures.class, Map.of()));
        private final ModelAskRuns asks = TestModelAskRuns.of(runtimes, limiter, recorder, tiers, starts, personal, lostRuns, intake,
            new Judging(changes, midTurnRows, marks, purge));


        private World(Place place, Case situation) {
            this.place = place;
            this.situation = situation;
            when(agent.id()).thenReturn(3L);
            when(agent.isReadableBy(any())).thenReturn(true);
            when(agent.enabled()).thenReturn(situation != Case.DISABLED);
            when(agent.runtimeTarget()).thenReturn(TARGET);
            when(execution.id()).thenReturn(90L);
            when(execution.userId()).thenReturn(USER.id());
            when(origin.id()).thenReturn(ORIGIN);
            when(origin.userId()).thenReturn(USER.id());
            when(origin.agentId()).thenReturn(3L);
            when(origin.provider()).thenReturn("p0");
            when(rows.findById(ORIGIN)).thenReturn(Optional.of(origin));
        }


        private String ask() {
            return switch (place) {
                case LOGIN -> login();
                case MID_TURN -> midTurn();
                case SUMMARY -> summary();
                case STARTER -> starter();
                case MEANING -> meaning();
            };
        }


        private String login() {
            AgentService agents = mock(AgentService.class);
            when(agents.findById(3L)).thenReturn(Optional.of(agent));
            AppUserRepository users = mock(AppUserRepository.class);
            AppUser user = mock(AppUser.class);
            when(user.id()).thenReturn(USER.id());
            when(user.role()).thenReturn(UserRole.MEMBER);
            when(users.findById(USER.id())).thenReturn(Optional.of(user));
            HandoffLoginJudgeRuns runs = new HandoffLoginJudgeRuns(rows, agents, users, asks, new LoginJudgeProperties(ModelTier.INSTANT));
            LoginJudgeAnswer answer = runs.ask(new LoginJudgeRun(USER.id(), ORIGIN, true, "지시문", "물음"));
            return "text=" + answer.text() + " unanswered=" + answer.unanswered();
        }


        private String midTurn() {
            MidTurnJudgeRuns runs = new MidTurnJudgeRuns(
                LiveProperties.fixed(MidTurnProperties.class, new MidTurnProperties(true, ModelTier.INSTANT, Duration.ofSeconds(5))), rows, asks,
                Clock.fixed(NOW, ZoneOffset.UTC));
            MidTurnJudged judged = runs.judge(USER, ORIGIN, "물음", Set.of());
            return "row=" + judged.executionId() + " " + judged.verdict().action() + " " + judged.verdict().failure();
        }


        private String summary() {
            ConversationSessionExecutions sessionRows = mock(ConversationSessionExecutions.class);
            Conversation conversation = mock(Conversation.class);
            when(conversation.id()).thenReturn(7L);
            when(conversation.purpose()).thenReturn(ConversationPurpose.ROOM);
            when(conversation.hermesRootSessionId()).thenReturn("root");
            when(conversation.hermesSessionId()).thenReturn("session");
            when(sessionRows.findFirstRootStartedAt(7L, "root")).thenReturn(NOW.minus(Duration.ofDays(1)));
            ServiceTimeProperties serviceTime = mock(ServiceTimeProperties.class);
            when(serviceTime.zone()).thenReturn(ZoneId.of("Asia/Seoul"));
            boolean[] rolled = new boolean[1];
            TransactionTemplate transactions = mock(TransactionTemplate.class, call -> {
                rolled[0] = true;
                return null;
            });
            new RoomContext(sessionRows, mock(ChatMessageRepository.class), mock(ConversationSessions.class), asks,
                Clock.fixed(NOW, ZoneOffset.UTC), serviceTime, transactions)
                    .rollIfNewDay(USER, agent, conversation, false, notice -> {
                    });
            return "rolled=" + rolled[0];
        }


        private String starter() {
            AgentService agents = mock(AgentService.class);
            Agent readable = mock(Agent.class);
            when(readable.id()).thenReturn(3L);
            when(readable.enabled()).thenReturn(true);
            when(readable.runtimeTarget()).thenReturn(TARGET);
            when(agents.requireReadable(USER, "dad")).thenReturn(readable);
            StarterSuggestionService service = new StarterSuggestionService(
                LiveProperties.fixed(StarterProperties.class, new StarterProperties(true, Duration.ofDays(1), 3, Duration.ofMinutes(10))), agents,
                mock(ConversationRepository.class), mock(ChatMessageRepository.class), asks, new ObjectMapper(), Clock.fixed(NOW, ZoneOffset.UTC), Runnable::run, intake);
            service.read(USER, "dad");
            List<String> asked = List.copyOf(trace);
            // 실패 시각을 적었으면 재시도 시간 안이라 NONE 이고, 건너뛰었으면 다시 만들기를 시작한다
            String status = String.valueOf(service.read(USER, "dad").status());
            trace.clear();
            trace.addAll(asked);
            return status;
        }


        private String meaning() {
            EvalRuns runs = mock(EvalRuns.class);
            when(runs.newModelSession(9L)).thenReturn("eval-session");
            return new ScenarioMeaningJudge(runs, runtimes, asks)
                .matches(9L, USER, agent, "뜻", "답").map(judged -> "judged=" + judged).orElse("empty");
        }


        private Object choose(InvocationOnMock call) {
            if (situation == Case.UNRESOLVED) {
                throw new ApiException(ErrorCode.MODEL_NOT_CONFIGURED, "no model");
            }
            return new ResolvedModelTier(CHOICE, ModelTier.MEDIUM);
        }


        private Object hidden() {
            if (situation == Case.HIDDEN) {
                throw new ApiException(ErrorCode.MODEL_HIDDEN, "hidden");
            }
            return null;
        }


        /** 실행 줄에 적는 일을 남긴다. */
        private Object record(InvocationOnMock call) {
            String method = call.getMethod().getName();
            boolean begins = method.startsWith("start");
            if (begins && situation == Case.BUSY) {
                throw new ApiException(ErrorCode.USER_BUSY, "busy");
            }
            note(call);
            if (begins) {
                Arrays.stream(call.getArguments()).filter(value -> value instanceof String text && text.contains("judge-")).findFirst()
                    .ifPresent(session -> when(execution.hermesSessionId()).thenReturn((String)session));
            }
            if (method.equals("attachRunId")) {
                when(execution.hermesRunId()).thenReturn("run-1");
            }
            if (method.equals("complete") && situation == Case.UNSAVED) {
                throw new IllegalStateException("db");
            }
            return begins || method.equals("complete") || method.equals("fail") ? execution : null;
        }


        /** 런타임에 보낸 일을 남기고 상황에 맞는 결과를 준다. */
        private Object remote(InvocationOnMock call) {
            note(call);
            return switch (call.getMethod().getName()) {
                case "submit" -> {
                    if (situation == Case.REJECTED) {
                        throw new HermesRequestRejected(ErrorCode.HERMES_UNAVAILABLE, "rejected", 400, null);
                    }
                    yield "run-1";
                }
                case "awaitCompletion" -> result();
                default -> null;
            };
        }


        private RunResult result() {
            return switch (situation) {
                case LATE -> throw new ApiException(ErrorCode.HERMES_RUN_TIMEOUT, "late");
                case BROKEN -> throw new IllegalStateException("broken");
                case FAILED -> ended(RunOutcome.FAILED, "", false);
                case BLOCKED -> ended(RunOutcome.FAILED, "", true);
                case BLANK -> ended(RunOutcome.SUCCEEDED, " ", false);
                case UNREADABLE -> ended(RunOutcome.SUCCEEDED, "읽을 수 없는 글", false);
                default -> ended(RunOutcome.SUCCEEDED, place.good, false);
            };
        }


        private RunResult ended(RunOutcome outcome, String output, boolean blocked) {
            return new RunResult("run-1", "s", outcome, outcome == RunOutcome.SUCCEEDED ? "completed" : "failed", output, null, null, null, null, null, null,
                true, blocked);
        }


        private Object note(InvocationOnMock call) {
            // 기다릴 때 넘기는 실행은 보낸 것과 같아 한 번만 적는다
            Stream<Object> arguments = Arrays.stream(call.getArguments())
                .filter(value -> !(value instanceof RunCommand && call.getMethod().getName().equals("awaitCompletion")));
            trace.add(call.getMethod().getName() + arguments.map(this::shown).filter(text -> !text.isEmpty())
                .collect(Collectors.joining(", ", "(", ")")));
            return null;
        }


        /** 표에 적을 글이다. 늘 같은 사용자와 에이전트, 실행 줄, 보낼 곳은 뺀다. */
        private String shown(Object value) {
            if (value instanceof CurrentUser || value instanceof Agent || value instanceof RuntimeTarget || value == execution) {
                return "";
            }
            if (value == origin) {
                return "origin";
            }
            if (value instanceof ModelChoice choice) {
                return choice.equals(CHOICE) ? "chosen" : "default";
            }
            if (value instanceof RunResult) {
                return "result";
            }
            if (value instanceof StartedModelExecution<?>) {
                return "started";
            }
            if (value instanceof RunCommand command) {
                return "provider=" + command.provider() + " model=" + command.model() + " input=" + ends(command.input()) + " session=" + masked(command.sessionId()) + " instructions=" + (command.instructions() != null);
            }
            return masked(value);
        }


        /** 여러 줄인 입력은 첫 줄과 마지막 줄만 보인다. 첫 줄은 물음의 표지이고 마지막 줄은 그 자리가 넣은 글이다. */
        private static String ends(String input) {
            String[] lines = input.split("\n");
            return lines.length == 1 ? input : lines[0] + ".." + lines[lines.length - 1];
        }


        /** 판단 session 은 앞머리 뒤가 무작위라 가린다. */
        private static String masked(Object value) {
            return String.valueOf(value).replaceAll("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}", "*");
        }
    }


    private static <T> ObjectProvider<T> provider(Class<T> type, Map<String, Object> beans) {
        StaticListableBeanFactory factory = new StaticListableBeanFactory(beans);
        return factory.getBeanProvider(type);
    }


    /** 모으기 전 코드의 동작이다. 자리마다 상황 이름 차례로 적는다. */
    private static String expected(Place place) throws IOException {
        try (InputStream in = ModelAskCallersTest.class.getResourceAsStream("/quality/model-ask-callers.txt")) {
            String table = new String(Objects.requireNonNull(in).readAllBytes(), StandardCharsets.UTF_8);
            return Arrays.stream(table.split("(?m)^## ")).filter(section -> section.startsWith(place.name() + "\n")).findFirst().orElseThrow()
                .substring(place.name().length() + 1).strip();
        }
    }
}
