package com.bifos.assistant.proactive.check.application;

import com.bifos.assistant.context.application.dto.AssembledContext;
import com.bifos.assistant.context.domain.UnattendedInstructions;
import com.bifos.assistant.context.application.dto.InstructionScope;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.feedback.domain.type.FeedbackEventType;
import com.bifos.assistant.feedback.domain.type.FeedbackSubjectType;
import com.bifos.assistant.followup.application.dto.FollowUpSnapshot;
import com.bifos.assistant.followup.application.dto.RecentSuggestion;
import com.bifos.assistant.followup.domain.type.FollowUpStatus;
import com.bifos.assistant.instruction.domain.InstructionCatalog;
import com.bifos.assistant.instruction.domain.InstructionSet;
import com.bifos.assistant.proactive.check.config.ProactiveCheckProperties;
import com.bifos.assistant.proactive.check.application.dto.CheckNow;
import com.bifos.assistant.proactive.check.application.dto.EventBatch;
import com.bifos.assistant.proactive.check.application.port.CheckPlugins;
import com.bifos.assistant.proactive.check.domain.CheckReport;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.ReportedFinding;
import com.bifos.assistant.proactive.check.domain.type.CheckStatus;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.util.ExternalData;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.time.Instant;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * 변화 신호와 기억에서 꺼낸 최근 일, 그 사용자와 에이전트의 최근 제안과 최근 보고가 알린 것, 그 사용자의 열린 할 일을 살펴보기 입력으로 조립한다.
 *
 * <p>모델이 읽는 시각과 날짜는 모두 {@link CheckNow} 의 서비스 시간대로 적는다. 기간과 경계는 {@link Instant} 로 견준다.
 */
class ProactiveCheckInput {
    private static final String UNKNOWN = "모름";
    private static final String NO_PLUGINS = "붙은 플러그인이 없다.";
    private static final String NO_RECENT_REPORTED = "최근 보고에서 알린 것이 없다.";
    private static final String NO_RECENT_SUGGESTIONS = "최근 제안이 없다.";
    private static final String NO_OPEN_FOLLOW_UPS = "열린 할 일이 없다.";
    /** 입력에 싣는 열린 할 일의 최대 수다. 최근 것부터 싣고, 넘으면 싣지 못한 수를 적는다. */
    static final int OPEN_FOLLOW_UPS_MAX = 50;
    /** 입력에 싣는 이미 알린 발견의 최대 수다. 기간 안의 것을 모두 싣기 위한 값이고, 입력이 끝없이 길어지는 것만 막는다. */
    static final int REPORTED_FINDINGS_MAX = 200;
    /** 입력에 싣는 사건 보고의 발견 최대 수다. 메일 알림이 많아도 살펴보기가 알린 발견이 밀려나지 않게 따로 센다. */
    static final int REPORTED_EVENT_FINDINGS_MAX = 100;
    /** 입력에 싣는 받아들인 문제 키의 최대 수다. 발견과 따로 센다. */
    static final int REPORTED_PROBLEMS_MAX = 100;
    /** 알린 사실이 상한을 넘어 다 싣지 못했다는 표시다. {@code proactive-check} 지시문이 이 글의 뜻을 모델에 알린다. */
    static final String FACTS_CUT = " (상한을 넘어 일부가 잘렸다)";

    /** 입력에 싣는 제안 줄의 상태 낱말이다. */
    private static final Map<FollowUpStatus, String> STATUS_LABELS = new EnumMap<>(Map.of(
        FollowUpStatus.PROPOSED, "제안됨",
        FollowUpStatus.OPEN, "챙기는 중",
        FollowUpStatus.DONE, "끝남",
        FollowUpStatus.DROPPED, "하지 않음",
        FollowUpStatus.REJECTED, "거절함"));

    /**
     * 입력에 싣는 반응 낱말이다. 노출과 열기는 반응이 아니라 싣지 않는다. {@code DISMISSED} 는 지금 화면에서 숨긴 것과 받아들인 할 일을
     * 하지 않기로 한 것을 함께 가리켜 「내림」 으로 적는다. 어느 쪽인지는 같은 줄의 상태가 보인다.
     */
    private static final Map<FeedbackEventType, String> REACTION_LABELS = new EnumMap<>(Map.of(
        FeedbackEventType.ACCEPTED, "받아들임",
        FeedbackEventType.REJECTED, "거절",
        FeedbackEventType.DISMISSED, "내림",
        FeedbackEventType.POSTPONED, "미룸",
        FeedbackEventType.RESTORED, "되돌림",
        FeedbackEventType.EDITED, "고침",
        FeedbackEventType.EXECUTION_SUCCEEDED, "끝냄"));

    private final InstructionSet set;
    private final CurrentUser owner;
    private final Long agentId;
    private final ProactiveCheck check;
    /** 사건 실행이 살펴볼 새 항목이다. 다른 계기는 null 이다. */
    private final EventBatch event;
    private final ProactiveCheckRun.Deps deps;


    ProactiveCheckInput(
        InstructionSet set, CurrentUser owner, Long agentId, ProactiveCheck check, EventBatch event, ProactiveCheckRun.Deps deps) {
        this.set = set;
        this.owner = owner;
        this.agentId = agentId;
        this.check = check;
        this.event = event;
        this.deps = deps;
    }


    String buildInput(CheckNow now) {
        StringBuilder text = new StringBuilder(set.part(InstructionCatalog.PROACTIVE_CHECK, event == null ? "opening" : "event-opening"))
            .append("\n\n지금 시각: ")
            .append(now.text());
        if (event != null) {
            text.append("\n\n").append(eventSection());
        }
        text.append("\n\n붙은 플러그인\n").append(plugins());
        text.append("\n\n변화 신호\n");
        Optional<ProactiveCheck> last = deps.checks()
            .findFirstByUserIdAndAgentIdAndStatusNotAndSkippedReasonIsNullAndTriggerInOrderByIdDesc(
                owner.id(), agentId, CheckStatus.RUNNING, CheckTrigger.WAKE_TRIGGERS);
        if (last.isEmpty()) {
            text.append("- 지난 살펴보기: 처음\n- 그 뒤 사용자가 기본 대화에 보낸 메시지: ")
                .append(UNKNOWN)
                .append("\n- Memory 문맥이 지난 살펴보기와 같은지: ")
                .append(UNKNOWN);
        } else {
            ProactiveCheck previous = last.get();
            Instant endedAt = previous.finishedAt();
            text.append("- 지난 살펴보기: ")
                .append(now.textOf(endedAt == null ? previous.startedAt() : endedAt))
                .append("\n- 그 뒤 사용자가 기본 대화에 보낸 메시지: ")
                .append(userMessagesAfter(endedAt))
                .append("\n- Memory 문맥이 지난 살펴보기와 같은지: ")
                .append(memorySignal(previous));
        }
        // 사건 실행은 새 항목만 보므로 두 경계에서 뺀다(ADR-20261105 / event-watch).
        // 앞 살펴보기는 시작할 때 입력을 만들었으므로 그 시작 시각부터 본다. 실패하거나 멈춘 살펴보기는 모델이 결과를 내지 못해 경계를 옮기지 않는다. 모델 없이 건너뛴 살펴보기도 같다
        Instant since = deps.checks()
            .findFirstByUserIdAndAgentIdAndStatusAndSkippedReasonIsNullAndTriggerInOrderByIdDesc(
                owner.id(), agentId, CheckStatus.SUCCEEDED, CheckTrigger.WAKE_TRIGGERS)
            .map(ProactiveCheck::startedAt)
            .orElse(null);
        text.append("\n\n").append(deps.wakeMemory().section(set, owner, agentId, since, now));
        text.append("\n\n최근 제안\n").append(recentSuggestions(now.instant()));
        text.append("\n\n최근 보고에서 알린 것\n").append(recentReported(now));
        text.append("\n\n열린 할 일\n").append(openFollowUps());
        return text.toString();
    }


    /** 이 에이전트와, 맡길 수 있는 다른 에이전트에 붙은 플러그인의 이름과 id 다. 모델이 읽지 못한 출처의 {@code connectorId} 에 이 id 를 옮긴다. */
    private String plugins() {
        List<CheckPlugins.Attached> attached = deps.plugins().attachedTo(owner.id(), agentId);
        return attached.isEmpty()
            ? NO_PLUGINS
            : attached.stream().map(each -> "- " + each.title() + " (플러그인 id: " + each.connectorId() + (each.elsewhere() ? ", 다른 에이전트에 붙음)" : ")")).collect(Collectors.joining("\n"));
    }


    /** 그 시각 뒤 사용자가 기본 대화에 보낸 메시지 수. 시각이 없으면 「모름」, 기본 대화가 없으면 0개다. */
    private String userMessagesAfter(Instant after) {
        if (after == null) {
            return UNKNOWN;
        }
        return deps.rooms().find(owner.id())
            .map(room -> deps.messages().countByConversationIdAndRoleAndCreatedAtAfter(room.id(), MessageRole.USER, after))
            .orElse(0L)
            + "개";
    }


    /**
     * 지난 살펴보기의 루트 실행 줄에 적힌 문맥 지문과 이번 문맥의 지문을 견준다. 이번 지문은 실행 줄을 만들 때와 같은 두 메서드로 조립해
     * 구한다. 어느 쪽이든 없으면 「모름」 이다.
     */
    private String memorySignal(ProactiveCheck previous) {
        if (previous.rootExecutionId() == null) {
            return UNKNOWN;
        }
        String before = deps.executions()
            .findById(previous.rootExecutionId())
            .map(AgentExecution::instructionsHash)
            .orElse(null);
        AssembledContext context = deps.contextAssembler()
            .withResponseInstructions(deps.contextAssembler().assemble(owner, agentId, null, true), owner, InstructionScope.PROACTIVE, false, false, set);
        // 보기만 하는 기준은 앞 살펴보기가 받았을 때만 넣는다. 단추로 연 살펴보기와 매일 깨우기가 번갈아 돌아도 기억이 바뀐 것으로 보이지 않는다
        context = context.withInstructions(UnattendedInstructions.appendTo(context.instructions(), previous.trigger().viewOnly()));
        // 실행이 지시 끝에 넣는 비서 이름 구역도 같이 넣어야 이름을 지은 사용자의 지시가 늘 바뀐 것으로 보이지 않는다
        String current = deps.assistantName().appendTo(context, owner, agentId).instructionsHash();
        if (before == null || current == null) {
            return UNKNOWN;
        }
        return before.equals(current) ? "같음" : "바뀜";
    }


    /**
     * 그 사용자와 에이전트의 살펴보기가 낸 최근 제안 줄을 한 줄씩 적고 {@code <external-data>} 로 감싼다. 제목이 모델이 쓴 글이기 때문이다. 상태와 반응 낱말은
     * Control Plane 이 정하지만 같은 줄의 제목과 함께 감싼다.
     *
     * <p>거절한 줄은 싣고 받아들이지 않은 채 만료한 줄은 싣지 않는다. 반응은 그 줄에 사용자가 남긴 마지막 반응 사건이다.
     */
    private String recentSuggestions(Instant now) {
        ProactiveCheckProperties limits = deps.properties().current();
        List<RecentSuggestion> recent = deps.suggestions()
            .recentOfCheckAgent(owner.id(), agentId, now.minus(limits.digestWindow()), now, limits.digestMaxItems());
        if (recent.isEmpty()) {
            return NO_RECENT_SUGGESTIONS;
        }
        Map<String, FeedbackEventType> reactions = deps.reactions()
            .lastUserReactions(
                owner.id(),
                recent.stream().map(row -> FeedbackSubjectType.FOLLOW_UP.key(row.publicId())).toList(),
                REACTION_LABELS.keySet());
        String lines = recent.stream()
            .map(row -> "- " + orDash(row.title())
                + " · " + STATUS_LABELS.get(row.status())
                + " · 반응 " + REACTION_LABELS.getOrDefault(
                    reactions.get(FeedbackSubjectType.FOLLOW_UP.key(row.publicId())), "없음"))
            .collect(Collectors.joining("\n"));
        return ExternalData.wrap(lines);
    }


    /**
     * 같은 사용자와 에이전트의 {@code digest-window} 안의 보고가 알린 발견과 받아들인 문제 키를 최근 것부터 한 줄씩 적고
     * {@code <external-data>} 로 감싼다. 제목과 사실, 문제 키가 모델이 쓴 글이기 때문이다.
     *
     * <p>이미 알렸는지는 모델이 이 목록만 보고 정하므로 기간 안의 것을 모두 싣는다. 주제 키와 원문 주소가 같은 발견과 같은 문제 키는 마지막에
     * 알린 한 줄로 합친다. 주소가 다르면 같은 소식도 여러 줄로 남고, 어느 줄과 견줄지는 모델이 고르므로 계기를 가리지 않고 최근에 알린 줄부터 적는다. 살펴보기의 발견, 사건 보고의 발견, 문제 키의 상한은 따로 세고, 넘으면 싣지 못한 수를 적는다.
     *
     * <p>메시지 수는 그 보고를 남긴 살펴보기가 끝난 뒤부터 센다. 같은 살펴보기의 발견은 한 번만 센다.
     */
    private String recentReported(CheckNow now) {
        List<ProactiveCheck> reported = deps.checks()
            .findByUserIdAndAgentIdAndReportTextIsNotNullAndStartedAtAfterAndTriggerInOrderByIdDesc(
                owner.id(), agentId, now.instant().minus(deps.properties().current().digestWindow()), CheckTrigger.SPOT_TRIGGERS);
        Map<AnnouncedTopic, Announced> findings = new LinkedHashMap<>();
        Map<String, ProactiveCheck> problems = new LinkedHashMap<>();
        for (ProactiveCheck previous : reported) {
            if (previous.heldForBriefing()) {
                // 미뤄 두고 아직 어느 브리핑도 받지 않았다. 사용자가 모르는 소식이라 알린 것으로 싣지 않는다
                continue;
            }
            CheckReport report = deps.reports().of(previous).orElse(null);
            if (report == null) {
                continue;
            }
            report.announced().forEach(finding -> findings.putIfAbsent(
                new AnnouncedTopic(finding.topicKey(), finding.sourceUrl()), new Announced(finding, previous)));
            report.acceptedProblemKeys().forEach(key -> problems.putIfAbsent(key, previous));
        }
        if (findings.isEmpty() && problems.isEmpty()) {
            return NO_RECENT_REPORTED;
        }
        Map<Boolean, List<Announced>> byEvent = findings.values().stream()
            .collect(Collectors.partitioningBy(each -> each.check().trigger() == CheckTrigger.EVENT));
        List<Announced> checked = byEvent.get(false);
        List<Announced> events = byEvent.get(true);
        Map<Long, String> countsByCheck = new HashMap<>();
        String lines = Stream.concat(
            Stream.concat(checked.stream().limit(REPORTED_FINDINGS_MAX), events.stream().limit(REPORTED_EVENT_FINDINGS_MAX))
                .sorted(Comparator.comparing((Announced each) -> each.check().id()).reversed())
                .map(each -> announcedLine(each, countsByCheck, now)),
            problems.entrySet().stream().limit(REPORTED_PROBLEMS_MAX)
                .map(each -> "- 받아들인 문제 키 · " + each.getKey() + " · 알린 날 " + now.dateOf(each.getValue().startedAt())))
            .collect(Collectors.joining("\n"));
        return ExternalData.wrap(lines)
            + omitted("알린 발견 ", checked.size() - REPORTED_FINDINGS_MAX)
            + omitted("사건에서 알린 발견 ", events.size() - REPORTED_EVENT_FINDINGS_MAX)
            + omitted("받아들인 문제 키 ", problems.size() - REPORTED_PROBLEMS_MAX);
    }


    private String announcedLine(Announced announced, Map<Long, String> countsByCheck, CheckNow now) {
        ReportedFinding finding = announced.finding();
        ProactiveCheck check = announced.check();
        String line = "- " + orDash(finding.topicKey())
            + " · " + orDash(finding.title())
            + " · " + orDash(finding.sourceUrl())
            + " · 알린 날 " + now.dateOf(check.startedAt())
            + " · 그 뒤 사용자 메시지 " + countsByCheck.computeIfAbsent(check.id(), id -> userMessagesAfter(check.finishedAt()));
        return line + announcedFacts(finding);
    }


    /** 알린 사실 모두를 번호와 함께 적는다. 기록할 때 상한을 넘었으면 잘렸다고 적는다. 사실이 없으면 빈 글이다. */
    private static String announcedFacts(ReportedFinding finding) {
        if (finding.facts().isEmpty()) {
            return "";
        }
        StringBuilder text = new StringBuilder(" · 알린 사실:");
        for (int i = 0; i < finding.facts().size(); i++) {
            text.append(" (").append(i + 1).append(") ").append(finding.facts().get(i));
        }
        return finding.factsCut() ? text.append(FACTS_CUT).toString() : text.toString();
    }


    /** 상한을 넘어 싣지 못한 수의 줄이다. 넘지 않았으면 빈 글이다. */
    private static String omitted(String label, int count) {
        return count > 0 ? "\n이 밖에 " + label + count + "개는 싣지 않았다." : "";
    }


    /**
     * 그 사용자의 끝나지 않은 할 일을 최근 것부터 한 줄씩 적고 {@code <external-data>} 로 감싼다. 제목은 바깥 글을 읽은 실행이 적었을 수
     * 있다(rule-55). 이미 챙기는 일인지는 모델이 이 목록을 보고 정한다(ADR-093).
     */
    private String openFollowUps() {
        List<FollowUpSnapshot> open = deps.followUps().openAndProposedOf(owner.id());
        if (open.isEmpty()) {
            return NO_OPEN_FOLLOW_UPS;
        }
        String lines = open.reversed().stream()
            .limit(OPEN_FOLLOW_UPS_MAX)
            .map(row -> "- " + orDash(row.title()) + " · " + STATUS_LABELS.get(row.status()))
            .collect(Collectors.joining("\n"));
        return ExternalData.wrap(lines) + omitted("", open.size() - OPEN_FOLLOW_UPS_MAX);
    }


    /**
     * 사건 실행의 「새 사건」 절이다. 항목마다 식별자와 원문 링크를 한 줄씩 적고 {@code <external-data>} 로 감싼다. 식별자와 링크는 플러그인이
     * 낸 값이기 때문이다. 제목과 본문은 싣지 않는다. 모델이 도구로 읽는다.
     */
    private String eventSection() {
        String lines = event.ids().stream()
            .map(id -> "- " + id + " · " + event.linkOf(id))
            .collect(Collectors.joining("\n"));
        return "새 사건\n- 원천: " + event.sourceTitle() + " (플러그인 id: " + event.connectorId() + ")"
            + "\n- 새 " + event.noun() + ": " + event.newCount() + "건, 아래에 " + event.ids().size() + "건을 싣는다\n"
            + ExternalData.wrap(lines);
    }


    private static String orDash(String value) {
        return value == null || value.isBlank() ? "-" : value;
    }


    /** 같은 소식을 한 줄로 합치는 열쇠다. */
    private record AnnouncedTopic(String topicKey, String sourceUrl) {
    }

    /** 알린 발견과 그것을 마지막으로 알린 살펴보기다. */
    private record Announced(ReportedFinding finding, ProactiveCheck check) {
    }
}
