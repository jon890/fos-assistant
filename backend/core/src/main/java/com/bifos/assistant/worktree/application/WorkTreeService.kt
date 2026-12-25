package com.bifos.assistant.worktree.application

import com.bifos.assistant.agent.application.dto.AgentLabel
import com.bifos.assistant.chat.conversation.application.ConversationFacts
import com.bifos.assistant.chat.conversation.application.dto.ConversationFact
import com.bifos.assistant.chat.conversation.domain.type.ConversationPurpose
import com.bifos.assistant.chat.reply.application.OpenAsks
import com.bifos.assistant.chat.reply.application.dto.OpenAsk
import com.bifos.assistant.chat.room.application.RoomConversations
import com.bifos.assistant.connector.action.domain.ApprovalGroupKey
import com.bifos.assistant.connector.action.domain.ConnectorAction
import com.bifos.assistant.connector.action.domain.type.ActionStatus
import com.bifos.assistant.connector.approval.application.WaitingApprovals
import com.bifos.assistant.connector.approval.application.dto.WaitingApproval
import com.bifos.assistant.connector.handoff.application.FinishedTaskCards
import com.bifos.assistant.connector.handoff.application.dto.FinishedTaskCard
import com.bifos.assistant.connector.handoff.application.dto.SubtaskLineState
import com.bifos.assistant.connector.handoff.application.dto.TaskCardProgress
import com.bifos.assistant.connector.handoff.application.dto.TaskCardRow
import com.bifos.assistant.connector.handoff.application.dto.TaskCardState
import com.bifos.assistant.connector.handoff.application.dto.TaskCardView
import com.bifos.assistant.connector.handoff.application.dto.WorkAskView
import com.bifos.assistant.followup.application.FollowUpService
import com.bifos.assistant.followup.application.dto.FollowUpSnapshot
import com.bifos.assistant.followup.domain.type.FollowUpStatus
import com.bifos.assistant.orchestration.subtask.application.dto.AskState
import com.bifos.assistant.shared.auth.CurrentUser
import com.bifos.assistant.shared.contract.agent.WorkTreeColumnView
import com.bifos.assistant.shared.contract.agent.WorkTreeItem
import com.bifos.assistant.shared.contract.agent.WorkTreeKindView
import com.bifos.assistant.shared.contract.agent.WorkTreeNow
import com.bifos.assistant.shared.contract.agent.WorkTreeStep
import com.bifos.assistant.shared.contract.agent.WorkTreeStepKindView
import com.bifos.assistant.shared.contract.agent.WorkTreeView
import com.bifos.assistant.shared.contract.agent.WorkTreeWaitView
import com.bifos.assistant.shared.contract.chat.BrowserWaitReasonView
import com.bifos.assistant.shared.contract.chat.BrowserWaitView
import com.bifos.assistant.shared.contract.chat.ChatPlace
import com.bifos.assistant.shared.contract.chat.TaskCardProgressView
import com.bifos.assistant.shared.contract.common.AgentLabelView
import com.bifos.assistant.shared.contract.common.ConnectorToolNameView
import com.bifos.assistant.usage.execution.application.ExecutionAgentQuery
import com.bifos.assistant.worktree.application.port.ResumableStops
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.UUID
import kotlin.jvm.optionals.getOrNull
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.ObjectProvider
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionTemplate

/**
 * 한 사용자의 대기와 진행 중 작업을 지금 기록(맡긴 일 카드, 기다리는 승인 줄과 넘기기, 열린 할 일, 기본 대화의 답하지 않은 선택 카드)에서 만든다. 저장하지 않고 읽기만
 * 한다(docs/features/agent/work-tree/design.md, 스펙 DECISION2, DECISION8). 완료 열은 완료한 일(`finishedwork`)이 준다.
 *
 * 원본 하나가 실패하면 응답 전체가 실패한다. 일부만 보이면 기다리는 일이 조용히 빠진 것처럼 보이기 때문이다. 읽기 전용 트랜잭션 하나에서 읽되 원본마다 따로
 * 읽는다. 읽는 사이에 바뀐 것은 다음 읽기에 나온다.
 *
 * @param resumable 이어 하기 열쇠를 묻는 포트다. 구현(맡길 일 목록)이 이어 하기 흐름을 거쳐 대화 turn 의 빈들에 닿고, 이 서비스도 turn 의 작업 구역에서 쓰여
 * 생성 때 고리가 생긴다. 그래서 보드를 읽을 때 꺼낸다. 구현이 없는 검사 문맥에서는 비어 있고 열쇠는 모두 null 이다.
 */
@Service
class WorkTreeService(
    private val waitingApprovals: WaitingApprovals,
    private val taskCards: FinishedTaskCards,
    private val rooms: RoomConversations,
    private val conversations: ConversationFacts,
    private val executions: ExecutionAgentQuery,
    private val followUps: FollowUpService,
    private val openAsks: OpenAsks,
    private val resumable: ObjectProvider<ResumableStops>,
    private val transactionManager: PlatformTransactionManager,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(WorkTreeService::class.java)

    /** 요청자 본인의 대기와 진행 중 작업이다. */
    @Transactional(readOnly = true)
    fun of(user: CurrentUser): WorkTreeView = of(user, emptySet())

    /**
     * 요청자 본인의 대기와 진행 중 작업에서 그 실행이 묶인 맡긴 일 카드를 뺀 것이다. 비서의 결과 turn 이 전하는 일을 매 turn 구역에서 빼는 데 쓴다. 그 카드에 묶인 승인과
     * 넘기기는 카드와 함께 빠지고 따로 작업이 되지 않는다(work-tree 설계 「한 사실은 모델 입력의 한 곳에서만」).
     *
     * @param excludedExecutionIds 뺄 카드의 실행 번호. 비어 있으면 빼지 않는다
     */
    @Transactional(readOnly = true)
    fun of(user: CurrentUser, excludedExecutionIds: Set<Long>): WorkTreeView = assemble(user, excludedExecutionIds).view

    /**
     * 「할 일」 보드의 대기와 진행 중 작업이다. [of] 에 대기 항목마다 이어 하기 대표 멈춤 열쇠(`resumeKey`)를 더한다
     * (docs/features/agent/task-catalog/design.md 의 「보드 대기 카드의 이어 하기(PR7)」). 실행하지 못한 승인이 있는 항목과 할 일은 늘 null 이다. 열쇠를
     * 구하다 실패하면 모두 null 로 두고 보드는 그대로 돌려준다.
     *
     * 보드 조립만 읽기 트랜잭션에서 하고 포트는 그 밖에서 부른다. 포트 안의 읽기가 바깥 트랜잭션에 참여하면, 그 읽기가 실패할 때 바깥이 롤백 전용으로 남아 예외를
     * 잡아도 커밋에서 보드 응답이 깨진다.
     */
    fun board(user: CurrentUser): WorkTreeView {
        val read = TransactionTemplate(transactionManager).apply { isReadOnly = true }
        val (view, stops) = checkNotNull(read.execute { assemble(user, emptySet()) })
        val stopsByItem = view.waiting.filterNot(::refused)
            .mapNotNull { item -> stops[item.key]?.let { item.key to it } }
            .toMap()
        if (stopsByItem.isEmpty()) {
            return view
        }
        val now = clock.instant()
        val since = stopsByItem.values.mapNotNull { it.at }.minOrNull()?.minus(STOP_MARGIN) ?: now
        val started = System.nanoTime()
        val leads = try {
            val port = resumable.getIfAvailable() ?: return view
            port.leads(user, since, stopsByItem.mapValues { it.value.keys })
        } catch (ex: RuntimeException) {
            log.warn("work tree resume keys failed userId={} kind={}", user.id, ex.javaClass.simpleName)
            return view
        }
        log.info(
            "work tree resume keys userId={} items={} keys={} scanDays={} tookMs={}", user.id, stopsByItem.size, leads.size,
            Duration.between(since, now).toDays(), Duration.ofNanos(System.nanoTime() - started).toMillis(),
        )
        return WorkTreeView(view.waiting.map { item -> leads[item.key]?.let { withResumeKey(item, it) } ?: item }, view.running)
    }

    /** 실행하지 못한 승인(거절 사유)이 있는 항목이다. 그 카드는 「다시 시도」 와 「닫기」 만 둔다(스펙 DECISION54). */
    private fun refused(item: WorkTreeItem): Boolean = item.now?.refusal != null || item.steps.any { it.refusal != null }

    private fun withResumeKey(item: WorkTreeItem, resumeKey: String) = WorkTreeItem(
        item.key, item.kind, item.column, item.title, item.agent, item.changedAt, item.now, item.steps,
        item.chat, item.elsewhere, item.ended, item.files, resumeKey,
    )

    /** 만든 보드와 대기 항목마다의 멈춤이다. */
    private data class Assembled(val view: WorkTreeView, val stops: Map<String, WorkTreeItems.Stops>)

    private fun assemble(user: CurrentUser, excludedExecutionIds: Set<Long>): Assembled {
        val started = System.nanoTime()
        val now = clock.instant()
        val waiting = waitingApprovals.of(user.id)
        val room = rooms.find(user.id).getOrNull()
        val cards = taskCards.between(user, now, now, waiting.map { it.conversationId } + listOfNotNull(room?.id()))
        val open = followUps.openAndProposedOf(user.id).filter { it.status == FollowUpStatus.OPEN }
        val asks = room?.let { openAsks.since(it.id(), now.minus(ASK_WINDOW)) }.orEmpty()

        val executionIds = buildSet<Long?> {
            cards.mapTo(this) { it.anchorExecutionId }
            waiting.mapTo(this) { it.originExecutionId }
            open.mapTo(this) { it.proposedByExecutionId }
            asks.mapTo(this) { it.executionId }
        }.filterNotNull().toSet()
        val roots = executions.treeRootIdsOf(executionIds)
        val conversationIds = buildSet<Long?> {
            cards.mapTo(this) { it.conversationId }
            waiting.mapTo(this) { it.conversationId }
            open.mapTo(this) { it.conversationId }
            add(room?.id())
        }.filterNotNull().toSet()
        val facts = conversations.of(user.id, conversationIds)
        val cardRowIds = cards.filter(::open).flatMap { card -> card.rows.map { it.publicId } }
        val cardRows = waitingApprovals.rows(user.id, cardRowIds).associateBy { it.publicId }

        val items = WorkTreeItems(roots, executions.attendedRoots(roots.values.toSet()), facts, room?.let { facts[it.id()] }, cardRows)
        val built = items.build(cards, waiting, open, asks)
        val excluded = cards.filter { card -> card.executionIds.any { it in excludedExecutionIds } }.map { it.key }.toSet()
        val view = WorkTreeView(built.waiting.filterNot { it.key in excluded }, built.running.filterNot { it.key in excluded })
        log.info(
            "work tree built userId={} waiting={} running={} tookMs={}", user.id, view.waiting.size, view.running.size,
            Duration.ofNanos(System.nanoTime() - started).toMillis(),
        )
        return Assembled(view, items.stops)
    }

    /**
     * 보드에 오를 수 있는 카드인가. 단계 목록의 줄 제목을 이 카드들만 읽는다.
     *
     * enum 을 `when` 으로 나누면 컴파일러가 이 빈 안에 public 중첩 타입 `WhenMappings` 를 만들어 rule-15 가 거절하므로 집합으로 견준다.
     */
    private fun open(card: FinishedTaskCard): Boolean =
        card.state in OPEN_STATES || card.state in ENDED_STATES && card.pendingRefusal

    private companion object {
        /** 답의 선택 카드가 대기 작업으로 남는 시간이다. 화면에서 하루 동안 열려 누를 수 있는 카드와 같다(work-tree 설계 「답의 선택 카드」). */
        val ASK_WINDOW: Duration = Duration.ofHours(24)

        /** 이어 하기 열쇠를 모을 때 가장 이른 멈춤 시각보다 앞당기는 여유다. 브리핑 모으기의 기록 여유와 같다. */
        val STOP_MARGIN: Duration = Duration.ofDays(1)
        val OPEN_STATES = setOf(TaskCardState.NEEDS_ACTION, TaskCardState.RUNNING)
        val ENDED_STATES = setOf(TaskCardState.SUCCEEDED, TaskCardState.FAILED)
    }
}

/**
 * 원본 기록을 작업 보드의 대기와 진행 중 작업으로 바꾼다. 규칙은 docs/features/agent/work-tree/design.md 의 「작업이 되는 것과 열」, 「대기와 완료의 경계」,
 * 「지금 단계」, 「단계 목록」, 「바뀐 시각」 이 갖는다. 한 번의 응답을 만들 때마다 새로 만든다.
 *
 * - 사람이 있는 맡긴 일 카드에 묶인 승인과 넘기기는 그 카드에만 들고 따로 작업이 되지 않는다. 사람이 없는 카드(예약 작업이 맡긴 일)의 줄은 따로 작업이다.
 * - 승인은 완료한 일의 승인 묶음과 같은 열쇠([ApprovalGroupKey])로 묶어, 대기에서 완료로 옮겨 가도 같은 갈래에 든다.
 * - 지운 대화의 작업은 뺀다. 기본 대화 밖의 살아 있는 대화는 「대화에서 보기」 없이 `elsewhere` 다.
 *
 * Kotlin 에는 패키지 안에서만 보이는 선언이 없다. `internal` 은 바이트코드에서 public 이라 rule-70 이 거절하므로 쓰는 파일에 private 으로 둔다.
 *
 * @param roots 실행 번호마다 트리 루트 번호
 * @param attendedRoots 사람이 있는 루트 번호
 * @param conversations 대화 번호마다 종류와 지운 여부
 * @param room 기본 대화. 없으면 null
 * @param cardRows 맡긴 일 카드에 묶인 줄의 제목과 플러그인 이름. 공개 번호로 찾는다
 */
private class WorkTreeItems(
    private val roots: Map<Long, Long>,
    private val attendedRoots: Set<Long>,
    private val conversations: Map<Long, ConversationFact>,
    private val room: ConversationFact?,
    private val cardRows: Map<UUID, WaitingApproval>,
) {
    private val stopsByKey = mutableMapOf<String, Stops>()

    /** 대기 항목 열쇠마다 그 항목이 담는 멈춤 열쇠와 가장 이른 멈춤 시각이다. 보드의 이어 하기 열쇠를 묻는 데 쓴다. [build] 뒤에 읽는다. */
    val stops: Map<String, Stops> get() = stopsByKey

    /**
     * 대기 항목 하나가 담는 멈춤이다(docs/features/agent/task-catalog/design.md 의 「보드 대기 카드의 이어 하기(PR7)」 표).
     *
     * @param keys 멈춤 열쇠(action:, ask:, question:)
     * @param at 가장 이른 멈춤 시각. 모르면 null 이다
     */
    class Stops(val keys: Set<String>, val at: Instant?)

    fun build(
        cards: List<FinishedTaskCard>,
        waiting: List<WaitingApproval>,
        followUps: List<FollowUpSnapshot>,
        asks: List<OpenAsk>,
    ): WorkTreeView {
        val items = mutableListOf<WorkTreeItem>()
        val bound = mutableSetOf<UUID>()
        for (card in cards.filter(::attended)) {
            card.rows.mapTo(bound) { it.publicId }
            val column = columnOf(card)
            val conversation = conversationOf(card.conversationId)
            if (column != null && conversation != null && !conversation.deleted) {
                items += task(card, column, conversation)
            }
        }
        val groups = mutableMapOf<String, MutableList<WaitingApproval>>()
        for (row in waiting) {
            val conversation = conversationOf(row.conversationId)
            if (row.publicId in bound || conversation == null || conversation.deleted) {
                continue
            }
            if (!row.approval()) {
                items += handoff(row, conversation)
                continue
            }
            val key = ApprovalGroupKey.of(
                row.publicId, rootOf(row.originExecutionId) ?: row.originExecutionId, row.connectorId, row.toolName, row.risk,
                row.contentDraft, ApprovalGroupKey.unexecuted(row.status, row.errorCode) ?: ApprovalGroupKey.OPEN,
            )
            groups.getOrPut(key) { mutableListOf() } += row
        }
        groups.values.mapTo(items, ::approval)
        followUps.mapTo(items, ::followUp)
        asks.mapTo(items, ::ask)

        val (waitingItems, running) = items.partition { it.column == WorkTreeColumnView.WAITING }
        val (dueItems, stoppedItems) = waitingItems.partition { it.kind == WorkTreeKindView.FOLLOW_UP }
        val recent = compareBy<WorkTreeItem, Instant?>(nullsLast(reverseOrder())) { it.changedAt }.thenBy { it.key }
        // 대기 열은 사람이 답해야 멈춘 작업을 바뀐 시각 최근 것부터, 그 뒤 할 일을 기한 이른 것부터(기한 없는 것은 뒤) 둔다(work-tree 설계 DECISION12).
        val byDue = compareBy<WorkTreeItem, Instant?>(nullsLast(naturalOrder())) { it.now.dueAt }.then(recent)
        return WorkTreeView(stoppedItems.sortedWith(recent) + dueItems.sortedWith(byDue), running.sortedWith(recent))
    }

    // 대화나 실행이 없는 줄은 번호가 null 이다.
    private fun conversationOf(id: Long?): ConversationFact? = id?.let { conversations[it] }

    private fun rootOf(executionId: Long?): Long? = executionId?.let { roots[it] }

    /**
     * 카드의 열이다. 확인 필요는 대기, 진행 중은 진행 중이다. 끝남이나 실패인데 확인하지 않은 실행하지 못한 승인이 남았으면 사람 차례라 대기다. 그 밖은 작업이
     * 아니어서 null 이다.
     */
    private fun columnOf(card: FinishedTaskCard): WorkTreeColumnView? = when (card.state) {
        TaskCardState.NEEDS_ACTION -> WorkTreeColumnView.WAITING
        TaskCardState.RUNNING -> WorkTreeColumnView.RUNNING
        TaskCardState.SUCCEEDED, TaskCardState.FAILED -> if (card.pendingRefusal) WorkTreeColumnView.WAITING else null
        else -> null
    }

    /** 사람이 있는 카드인가. 완료한 일의 판정과 같다. 트리 루트가 사람이 있는 실행이고 점검 대화가 아니어야 한다. */
    private fun attended(card: FinishedTaskCard): Boolean {
        val root = rootOf(card.anchorExecutionId) ?: return false
        return root in attendedRoots && conversationOf(card.conversationId)?.check() != true
    }

    private fun task(card: FinishedTaskCard, column: WorkTreeColumnView, conversation: ConversationFact): WorkTreeItem {
        val view = card.view
        val ended = card.state == TaskCardState.SUCCEEDED || card.state == TaskCardState.FAILED
        val steps = if (view.workId != null) subtaskSteps(card) else rowSteps(card)
        val chat = if (conversation.liveRoom() && (view.answerExecutionId != null || view.anchorMessageId != null)) {
            ChatPlace(conversation.publicId, view.answerExecutionId, view.anchorMessageId.takeIf { view.answerExecutionId == null }, card.key)
        } else {
            null
        }
        val changedAt: Instant? = card.changedAt ?: view.startedAt
        if (column == WorkTreeColumnView.WAITING) {
            val keys = card.rows.map { ACTION + it.publicId } + card.executionIds.map { QUESTION + it }
            // 카드의 줄에는 만든 때가 없고 질문 시각도 없어 카드에서 가장 이른 시작 때를 쓴다(설계 PR7 1번)
            stopsByKey[card.key] = Stops(keys.toSet(), card.startedAt ?: changedAt)
        }
        return WorkTreeItem(
            card.key, WorkTreeKindView.TASK, column, view.title ?: view.workTitle, label(view.agent), changedAt,
            taskNow(card, column, ended), steps, chat, elsewhere(conversation), ended, emptyList(), null,
        )
    }

    /** 맡긴 일 카드의 지금 단계다. 대기면 무엇을 기다리는지, 진행 중이면 진행 한 줄이다. */
    private fun taskNow(card: FinishedTaskCard, column: WorkTreeColumnView, ended: Boolean): WorkTreeNow {
        val view = card.view
        val total = view.subtasks.size.takeIf { it > 1 }
        val done = total?.let { view.subtasks.count { line -> !line.state.open() || line.loginExpiredSubtaskId != null } }
        // 로그인 만료가 원인인 줄은 보드에서도 같은 원인을 보여 준다.
        val loginExpired = view.subtasks.firstNotNullOfOrNull { it.loginExpiredSubtaskId }
        fun waitingFor(wait: WorkTreeWaitView, label: String?, need: String? = null, refusal: String? = null, retry: Boolean = false) =
            WorkTreeNow(wait, need, label, null, done, total, null, refusal, retry, loginExpired)

        if (column == WorkTreeColumnView.RUNNING) {
            return WorkTreeNow(null, null, null, progress(view.progress), done, total, null, null, false, loginExpired)
        }
        if (ended) {
            val refused = card.rows.first { it.pendingRefusal() }
            return waitingFor(WorkTreeWaitView.APPROVAL, rowTitle(refused.publicId), refusal = refused.errorCode, retry = retryable(refused))
        }
        val waitingLine = view.subtasks.firstOrNull { it.state == SubtaskLineState.NEEDS_ACTION }?.name
        val handoff = card.rows.firstOrNull { it.need != null && it.handoffClosedAt == null }
        if (handoff != null) {
            return waitingFor(WorkTreeWaitView.HANDOFF, waitingLine ?: cardRows[handoff.publicId]?.pluginName, need = handoff.need.wire())
        }
        val approval = card.rows.firstOrNull {
            it.status == ActionStatus.PENDING || it.status == ActionStatus.UNKNOWN && it.acknowledgedAt == null
        }
        if (approval != null) {
            return waitingFor(WorkTreeWaitView.APPROVAL, waitingLine ?: rowTitle(approval.publicId))
        }
        return waitingFor(WorkTreeWaitView.ASK, waitingLine ?: firstOpenAsk(view)?.questions?.first()?.text)
    }

    /** 카드와 하위 작업 줄의 답하지 않은 질문 가운데 가장 먼저 올린 것이다. */
    private fun firstOpenAsk(view: TaskCardView): WorkAskView? = (view.asks + view.subtasks.flatMap { it.asks })
        .filter { it.state == AskState.OPEN && it.questions.isNotEmpty() }
        .minWithOrNull(compareBy<WorkAskView, Instant?>(nullsLast(naturalOrder())) { it.askedAt })

    /** 맡긴 일 카드의 단계다. 카드 안의 승인과 넘기기 줄을 시각 순으로 둔다. */
    private fun rowSteps(card: FinishedTaskCard): List<WorkTreeStep> {
        val running = card.state == TaskCardState.RUNNING
        return card.rows.map { row ->
            val status: ActionStatus? = row.status
            if (status == null) {
                WorkTreeStep(
                    WorkTreeStepKindView.HANDOFF, cardRows[row.publicId]?.pluginName, null,
                    if (row.handoffClosedAt == null) "OPEN" else "CLOSED", row.need?.wire(), null, row.publicId, null, false, null, false,
                )
            } else {
                // 확인한 줄은 실패로 두지 않는다. 큰 작업의 하위 작업 줄과 같은 규칙이다.
                approvalStep(rowTitle(row.publicId), status, row.publicId, row.errorCode.takeIf { row.pendingRefusal() }, retryable(row) && !running)
            }
        }
    }

    /**
     * 큰 작업의 단계다. 하위 작업 줄마다 이름, 맡은 에이전트, 상태, 마지막 보고 한 줄, 첫 질문이다. 그 줄의 확인하지 않은 실행하지 못한 승인은 그 줄에 실패로 든다. 그
     * 하위 작업이 아직 돌면 다시 시도가 없다(work-tree 설계 「맡긴 일 카드 안의 실행하지 못한 승인」).
     */
    private fun subtaskSteps(card: FinishedTaskCard): List<WorkTreeStep> = card.view.subtasks.map { line ->
        val refused = card.rows.firstOrNull { it.subtaskId == line.subtaskId && it.pendingRefusal() }
        val ask = line.asks.firstOrNull { it.questions.isNotEmpty() }
        WorkTreeStep(
            WorkTreeStepKindView.SUBTASK, line.name, line.report?.summary, line.state?.name, null, label(line.agent), refused?.publicId,
            refused?.errorCode, refused != null && retryable(refused) && !line.state.open(), ask?.questions?.first()?.text,
            ask?.state == AskState.ANSWERED,
        )
    }

    private fun approvalStep(title: String?, status: ActionStatus, actionId: UUID, refusal: String?, retry: Boolean) =
        WorkTreeStep(WorkTreeStepKindView.APPROVAL, title, null, status.name, null, null, actionId, refusal, retry, null, false)

    /** 확인하지 않은 실행하지 못한 승인이고 정책이 막은 것이 아니다. 정책이 막은 것은 다시 시도하지 않는다(스펙 DECISION17). */
    private fun retryable(row: TaskCardRow): Boolean = row.pendingRefusal() && row.errorCode != ConnectorAction.POLICY_DENIED

    private fun rowTitle(publicId: UUID): String? = cardRows[publicId]?.title

    /**
     * 승인 묶음이다. 묶음 안에 대기 줄이 하나라도 있으면 대기, 모두 실행 중이면 진행 중이다. 열쇠는 혼자면 `approval:`, 둘 이상이면 가장 먼저 만든 줄의
     * `approvals:` 다.
     */
    private fun approval(group: List<WaitingApproval>): WorkTreeItem {
        val rows = group.sortedBy { it.rowId }
        val first = rows.first()
        val waiting = rows.any { it.openHandoff() || it.status in WAITING_STATUSES && !startingSave(it) }
        // 가장 이른 줄이 아니라 읽은 순서로 고른다.
        val handoff = group.firstOrNull { it.openHandoff() }
        val now = when {
            !waiting -> now(null, first.title)
            handoff != null -> now(WorkTreeWaitView.HANDOFF, handoff.pluginName, need = handoff.need.wire())
            else -> {
                val refusal = first.errorCode.takeIf { rows.all { row -> unexecuted(row) } }
                now(WorkTreeWaitView.APPROVAL, first.title, refusal = refusal, retry = retryable(refusal))
            }
        }
        val steps = if (rows.size < 2) emptyList() else rows.map { row ->
            val refusal = row.errorCode.takeIf { unexecuted(row) }
            approvalStep(row.label, row.status, row.publicId, refusal, retryable(refusal))
        }
        val key = (if (rows.size == 1) "approval:" else "approvals:") + first.publicId
        if (waiting) {
            stopsByKey[key] = Stops(rows.map { ACTION + it.publicId }.toSet(), rows.minOf(::stoppedAt))
        }
        val conversation = conversationOf(first.conversationId)
        return WorkTreeItem(
            key, WorkTreeKindView.APPROVAL, if (waiting) WorkTreeColumnView.WAITING else WorkTreeColumnView.RUNNING, first.title, null,
            rows.flatMap { listOfNotNull(it.createdAt, it.executedAt) }.maxOrNull(), now, steps,
            place(conversation, first.originExecutionId), elsewhere(conversation), false, emptyList(), null,
        )
    }

    private fun unexecuted(row: WaitingApproval): Boolean = ConnectorAction.unexecuted(row.status, row.errorCode)

    private fun retryable(refusal: String?): Boolean = refusal != null && refusal != ConnectorAction.POLICY_DENIED

    /** 큰 작업의 수와 진행 글이 없는 항목의 지금 단계다. */
    private fun now(
        wait: WorkTreeWaitView?,
        label: String?,
        need: String? = null,
        dueAt: Instant? = null,
        refusal: String? = null,
        retry: Boolean = false,
    ) = WorkTreeNow(wait, need, label, null, null, null, dueAt, refusal, retry, null)

    /** 시작 전의 원고 저장 줄이다. 승인 없이 시작하고 브라우저 차례만 기다리므로 사람이 답할 일이 아니다(ADR-20261203 / money-only-approval). */
    private fun startingSave(row: WaitingApproval): Boolean = row.contentDraft && row.status == ActionStatus.PENDING

    /** 승인과 넘기기 줄이 멈춘 때다. 만든 때와 넘기기를 연 때 가운데 이른 쪽이다. */
    private fun stoppedAt(row: WaitingApproval): Instant = row.handoffAt?.takeIf { it.isBefore(row.createdAt) } ?: row.createdAt

    /** 승인 상태가 없는 넘기기 줄이다. 로그인 카드도 이 줄이다. 제목은 플러그인 이름이고 단계는 `now.need` 가 갖는다. */
    private fun handoff(row: WaitingApproval, conversation: ConversationFact): WorkTreeItem {
        val key = "handoff:" + row.publicId
        stopsByKey[key] = Stops(setOf(ACTION + row.publicId), stoppedAt(row))
        return WorkTreeItem(
            key, WorkTreeKindView.HANDOFF, WorkTreeColumnView.WAITING, row.pluginName, null, row.handoffAt,
            now(WorkTreeWaitView.HANDOFF, row.pluginName, need = row.need.wire()), emptyList(),
            place(conversation, row.originExecutionId), elsewhere(conversation), false, emptyList(), null,
        )
    }

    private fun followUp(followUp: FollowUpSnapshot) = WorkTreeItem(
        "follow-up:" + followUp.publicId, WorkTreeKindView.FOLLOW_UP, WorkTreeColumnView.WAITING, followUp.title, null, followUp.updatedAt,
        now(WorkTreeWaitView.FOLLOW_UP, null, dueAt = followUp.dueAt), emptyList(),
        place(conversationOf(followUp.conversationId), followUp.proposedByExecutionId), false, false, emptyList(), null,
    )

    /** 기본 대화의 답 하나에 든 답하지 않은 선택 카드다. 제목은 첫 질문의 글이고, 단계는 질문마다 이름표와 글이다. */
    private fun ask(ask: OpenAsk): WorkTreeItem {
        val key = ASK + ask.messageId
        val title = if (ask.questions.isEmpty()) ask.place else ask.questions.first().text
        val steps = ask.questions.map {
            WorkTreeStep(WorkTreeStepKindView.QUESTION, it.header, it.text, null, null, null, null, null, false, null, false)
        }
        stopsByKey[key] = Stops(setOf(key), ask.createdAt)
        return WorkTreeItem(
            key, WorkTreeKindView.ASK, WorkTreeColumnView.WAITING, title, null, ask.createdAt, now(WorkTreeWaitView.ASK, title), steps,
            place(room, ask.executionId), false, false, emptyList(), null,
        )
    }

    /** 그 실행의 대화가 지우지 않은 기본 대화일 때만 그 답(트리 루트)으로 간다. 완료한 일과 같은 규칙이다. */
    private fun place(conversation: ConversationFact?, executionId: Long?): ChatPlace? {
        val root = rootOf(executionId)
        return if (conversation == null || !conversation.liveRoom() || root == null) null else ChatPlace(conversation.publicId, root, null, null)
    }

    /** 기본 대화가 아닌 살아 있는 대화인가. */
    private fun elsewhere(conversation: ConversationFact?): Boolean =
        conversation != null && !conversation.deleted && conversation.purpose != ConversationPurpose.ROOM

    /** 화면 이름표다. 지운 에이전트는 칸이 비어 있는 객체로 남고, 맡은 에이전트가 없으면 null 이다. */
    private fun label(agent: AgentLabel?): AgentLabelView? = agent?.let { AgentLabelView(it.code, it.name, it.icon, it.color) }

    /** 진행 글이다. 손글씨 카드의 진행을 계약 record 로 옮긴다. 없으면 null 이다. */
    private fun progress(source: TaskCardProgress?): TaskCardProgressView? = source?.let {
        TaskCardProgressView(
            it.text, it.toolName,
            it.connector?.let { tool -> ConnectorToolNameView(tool.service, tool.title, tool.connectorId) },
            it.browserWait?.let { wait -> BrowserWaitView(BrowserWaitReasonView.valueOf(wait.reason), wait.ahead, wait.conversationId) },
        )
    }

    private companion object {
        const val ACTION = "action:"
        const val ASK = "ask:"
        const val QUESTION = "question:"

        /** 사람이 답할 차례인 승인 상태다. 결과 모름과 실행하지 못한 줄은 입구가 확인하지 않은 줄만 준다. */
        val WAITING_STATUSES = setOf(ActionStatus.PENDING, ActionStatus.WAITING, ActionStatus.UNKNOWN, ActionStatus.REJECTED)
    }
}
