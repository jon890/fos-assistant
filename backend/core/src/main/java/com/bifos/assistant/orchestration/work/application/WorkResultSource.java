package com.bifos.assistant.orchestration.work.application;

import com.bifos.assistant.chat.conversation.application.dto.AcceptedAccount;
import com.bifos.assistant.orchestration.subtask.application.WorkViews;
import com.bifos.assistant.usage.tree.application.UnattendedOrigins;
import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.delivery.application.ResultDeliveryRecorder;
import com.bifos.assistant.chat.delivery.application.dto.AutoTurnResult;
import com.bifos.assistant.chat.delivery.application.dto.ResultOrigin;
import com.bifos.assistant.chat.delivery.application.dto.DeliveryItemRef;
import com.bifos.assistant.chat.delivery.application.port.AutoTurnResultSource;
import com.bifos.assistant.instruction.application.InstructionSets;
import com.bifos.assistant.instruction.domain.InstructionCatalog;
import com.bifos.assistant.instruction.domain.InstructionSet;
import com.bifos.assistant.orchestration.delegation.config.DelegationProperties;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.domain.type.PurchaseScope;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import com.bifos.assistant.orchestration.subtask.infra.repository.DelegatedSubtaskRepository;
import com.bifos.assistant.orchestration.subtask.infra.SubtaskTexts;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.util.ExternalData;
import com.bifos.assistant.usage.execution.infra.repository.SubtaskExecutionRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 끝난 일의 결과를 그 일 하나만 담은 자동 turn 으로 낸다(docs/features/agent/multi-task-card/design.md 의 「일 하나의 결과 답」, ADR-20261204 /
 * work-result-answer).
 *
 * <p>낼 일은 마무리했고 그만두지 않았고 끝났거나 실패한 줄이 있으며 아직 전할 결과가 남은 일이다. 모두 실패한 일도 내서
 * 비서가 줄마다 못 한 까닭을 받는다. 결과 이름은 일 번호다. 알림 줄을 만들지
 * 않고 하나씩 따로 전한다. 전했다는 표시는 그 일의 하위 작업 실행 줄의 {@code result_delivered_at} 이다. 자동 turn 을 열 수 없으면 실행 없는 실패
 * 묶음으로 남겨 사용자가 다시 전달로 받는다.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class WorkResultSource implements AutoTurnResultSource {

    /** 전달 묶음의 항목에 적는 출처 이름이다. 결과 이름은 일 번호다. */
    public static final String SOURCE = "WORK";

    /** 구매를 맡긴 일이 섞인 결과의 글이다. 화면이 바뀌어 멈춘 구매는 여기 들지 않아, 비서가 까닭을 보고 묻거나 다시 맡긴다. */
    private static final String PURCHASE_NOT_PRESSED_NOTE = "바로 결제될 수 있어 구매 단추를 누르지 않은 일이면 알 방법 대신 읽은 값과 확인하지 못한 값, 누르면 바로 결제될 수 있어 누르지 않은 것을 말하고, 사고 싶으면 구매를 맡기면 된다고 알린다. ";

    private static final String NOT_PRESSED_NOTE = "구매 단추를 누르지 않은 일이면(바로 결제될 수 있거나 화면이 계속 바뀐 때) 알 방법 대신 읽은 값과 확인하지 못한 값, 누르지 않은 까닭을 말하고, 사고 싶으면 구매를 맡기면 된다고 알린다. ";

    /** 구매를 맡기지 않아 주문 준비가 거절된 결과의 문장이다. 지시문의 {@code purchase} 자리에 누르지 않은 구매의 글 뒤로 넣는다. */
    private static final String PURCHASE_NOT_GRANTED_NOTE = "구매 맡김이 없어 주문 준비가 거절된 결과(purchase_not_granted)는 사람에게 넘기거나 replaces 로 고쳐 맡기지 않는다. agent_delegate_steps 로 새 구매 계획 카드를 만든다. ";

    /** 실패한 줄의 글에서 {@code approval} 자리에 넣는 승인의 문장이다. */
    private static final String APPROVAL_NOT_RETRIED_NOTE = "승인을 거절했거나 기한이 지난 동작과 결과를 모르는 결제나 신청은 다시 시도하거나 맡기지 않는다.";

    /** 못 한 일의 답에 넣을 셋 뒤의 {@code unknown} 자리에 넣는 결제의 문장이다. */
    private static final String UNKNOWN_RESULT_NOTE = "결제나 신청의 결과를 모르면 못 했다고 하지 않고 모른다고 적고, 셋째는 내역 확인이다.";

    /** 멈춘 일의 다음 행동에서 {@code server-retry} 자리에 넣는 결제의 문장이다. */
    private static final String SERVER_RETRY_NOTE = "서버의 재시도는 네가 새로 맡기는 것과 달라, 결제나 신청이 아닌 일이 일시적인 오류로 멈췄으면 까닭을 적어 새로 맡긴다.";

    /**
     * 사용자가 결제를 닫은 줄이 실패했으면 넣는다. 그런 줄만 실패했으면 다시 맡기라는 안내(지시문 {@code work-result} 의 {@code failed}) 대신 이것만 보낸다. 그 안내는
     * 못 한 까닭을 받은 비서가 다른 방법을 쓰거나 다시 맡기게 하고 다시 맡기기 상한을 알린다(설계 「실패한 하위 작업 다시 하기」). 상한은 {@link RedelegationLimit} 이 지킨다.
     */
    static final String CLOSED_PAYMENT_NOTE = " 사용자가 결제를 마쳤거나 그만뒀다고 알리고 닫은 구매는 실패로 끝났어도 다른 방법으로 다시 하거나 새 일로 맡기지 않고, 결제 칸이나 못 한 까닭에 적은 사실만 전한다. 함께 부탁했고 아직 사지 않은 다른 상품은 그 상품만 새 일로 맡길 수 있다. 다른 상품에 선행 조건(예: 앞 결제 완료 확인)이 있으면 조건이 충족됐거나 사용자가 명시적으로 바꾼 경우에만 이어 간다. 할 일 닫기는 결제 완료가 아니며, 충족 여부를 모르면 보류하고 조회나 위임도 시작하지 않는다. 조건 없이 따로 부탁한 구매는 기존대로 처리한다.";

    /** 구매를 맡기지 않은 줄이 구매 단추를 막은 채 실패했으면 넣는다. 다시 맡기면 같은 단추 앞에서 또 멈추고 사용자에게 누르게 하기 쉽다. 같은 일이 다른 까닭으로 실패했을 수도 있어, 어느 까닭인지는 비서가 읽고 정하고 다시 맡기는 안내는 뒤에 그대로 둔다. */
    public static final String BLOCKED_PURCHASE_NOTE = " 못 한 까닭이 구매 단추 앞에서 멈춘 것이면 읽은 데까지 답하고, 누르면 결제될 수 있거나 화면이 바뀌어 누르지 않았다고 말하고, 구매를 원하면 말해 달라고 한다. "
        + "그 까닭으로는 새 일로 다시 맡기거나 화면을 사용자에게 넘기지 않는다. 사용자가 이미 사 달라고 했으면 이번 일로는 구매하지 못했으니 구매를 다시 부탁해 달라고 한다.";

    /** 서버가 정한 결제 결과는 결제 칸(끝난 줄)이나 못 한 까닭(실패한 줄)에 있다. 완료로 확인됨, 확인하지 못함, 적힌 결과가 없음의 세 갈래로 말하게 한다. */
    static final String PURCHASE_RESULT_NOTE = " 구매 결과에서는 결제와 주문 상세 조회의 결과를 나누어 전한다. 하위 작업 상태가 실패여도 실제 결제완료 내역을 확인했다면 "
        + "구매나 결제가 실패했다고 답하지 않는다. 결제 칸이나 못 한 까닭에 이번 결제가 완료로 확인됐다고 적혀 있으면 확인한 금액과 결제완료 사실을 먼저 말하고, "
        + "주문 상세만 확인하지 못했다면 그 사실과 까닭을 덧붙인다. 거기에 결제 결과가 확인되지 않았다고 적혀 있으면 주문 내역을 직접 다시 읽어 비슷한 결제완료 줄을 봤더라도 "
        + "이번 결제인지 확정하지 못했다고 말한다. 서버가 적은 결제 결과가 없으면 맡은 에이전트가 확인한 금액과 결제완료 사실을 먼저 말하고, 주문 상세만 확인하지 못했다면 그 사실과 까닭을 덧붙인다. "
        + "결제 단추를 누른 뒤 결과 조회가 실패하거나 결제완료 내역을 확인한 구매는 다시 결제하거나 다시 구매하도록 맡기지 않는다. "
        + "결과를 모르는 구매만, 사용자가 내역의 주문은 다른 주문이라고 분명히 답했을 때 새 카드로 다시 승인받는다. "
        + "맡긴 답에 값이 없다는 사실만으로 다른 후보의 값을 확인하지 못했다고 단정하지 않는다. 카드 기록이나 다른 근거가 없으면 그 후보 가격을 새로 말하지 않는다.";

    /** 이보다 오래전에 마무리한 일은 깨우지 않는다. 훑기가 옛 일을 매번 다시 보지 않는다. Hermes 내장 위임 결과의 기준과 같다. */
    static final Duration HORIZON = Duration.ofHours(24);

    private final DelegatedSubtaskRepository subtasks;
    private final SubtaskTexts texts;
    private final WorkViews views;
    private final SubtaskExecutionRepository subtaskExecutions;
    private final AgentService agents;
    private final ResultDeliveryRecorder deliveries;
    private final TransactionTemplate transactions;
    private final LiveProperties<DelegationProperties> properties;
    private final Clock clock;
    private final UnattendedOrigins origins;
    private final InstructionSets instructions;


    /** 못 한 일의 답에 꼭 들어갈 셋이다. 긴 안내 가운데에 두면 비서가 다음에 할 일을 빠뜨려 안내의 맨 앞에 둔다. */
    public static String notDoneNote(InstructionSet set) {
        return set.part(InstructionCatalog.WORK_RESULT, "not-done", Map.of("unknown", UNKNOWN_RESULT_NOTE));
    }


    /**
     * 담당이 까닭을 들어 멈춘 일을 받은 비서의 다음 행동이다. 어느 까닭인지는 비서가 담당의 글을 읽고 정하고 서버는 글을 검사하지 않는다(설계 「실패한 하위 작업
     * 다시 하기」 의 「까닭을 들어 멈춘 일」). 도구가 바로 주는 결과의 다음 방법도 같은 글을 쓴다.
     */
    public static String stoppedNote(InstructionSet set) {
        return set.part(InstructionCatalog.WORK_RESULT, "stopped", Map.of("not-done", notDoneNote(set), "server-retry", SERVER_RETRY_NOTE));
    }


    /**
     * 누르지 않은 구매 단추를 사용자에게 권하면 모르는 사이 결제할 수 있어, 대신 답할 것을 알린다. 도구가 바로 주는 결과에도 같은 글을 쓴다.
     *
     * @param purchase 주문서를 열거나 사 달라고 맡긴 일이 하나라도 있는가
     */
    public static String notPressedNote(boolean purchase) {
        return purchase ? PURCHASE_NOT_PRESSED_NOTE : NOT_PRESSED_NOTE;
    }


    @Override
    public String source() {
        return SOURCE;
    }


    @Override
    public boolean separate() {
        return true;
    }


    @Override
    public List<AutoTurnResult> undelivered(Long conversationId) {
        List<AutoTurnResult> found = new ArrayList<>();
        for (Long workId : subtasks.findUndeliveredWorkIds(conversationId)) {
            List<DelegatedSubtask> rows = subtasks.findByWorkIdOrderBySeqAsc(workId);
            if (!rows.isEmpty()) {
                found.add(resultOf(workId, rows));
            }
        }
        return found;
    }


    /** 결과 글을 만들지 않고 전하지 않은 일의 번호만 읽는다. */
    @Override
    public List<String> undeliveredKeys(Long conversationId) {
        return subtasks.findUndeliveredWorkIds(conversationId).stream().map(String::valueOf).toList();
    }


    /** 알림 줄을 저장하는 트랜잭션에 함께 든다. 일마다 하위 작업 실행 줄에 시각을 적고, 한 줄이라도 바꾼 일의 수를 돌려준다. */
    @Override
    @Transactional
    public int markDelivered(List<String> keys, Instant now) {
        int marked = 0;
        for (Long workId : idsOf(keys)) {
            if (claim(workId, now, null)) {
                marked++;
            }
        }
        return marked;
    }


    private boolean claim(Long workId, Instant now, Long receiverId) {
        // 개별 중지한 실행과 시작 실패가 섞이면 두 표시를 한 트랜잭션에서 모두 바꾼다.
        int runs = subtaskExecutions.markWorkDelivered(workId, now);
        int failures = subtasks.claimStartFailure(workId, receiverId);
        return runs > 0 || failures > 0;
    }


    /** 요청자의 그 대화에서 마무리했고 그만두지 않은 일만 같은 입력으로 다시 만든다. 남의 일이나 없는 번호는 뺀다(rule-47). */
    @Override
    public List<AutoTurnResult> resultsFor(Long conversationId, Long userId, List<String> keys) {
        List<AutoTurnResult> found = new ArrayList<>();
        for (Long workId : idsOf(keys)) {
            List<DelegatedSubtask> rows = subtasks.findByWorkIdOrderBySeqAsc(workId);
            boolean own = !rows.isEmpty() && rows.stream().allMatch(row -> Objects.equals(row.userId(), userId)
                && Objects.equals(row.conversationId(), conversationId));
            if (own && rows.getFirst().workFinishedAt() != null && rows.getFirst().workStoppedAt() == null
                && !"LOGIN_EXPIRED".equals(rows.getFirst().workFinishReason())) {
                found.add(resultOf(workId, rows));
            }
        }
        return found;
    }


    /** 하위 작업 줄마다 낸다. 한 일에 다른 답이 줄을 더했을 수 있어 줄마다 맡긴 쪽이 다르다. */
    @Override
    public List<ResultOrigin> originsOf(Long conversationId, Long userId, List<String> keys) {
        return idsOf(keys).stream()
            .flatMap(workId -> subtasks.findByWorkIdOrderBySeqAsc(workId).stream())
            .filter(row -> Objects.equals(row.userId(), userId) && Objects.equals(row.conversationId(), conversationId))
            .map(row -> new ResultOrigin(row.originExecutionId(), row.questionMessageId(), row.status() == SubtaskStatus.SUCCEEDED))
            .toList();
    }


    @Override
    public List<Long> conversationsWithUndelivered() {
        return subtasks.findFinishedWithUndeliveredRuns(clock.instant().minus(HORIZON)).stream()
            .filter(first -> first.workStoppedAt() == null)
            .map(DelegatedSubtask::conversationId)
            .distinct()
            .toList();
    }


    @Override
    public Long workIdOf(String key) {
        List<Long> ids = idsOf(List.of(key));
        return ids.isEmpty() ? null : ids.getFirst();
    }


    /** 전하지 않은 일마다 트랜잭션 하나에서 전했다고 적고 실행 없는 실패 묶음을 남긴다. 다른 쪽이 먼저 전했으면 남기지 않는다. */
    @Override
    public void abandon(Long conversationId, String errorCode) {
        for (Long workId : subtasks.findUndeliveredWorkIds(conversationId)) {
            transactions.executeWithoutResult(status -> {
                Instant now = clock.instant();
                if (claim(workId, now, null)) {
                    log.info("자동 turn 을 열 수 없어 일의 결과를 실패 묶음으로 남긴다 workId={} code={}", workId, errorCode);
                    deliveries.openFailed(
                        conversationId, List.of(new DeliveryItemRef(SOURCE, String.valueOf(workId))), workId, errorCode, now);
                }
            });
        }
    }


    /**
     * 결과 답이 없는 일(그만뒀거나 끝남도 실패도 없다)의 하위 작업 실행 줄에 전했다고만 적는다. 자동 turn 을 열지 않는다.
     *
     * @return 바꾼 줄 수
     */
    @Transactional
    public int closeWithoutAnswer(Long workId) {
        return subtaskExecutions.markWorkDelivered(workId, clock.instant());
    }


    /**
     * 맡긴 답이 도구 응답으로 일의 결과를 받아 간다. 전했다고 적고, 하위 작업 실행이 남긴 기억 카드가 그 답에 붙게 받은 실행을 적는다. 이미 전한 일이면 같은 답이
     * 받아 갔을 때(같은 호출을 다시 보냈을 때)만 참이다.
     */
    @Transactional
    public boolean receiveInAnswer(Long workId, Long receiverId) {
        if (!claim(workId, clock.instant(), receiverId)) {
            return subtasks.existsByIdAndStartFailureReceiverId(workId, receiverId)
                || subtaskExecutions.countWorkReceivedBy(workId, receiverId) > 0;
        }
        subtaskExecutions.recordWorkReceiver(workId, receiverId);
        return true;
    }


    /** 결과 답을 쓸 일인가. 그만두지 않았고 끝났거나 실패한 줄이 있다({@link SubtaskStatus#answerable}). */
    static boolean answers(List<DelegatedSubtask> rows) {
        return !rows.isEmpty() && rows.getFirst().workStoppedAt() == null
            && !"LOGIN_EXPIRED".equals(rows.getFirst().workFinishReason())
            && (rows.getFirst().startFailurePending() || rows.stream().anyMatch(row -> SubtaskStatus.answerable(row.status(), row.currentExecutionId())));
    }


    /** 줄마다 이름, 맡은 에이전트, 상태와 결과(끝남) 또는 못 한 까닭을 적는다. 결과는 다른 에이전트가 쓴 글이라 늘 감싼다. */
    private AutoTurnResult resultOf(Long workId, List<DelegatedSubtask> rows) {
        int maxChars = properties.current().stepInputMaxChars();
        Map<Long, Agent> owners = agents.byIds(rows.stream().map(DelegatedSubtask::agentId).distinct().toList());
        InstructionSet set = instructions.current();
        String purchase = notPressedNote(rows.stream().anyMatch(row -> PurchaseScope.orders(row.purchaseScope()))) + PURCHASE_NOT_GRANTED_NOTE;
        StringBuilder input = new StringBuilder(
            set.part(InstructionCatalog.WORK_RESULT, "header", Map.of("stopped", stoppedNote(set), "purchase", purchase)));
        if (rows.stream().anyMatch(row -> row.status() == SubtaskStatus.FAILED)) {
            boolean siteBlocked = rows.stream().anyMatch(row -> row.status() == SubtaskStatus.FAILED && views.siteBlocked(row));
            List<DelegatedSubtask> failed = rows.stream().filter(row -> row.status() == SubtaskStatus.FAILED).toList();
            long closed = failed.stream().filter(row -> views.endedPayment(row).isPresent()).count();
            boolean purchaseBlocked = failed.stream().anyMatch(views::purchaseBlocked);
            String notes = (siteBlocked ? " " + set.part(InstructionCatalog.WORK_RESULT, "site-blocked") : "") + (closed > 0 ? CLOSED_PAYMENT_NOTE : "")
                + (purchaseBlocked ? BLOCKED_PURCHASE_NOTE : "");
            input.append(closed == failed.size() ? notes : " " + set.part(InstructionCatalog.WORK_RESULT, "failed",
                Map.of("approval", APPROVAL_NOT_RETRIED_NOTE, "notes", notes, "count", String.valueOf(properties.current().maxRedelegations()))));
        }
        if (rows.stream().anyMatch(row -> row.purchaseScope() != null)) {
            input.append(PURCHASE_RESULT_NOTE);
        }
        views.remainingPaymentNote(rows).ifPresent(note -> input.append(' ').append(note));
        for (DelegatedSubtask row : rows) {
            Agent agent = owners.get(row.agentId());
            input.append("\n\n## ").append(texts.name(row))
                .append("\n맡은 에이전트: ").append(agent == null ? "알 수 없음" : agent.name())
                .append("\n상태: ").append(statusText(row.status()));
            if (row.status() == SubtaskStatus.SUCCEEDED) {
                input.append('\n').append(ExternalData.wrap(WorkViews.clip(views.resultOf(row), maxChars)));
                views.reportFact(row).ifPresent(fact -> input.append("\n보고: ").append(fact));
                // 결과 글은 화면에 남은 결제 전 주문서만 볼 수 있고, 앞에서 확인한 결제를 빠뜨릴 수 있다. 결제의 사실은 서버가 따로 준다
                views.paymentFacts(row).ifPresent(fact -> input.append("\n결제: ").append(fact));
            } else if (row.status() == SubtaskStatus.FAILED) {
                views.failureOf(row, maxChars).ifPresent(cause -> input.append("\n못 한 까닭: ").append(cause));
            }
            views.comparisonFacts(row).ifPresent(fact -> input.append("\n후보 카드: ").append(fact));
        }
        return new AutoTurnResult(String.valueOf(workId), null, input.toString(), null, false, null, rows.getFirst().promoted(),
            rows.stream().anyMatch(row -> fromUnattendedWork(row)),
            rows.stream().anyMatch(row -> viewOnly(row)),
            rows.stream().allMatch(DelegatedSubtask::evaluation), followedOf(rows),
            AcceptedAccount.of(rows.getFirst().quotaScope(), rows.getFirst().modelCategory()));
    }


    /**
     * 결과 답이 AI 계정을 따를 실행이다. 일을 맡긴 답이고, 사람이 스킬로 바로 맡긴 일은 맡긴 답이 없어 그 하위 작업이 돈 실행이다. 받을 때 정한 계정을 줄에 적은
     * 일은 그 계정을 먼저 본다.
     */
    private static Long followedOf(List<DelegatedSubtask> rows) {
        Long delegatedBy = DelegatedSubtask.categoryExecutionIdOf(rows);
        return delegatedBy != null ? delegatedBy : rows.getFirst().currentExecutionId();
    }


    /** 결과를 만든 실행의 값이다. 시작하지 못해 실행이 없는 줄은 맡긴 쪽의 값이다. 다시 하려다 시작하지 못한 줄은 옛 실행이 남아 있어 고친 쪽도 본다. */
    private boolean fromUnattendedWork(DelegatedSubtask row) {
        if (row.unattendedEdit() || row.currentExecutionId() == null) {
            return row.startedFromUnattendedWork(origins::fromUnattendedWork);
        }
        return origins.fromUnattendedWork(row.currentExecutionId());
    }


    /** 결과를 만든 실행이 바깥 서비스를 보기만 했는가. 고친 실행의 값은 {@code viewOnlyEdit} 로 따로 본다. */
    private boolean viewOnly(DelegatedSubtask row) {
        return row.viewOnlyEdit() || row.currentExecutionId() == null ? row.viewOnly(origins::viewOnly) : origins.viewOnly(row.currentExecutionId());
    }


    private static String statusText(SubtaskStatus status) {
        return switch (status) {
            case SUCCEEDED -> "끝남";
            case FAILED -> "실패";
            case SKIPPED -> "앞 작업이 실패해 하지 않음";
            case LOGIN_EXPIRED -> "로그인 시간이 지남";
            case STOPPED -> "그만둠";
            default -> "끝나지 않음";
        };
    }


    private static List<Long> idsOf(List<String> keys) {
        List<Long> ids = new ArrayList<>();
        for (String key : keys) {
            try {
                ids.add(Long.valueOf(key));
            } catch (NumberFormatException ex) {
                log.warn("일 번호로 읽지 못하는 결과 이름을 뺀다 key={}", key);
            }
        }
        return ids;
    }
}
