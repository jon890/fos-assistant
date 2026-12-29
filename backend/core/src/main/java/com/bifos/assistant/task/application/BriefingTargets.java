package com.bifos.assistant.task.application;

import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.application.PrimaryAgents;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.browser.application.BrowserAgentControl;
import com.bifos.assistant.browser.application.dto.AgentControlStatus;
import com.bifos.assistant.chat.modelchoice.domain.SharedQuotaExhaustedException;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.hermes.domain.CallResult;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.hermes.application.port.DashboardCallFailed;
import com.bifos.assistant.proactive.check.application.dto.BriefingContext.Guide;
import com.bifos.assistant.proactive.check.application.dto.BriefingContext.Held;
import com.bifos.assistant.proactive.check.application.dto.BriefingContext.Line;
import com.bifos.assistant.proactive.check.application.dto.BriefingContext.PluginLines;
import com.bifos.assistant.connector.briefing.application.BriefingConnections;
import com.bifos.assistant.connector.briefing.application.dto.BoundConnection;
import com.bifos.assistant.proactive.check.application.dto.BriefingContext;
import com.bifos.assistant.proactive.check.application.dto.BriefingContext.Delegate;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.proactive.check.application.HeldChecks;
import com.bifos.assistant.proactive.check.application.ProactiveCheckService;
import com.bifos.assistant.proactive.check.application.dto.BriefingContext.Stop;
import com.bifos.assistant.proactive.check.application.dto.BriefingContext.UserGuide;
import com.bifos.assistant.proactive.check.application.dto.BriefingContext.Web;
import com.bifos.assistant.proactive.check.application.port.BriefingDelegateGuides;
import com.bifos.assistant.task.domain.BriefingWebService;
import com.bifos.assistant.task.domain.Task;
import com.bifos.assistant.task.domain.type.TaskKind;
import com.bifos.assistant.task.infra.BriefingItems;
import com.bifos.assistant.task.infra.repository.TaskRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.task.application.port.EvaluationBriefingNews;
import com.bifos.assistant.task.config.BriefingResumeProperties;
import com.bifos.assistant.task.domain.type.TaskRunReason;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * 아침 브리핑 발화 하나를 기본 대화의 살펴보기로 연다. 규칙은 {@code docs/features/proactive/proactive/flow.md} 의
 * 「아침 브리핑」 의 「발화」 가 갖는다.
 *
 * <p>{@code connector} 가 {@code proactive} 보다 위층이라 연결과 판정 plugin 은 여기서 보고 맡길 곳의 code 만 넘긴다. 기본 비서는 발화 때
 * 다시 찾는다. Hermes 를 부르기 전에 막는 까닭은 셋이다.
 *
 * <ul>
 * <li>기본 비서가 없다: {@code AGENT_UNAVAILABLE}
 * <li>기본 비서의 profile 에 판정 plugin 이 없거나 읽지 못했다, 또는 살펴보기를 설정으로 껐다: {@code BLOCKED}. 위험한 도구를 막을 수 없다
 * <li>판정 plugin 을 확인했고 맡길 곳, 기본 비서에 붙은 켜진 연결, 플러그인 줄, 멈춘 일, 미뤄 둔 살펴보기, 켜진 웹 서비스, 다시 연결해야 하는 서비스가 모두 없다: {@code NO_CONNECTIONS}. 대화와 푸시를
 * 남기지 않는다. 멈춘 일을 짚는 설정을 껐으면 맡길 곳과 켜진 연결, 미뤄 둔 살펴보기, 켜진 웹 서비스가 없을 때 바로 건너뛴다
 * </ul>
 *
 * <p>켜진 웹 서비스는 발화 때 한 번 읽어 넣는다. 웹 서비스만 있어도 브리핑을 연다(briefing-personalization 스펙 DECISION18). 에이전트의 브라우저 사용이 꺼져
 * 있으면 읽을 것으로 주지 않고 까닭 글과 함께 넘겨 답 고치기가 줄을 붙이게 한다(스펙 DECISION32).
 *
 * <p>멈춘 일은 바쁨 판정 뒤에 모아 30초마다 다시 보는 {@code QUEUED} 발화가 매번 읽지 않게 한다(docs/features/proactive/resume-yesterday/design.md 의 「연결이
 * 없는 사람의 브리핑」). 평가 실행이 준비한 가상 소식이 있으면 모으지 않는다. 실제 사용자는 그 소식이 비어 지금처럼 모은다. 모으지 못하면 로그만 남기고 멈춘 일 없이 연다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class BriefingTargets implements BriefingDelegateGuides {

    private static final int MAX_CHARS = 2_000;
    private static final Pattern NEWLINES = Pattern.compile("\\R+");
    /** 평가 실행이 준비한 가상 소식을 묶는 플러그인 줄의 이름이다. */
    static final String EVALUATION_NEWS = "평가 소식";

    private final PrimaryAgents primaryAgents;
    private final AgentService agents;
    private final BriefingConnections connections;
    private final HermesConnectorClient installs;
    private final ProactiveCheckService proactiveChecks;
    private final BriefingStops briefingStops;
    private final HeldChecks heldChecks;
    private final TaskRepository tasks;
    private final BriefingItems items;
    private final EvaluationBriefingNews evaluationNews;
    private final BrowserAgentControl browserControl;
    private final LiveProperties<BriefingResumeProperties> resume;
    private final Clock clock;


    /**
     * 판정을 지나면 살펴보기를 연다. 막히면 {@code skip} 을 부르고, 주인의 하루 한도가 다해 막히면 {@code quotaSkip} 에 그 한도가 다시 채워지는 때를 넘긴다. 바쁘면 아무것도 하지 않아 발화가 {@code QUEUED} 로 남는다.
     *
     * @param link 저장한 살펴보기 줄의 번호와 대화로 발화 줄을 잇는다. 잇지 못하면 거짓
     * @return 살펴보기를 열었으면 참
     */
    boolean start(CurrentUser owner, BiPredicate<Long, Long> link, Consumer<TaskRunReason> skip, Consumer<Instant> quotaSkip) {
        Optional<Agent> primary = primaryAgents.of(owner);
        if (primary.isEmpty()) {
            skip.accept(TaskRunReason.AGENT_UNAVAILABLE);
            return false;
        }
        if (!guarded(primary.get())) {
            skip.accept(TaskRunReason.BLOCKED);
            return false;
        }
        List<BoundConnection> bindings = connections.candidates(owner.id());
        Reach reach = reach(owner, primary.get(), bindings);
        List<Delegate> delegates = reach.delegates();
        // 평가 실행이 준비한 가상 소식은 기본 비서에 붙은 켜진 연결의 줄처럼 읽는다. 준비하지 않은 사용자는 늘 비어 있다
        List<Line> news = evaluationNews(owner);
        // 사용자 지침과 웹 서비스는 발화 때 한 번 읽는다. 칸을 풀지 못하면 지침과 웹 서비스 없이 지금처럼 돈다
        Optional<Task> briefing = tasks.findFirstByOwnerUserIdAndKind(owner.id(), TaskKind.BRIEFING);
        List<Web> web = enabledWeb(briefing);
        boolean connected = !delegates.isEmpty() || reach.onPrimary() || !news.isEmpty() || !web.isEmpty();
        BriefingResumeProperties settings = resume.current();
        // 알리지 않고 넘긴 살펴보기가 있으면 켜진 연결이 없어도 브리핑을 연다. 가상 소식을 준비한 평가는 그 소식만 본다
        List<Held> held = news.isEmpty() ? heldChecks.forBriefing(owner.id(), clock.instant()) : List.of();
        // 권한이 만료돼 매일 빠지는 서비스는 그 한 줄만 있어도 브리핑으로 알린다. 가상 소식을 준비한 평가는 그 소식만 본다
        List<ConnectorConnection> lost = news.isEmpty() ? reach.lost() : List.of();
        if (!connected && !settings.enabled() && held.isEmpty() && lost.isEmpty()) {
            skip.accept(TaskRunReason.NO_CONNECTIONS);
            return false;
        }
        try {
            if (!proactiveChecks.briefingRoomAvailable(owner)) {
                return false;
            }
            Map<String, String> userGuides = briefing.flatMap(items::connectorGuides).orElseGet(Map::of);
            // 켜진 연결이 없어도 끈 서비스 목록은 남겨, 멈춘 일만 짚는 날에도 모델이 그 서비스를 읽지 않게 한다.
            BriefingContext gathered = context(bindings, primary.get().id(), delegates, news, userGuides);
            AgentControlStatus browser = web.isEmpty() ? AgentControlStatus.ALLOWED : browserControl.status(owner);
            BriefingContext context = gathered.withUserGuides(briefing.map(BriefingSchedules::userGuide).orElse(null), gathered.userGuides())
                .withWeb(browser.allowed() ? web : List.of(), browser.allowed() ? List.of() : web, webOffNote(browser));
            List<Stop> stops = settings.enabled() && news.isEmpty() ? stops(owner, settings) : List.of();
            // 기본 비서에 켜진 연결이 있으면 줄이 없어도 비서가 그 도구로 직접 읽으므로 연다
            if (delegates.isEmpty() && !reach.onPrimary() && context.lines().isEmpty()
                && stops.isEmpty() && web.isEmpty() && held.isEmpty() && lost.isEmpty()) {
                skip.accept(TaskRunReason.NO_CONNECTIONS);
                return false;
            }
            boolean evaluation = briefing.map(Task::evaluation).orElse(false);
            proactiveChecks.startBriefing(owner, primary.get().code(), delegates, context.withStops(stops).withHeld(held).withLost(titles(lost)), evaluation, check -> {
                if (!link.test(check.id(), check.conversationId())) {
                    throw new IllegalStateException("morning briefing could not link its task run");
                }
            });
        } catch (ApiException ex) {
            if (ex.code() == ErrorCode.USER_BUSY || ex.code() == ErrorCode.CONVERSATION_BUSY) {
                return false;
            }
            if (ex instanceof SharedQuotaExhaustedException quota) {
                quotaSkip.accept(quota.resetsAt());
                return false;
            }
            // 살펴보기를 꺼 둔 설정은 에이전트 탓이 아니다. 나머지 거절(에이전트 꺼짐, 지움)은 에이전트를 쓸 수 없는 것이다.
            skip.accept(ex.code() == ErrorCode.PROACTIVE_CHECK_UNAVAILABLE ? TaskRunReason.BLOCKED : TaskRunReason.AGENT_UNAVAILABLE);
            return false;
        }
        return true;
    }


    /**
     * 브리핑이 맡길 에이전트에 붙은 켜진 서비스의 사용자 지침을 지금 설정에서 읽는다(briefing-personalization 스펙 DECISION21). 입력의 서비스 지침 구역과
     * 같은 조건이다. 끈 서비스, 카탈로그에 없는 서비스, 지침 칸을 풀지 못한 날은 넣지 않는다. 브리핑 선언이 없는 서비스도 지침은 넣는다.
     */
    @Override
    public List<UserGuide> of(Long ownerUserId, Long agentId) {
        Map<String, String> guides = tasks.findFirstByOwnerUserIdAndKind(ownerUserId, TaskKind.BRIEFING)
            .flatMap(items::connectorGuides).orElseGet(Map::of);
        if (guides.isEmpty()) {
            return List.of();
        }
        Map<String, ConnectorManifest> catalog = connections.catalog().orElseGet(Map::of);
        return connections.targets(ownerUserId).stream()
            .filter(binding -> binding.connection().briefingEnabled() && binding.agentIds().contains(agentId))
            .map(BoundConnection::connection)
            .filter(connection -> guides.containsKey(connection.connectorId()) && catalog.containsKey(connection.connectorId()))
            .map(connection -> new UserGuide(catalog.get(connection.connectorId()).title(), guides.get(connection.connectorId())))
            .toList();
    }


    /**
     * 브리핑에 켜 두었고 기본 비서나 지금 맡길 수 있는 에이전트에 붙은 연결을 고른다. 준비된 것은 읽고 만료된 것은 다시 연결하라고 알린다. 읽을 연결과 알릴 연결을 같은 조건으로 정하려고 한
     * 곳에 둔다.
     */
    private Reach reach(CurrentUser owner, Agent primary, List<BoundConnection> bindings) {
        List<BoundConnection> enabled = bindings.stream().filter(binding -> binding.connection().briefingEnabled()).toList();
        List<Delegate> usable = delegates(owner, primary, agentIds(enabled));
        Set<Long> readers = Stream.concat(Stream.of(primary.id()), usable.stream().map(Delegate::id)).collect(Collectors.toSet());
        Map<Boolean, List<BoundConnection>> reachable = enabled.stream()
            .filter(binding -> binding.agentIds().stream().anyMatch(readers::contains))
            .collect(Collectors.partitioningBy(binding -> binding.connection().reconnectRequired()));
        Set<Long> reading = agentIds(reachable.get(false));
        return new Reach(usable.stream().filter(delegate -> reading.contains(delegate.id())).toList(), reading.contains(primary.id()),
            reachable.get(true).stream().map(BoundConnection::connection).toList());
    }


    private static Set<Long> agentIds(List<BoundConnection> bindings) {
        return bindings.stream().flatMap(binding -> binding.agentIds().stream()).collect(Collectors.toSet());
    }


    /** 화면에 쓰는 플러그인 제목이다. 카탈로그에 없으면 번호를 쓴다. */
    private List<String> titles(List<ConnectorConnection> lost) {
        if (lost.isEmpty()) {
            return List.of();
        }
        Map<String, ConnectorManifest> catalog = connections.catalog().orElseGet(Map::of);
        return lost.stream().map(ConnectorConnection::connectorId)
            .map(id -> catalog.containsKey(id) ? catalog.get(id).title() : id).toList();
    }


    private List<Web> enabledWeb(Optional<Task> briefing) {
        return briefing.flatMap(items::webServices).orElseGet(List::of).stream()
            .filter(BriefingWebService::enabled)
            .map(BriefingTargets::web)
            .toList();
    }


    static Web web(BriefingWebService service) {
        return new Web(service.id(), service.name(), service.url(), service.site(), service.read());
    }


    /** 브라우저 스위치가 꺼져 웹 서비스를 읽지 못하는 까닭 글이다. 쓸 수 있으면 null 이다. 답 고치기가 서비스마다 같은 글로 붙인다. */
    static String webOffNote(AgentControlStatus status) {
        return switch (status) {
            case ALLOWED -> null;
            case USER_OFF -> "에이전트의 브라우저 사용이 꺼져 있어 읽지 못했어요";
            case ADMIN_OFF -> "관리자가 에이전트의 브라우저 사용을 막아 읽지 못했어요";
            case FEATURE_OFF -> "이 서버에서 내 브라우저 기능이 꺼져 있어 읽지 못했어요";
        };
    }


    private List<Stop> stops(CurrentUser owner, BriefingResumeProperties settings) {
        try {
            return briefingStops.collect(owner, clock.instant(), settings.window());
        } catch (RuntimeException ex) {
            log.warn("아침 브리핑의 멈춘 일을 모으지 못했다 userId={}", owner.id(), ex);
            return List.of();
        }
    }


    /** 요청자가 주인이고 켜진 전문 에이전트 가운데 준비된 연결이 붙었고 판정 plugin 이 있는 것의 code 다. code 순이다. */
    private List<Delegate> delegates(CurrentUser owner, Agent primary, Set<Long> enabledAgentIds) {
        return agents.readableBy(owner).stream()
            .filter(agent -> !Objects.equals(agent.id(), primary.id()))
            .filter(agent -> Objects.equals(agent.ownerUserId(), owner.id()))
            .filter(agent -> enabledAgentIds.contains(agent.id()))
            .filter(this::guarded)
            .map(agent -> new Delegate(agent.id(), agent.code()))
            .toList();
    }


    /** 그 에이전트의 profile 에 판정 plugin 이 있는가. 읽지 못하면 없는 것으로 본다. */
    boolean guarded(Agent agent) {
        try {
            return installs.readToolGuard(agent.hermesProfile());
        } catch (RuntimeException ex) {
            log.warn("사람 없는 실행의 판정 plugin 을 읽지 못했다 agentId={}", agent.id(), ex);
            return false;
        }
    }


    private BriefingContext context(List<BoundConnection> bindings, Long primaryId, List<Delegate> delegates, List<Line> news,
        Map<String, String> userGuides) {
        Map<String, ConnectorManifest> catalog = connections.catalog().orElseGet(Map::of);
        List<PluginLines> lines = new ArrayList<>();
        if (!news.isEmpty()) {
            lines.add(new PluginLines(EVALUATION_NEWS, List.of(), news));
        }
        List<Guide> guides = new ArrayList<>();
        List<UserGuide> written = new ArrayList<>();
        List<String> excluded = new ArrayList<>();
        for (BoundConnection binding : bindings) {
            ConnectorConnection connection = binding.connection();
            ConnectorManifest manifest = catalog.get(connection.connectorId());
            if (!connection.briefingEnabled()) {
                excluded.add(manifest == null ? connection.connectorId() : manifest.title());
                continue;
            }
            // 만료된 연결은 읽지 못하므로 줄, 안내, 지침을 모으지 않는다. 알리는 것은 {@link #reach} 가 고른다
            if (connection.reconnectRequired()) {
                continue;
            }
            if (manifest == null) {
                continue;
            }
            boolean onPrimary = binding.agentIds().contains(primaryId);
            // 기본 비서에도 붙은 서비스는 비서가 직접 읽는다. code 를 비워 줄과 안내 제목이 「기본 비서가 직접 읽는다」 가 되게 한다
            List<String> codes = onPrimary ? List.of() : delegates.stream()
                .filter(delegate -> binding.agentIds().contains(delegate.id())).map(Delegate::code).toList();
            if (codes.isEmpty() && !onPrimary) {
                continue;
            }
            // 끈 서비스의 지침은 위에서 빠진다. 지침 글은 남아 다시 켜면 들어간다(스펙 DECISION11).
            // 브리핑 선언이 없는 서비스도 비서가 직접 읽으므로 지침은 선언 검사보다 먼저 모은다
            if (userGuides.containsKey(connection.connectorId())) {
                written.add(new UserGuide(manifest.title(), userGuides.get(connection.connectorId())));
            }
            if (manifest.briefing() == null) {
                continue;
            }
            if (manifest.briefing().instruction() != null) {
                guides.add(new Guide(manifest.title(), codes, manifest.briefing().instruction()));
            }
            if (manifest.briefing().tool() != null) {
                List<Line> result = lines(connection, manifest);
                if (!result.isEmpty()) {
                    lines.add(new PluginLines(manifest.title(), codes, result));
                }
            }
        }
        return new BriefingContext(lines, guides, excluded, List.of(), null, written);
    }


    private List<Line> lines(ConnectorConnection connection, ConnectorManifest manifest) {
        try {
            CallResult call = connections.call(connection, manifest);
            if (!call.ok()) {
                log.warn("아침 브리핑 줄을 읽지 못했다 connectorId={} reason={}", manifest.id(), call.error());
                return List.of();
            }
            return readLines(call);
        } catch (InvalidLines ex) {
            log.warn("아침 브리핑 줄을 읽지 못했다 connectorId={} reason={}", manifest.id(), ex.getMessage());
            return List.of();
        } catch (RuntimeException ex) {
            log.warn("아침 브리핑 줄을 읽지 못했다 connectorId={} reason={}", manifest.id(), DashboardCallFailed.describe(ex));
            return List.of();
        }
    }


    /** 평가 실행이 준비한 가상 소식을 줄 도구 결과와 같은 규칙으로 다듬는다. 빈 줄은 뺀다. */
    private List<Line> evaluationNews(CurrentUser owner) {
        return evaluationNews.lines(owner.id()).stream()
            .map(text -> new Line(normalize(text), false))
            .filter(line -> !line.text().isEmpty())
            .toList();
    }


    static List<Line> readLines(CallResult call) {
        JsonNode result = call.result();
        JsonNode rows = result == null ? null : result.get("lines");
        if (rows == null || !rows.isArray()) {
            throw new InvalidLines("invalid_lines");
        }
        List<Line> lines = new ArrayList<>();
        int chars = 0;
        for (JsonNode row : rows) {
            Line line;
            if (row.isString()) {
                line = new Line(normalize(row.asString()), false);
            } else {
                JsonNode text = row.get("text");
                JsonNode reference = row.get("reference");
                if (!row.isObject() || text == null || !text.isString()
                    || (reference != null && !reference.isBoolean()) || row.size() > (reference == null ? 1 : 2)) {
                    throw new InvalidLines("invalid_line");
                }
                line = new Line(normalize(text.asString()), reference != null && reference.asBoolean());
            }
            if (line.text().isEmpty()) {
                continue;
            }
            chars += line.text().codePointCount(0, line.text().length());
            if (chars > MAX_CHARS) {
                throw new InvalidLines("too_long");
            }
            lines.add(line);
        }
        return List.copyOf(lines);
    }


    private static String normalize(String text) {
        return NEWLINES.matcher(text.strip()).replaceAll(" ");
    }


    private static final class InvalidLines extends RuntimeException {
        InvalidLines(String reason) {
            super(reason);
        }
    }

    /**
     * 브리핑이 닿는 연결을 나눈 것이다.
     *
     * @param delegates 읽을 연결이 붙은 맡길 에이전트
     * @param onPrimary 기본 비서가 직접 읽을 연결이 있는가
     * @param lost 권한이 만료돼 다시 연결하라고 알릴 연결
     */
    private record Reach(List<Delegate> delegates, boolean onPrimary, List<ConnectorConnection> lost) {
    }
}
