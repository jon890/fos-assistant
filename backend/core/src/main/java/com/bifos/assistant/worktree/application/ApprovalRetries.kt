package com.bifos.assistant.worktree.application

import com.bifos.assistant.chat.conversation.application.ConversationAccess
import com.bifos.assistant.chat.conversation.application.ConversationEntry
import com.bifos.assistant.chat.conversation.domain.Conversation
import com.bifos.assistant.chat.conversation.domain.type.MessageRole
import com.bifos.assistant.chat.conversation.domain.type.TextSource
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository
import com.bifos.assistant.chat.nextturn.application.PendingMessageService
import com.bifos.assistant.chat.nextturn.application.dto.PendingAppend
import com.bifos.assistant.connector.action.application.ApprovalAcknowledgeSteps
import com.bifos.assistant.connector.action.application.dto.ConnectorActionView
import com.bifos.assistant.connector.action.domain.ConnectorAction
import com.bifos.assistant.connector.approval.application.ConnectorActionService
import com.bifos.assistant.shared.auth.CurrentUser
import com.bifos.assistant.shared.contract.agent.WorkTreeItem
import com.bifos.assistant.shared.contract.agent.WorkTreeKindView
import com.bifos.assistant.shared.contract.agent.WorkTreeStepKindView
import com.bifos.assistant.shared.contract.agent.WorkTreeView
import com.bifos.assistant.shared.contract.common.AgentLabelView
import com.bifos.assistant.shared.error.ApiException
import com.bifos.assistant.shared.error.ErrorCode
import com.bifos.assistant.worktree.application.dto.ApprovalRetryResult
import com.bifos.assistant.worktree.application.dto.ApprovalRetryTarget
import java.util.Optional
import java.util.UUID
import kotlin.math.abs
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.core.JacksonException
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import tools.jackson.databind.node.StringNode

/**
 * 실행하지 못한 승인의 「다시 시도」 다(docs/features/admin/eval-screen-actions/design.md 의 「다시 시도」, DECISION11, DECISION13). 대화 카드와 보드
 * 카드의 단추, 평가 문항의 `approval-retry` 가 이 동작 하나를 쓴다.
 *
 * 1. 대화가 요청자의 쓸 수 있는 대화인지 본다
 * 2. 한 트랜잭션에서 승인 줄을 잠근 뒤 작업 트리에서 그 줄과 `retry` 를 찾는다. 대화 줄을 잠그고 글과 답장 대상을 대기 줄에 더한 뒤 승인 줄을 확인한다
 * 3. 커밋한 뒤 화면 알림과 다음 turn 열기, 승인 줄의 닫힘 신호를 낸다
 *
 * `@Transactional` 을 붙이지 않는다. 붙이면 커밋 뒤 단계가 커밋 전에 돌아, 되돌린 글을 연 turn 이 찾는다.
 */
@Service
class ApprovalRetries(
    private val access: ConversationAccess,
    private val entry: ConversationEntry,
    private val acknowledgements: ApprovalAcknowledgeSteps,
    private val workTree: WorkTreeService,
    private val approvals: ConnectorActionService,
    private val messages: ChatMessageRepository,
    private val pending: PendingMessageService,
    private val json: ObjectMapper,
    transactionManager: PlatformTransactionManager,
) {
    private val log = LoggerFactory.getLogger(ApprovalRetries::class.java)
    private val transactions = TransactionTemplate(transactionManager)

    /**
     * 그 승인 줄을 다시 시도한다.
     *
     * @param conversationId 글을 보낼 대화의 공개 번호. 대화 카드면 그 대화, 보드 카드면 기본 대화다
     * @throws ApiException 대화가 없거나 남의 것이면 `CONVERSATION_NOT_FOUND`, 읽기 전용이면 `VALIDATION_FAILED`, 없는 줄과 남의 줄은
     * `CONNECTOR_ACTION_NOT_FOUND`, 다시 시도할 수 없으면 `CONNECTOR_ACTION_NOT_RETRYABLE`, 대기 줄이 가득 차면 `PENDING_QUEUE_FULL`
     */
    fun retry(user: CurrentUser, actionId: UUID, conversationId: UUID): ApprovalRetryResult =
        retry(user, actionId, conversationId, evaluation = false)

    /** 품질 평가가 「다시 시도」 를 누른 것과 같다. 넣은 글을 평가로 표시해 이어지는 실행을 하루 한도에서 뺀다. */
    fun retryInEvaluation(user: CurrentUser, actionId: UUID, conversationId: UUID): ApprovalRetryResult =
        retry(user, actionId, conversationId, evaluation = true)

    private fun retry(user: CurrentUser, actionId: UUID, conversationId: UUID, evaluation: Boolean): ApprovalRetryResult {
        val conversation = access.requireOwn(user, conversationId)
        entry.requireWritable(user, conversation.id())
        val committed = checkNotNull(transactions.execute {
            // 승인 줄을 먼저 잠근 뒤 작업 트리를 읽는다. 두 번 누른 요청은 앞 요청이 커밋한 확인을 보고 거절된다.
            val locked = acknowledgements.lock(user, actionId)
            val target = ApprovalRetryText.find(workTree.of(user), actionId)
                .filter { it.retry }
                .orElseThrow { ApiException(ErrorCode.CONNECTOR_ACTION_NOT_RETRYABLE, "this connector action cannot be retried now") }
            val shown = approvals.listForConversation(user, conversation.id()).firstOrNull { it.actionId == actionId }
            val text = ApprovalRetryText.text(target, shown, json)
            // 대화 줄은 승인 줄 다음에 잠근다. 잠그는 SQL 이 지운 대화를 걸러, 그 사이 대화 지우기가 커밋됐으면 글도 확인도 남기지 않는다.
            // 작업 트리를 읽으며 대화를 이미 읽어 두었으므로 번호로만 잠그는 조회는 지우기 전 객체를 돌려줄 수 있다.
            access.requireOwnActiveForUpdate(user, conversation.id())
            // 글에는 모델이 쓴 인자 값이 들어간다. 사용자가 직접 쓴 글로 세지 않게 단추가 넣은 글로 표시하고, 그 승인을 띄운 실행을 함께 남긴다
            val appended = pending.append(
                user, conversation.id(), text, replyOf(target, conversation), TextSource.BUTTON,
                locked.originExecutionId(), evaluation,
            )
            Committed(appended, acknowledgements.acknowledge(locked))
        })
        try {
            pending.afterAppend(committed.appended)
        } catch (ex: RuntimeException) {
            // 글은 대기 줄에 남아 다음 turn 이 가져간다. 오류로 올리면 다시 눌러 같은 글이 두 번 간다.
            log.warn("다시 시도 글을 넣은 뒤 보내기를 시작하지 못했다 conversationId={} kind={}", conversation.id(), ex.javaClass.simpleName)
        }
        return ApprovalRetryResult(committed.appended.added().id(), acknowledgements.published(committed.acknowledged))
    }

    /** 그 작업의 대화 자리가 이 대화의 답이면 그 답 메시지 번호다. 아니면 답장 없이 보낸다. */
    private fun replyOf(target: ApprovalRetryTarget, conversation: Conversation): Long? {
        val place = target.item.chat ?: return null
        val executionId = place.executionId ?: return null
        if (conversation.publicId() != place.conversationId) {
            return null
        }
        return messages.findFirstByConversationIdAndExecutionIdAndRoleOrderByIdDesc(conversation.id(), executionId, MessageRole.ASSISTANT)
            .map { it.id() }
            .orElse(null)
    }

    private class Committed(val appended: PendingAppend, val acknowledged: ConnectorAction)
}

/**
 * 「다시 시도」 의 대상 찾기와 사람 글이다. 웹이 만들던 것을 그대로 옮겼다(docs/features/agent/work-tree/design.md 의 「실행하지 못한 승인」,
 * docs/features/admin/eval-screen-actions/design.md 의 「다시 시도」 3번, DECISION13). 사람에게 보이는 글이 웹과 같아야 한다.
 *
 * - 승인 작업: `실행하지 못한 "<승인 제목>"(<대상>)을 다시 해 줘`
 * - 맡긴 일이 열려 있다: `"<일 이름>" 의 "<하위 작업 이름>" 을 다시 해 줘. "<승인 제목>" 을 실행하지 못했어`
 * - 맡긴 일이 끝났다: `<맡은 에이전트 이름>에게 "<하위 작업 이름>" 을 다시 맡겨 줘. "<승인 제목>" 을 실행하지 못했어`
 *
 * 가려진 글로 막혔으면 끝에 「가려지는 내용 없이」 를 붙인다. 같은 인자로 다시 부르면 같은 자리에서 막히기 때문이다.
 *
 * Kotlin 에는 패키지 안에서만 보이는 선언이 없다. `internal` 은 바이트코드에서 public 이라 rule-70 이 거절하므로 쓰는 파일에 private 으로 둔다.
 */
private object ApprovalRetryText {
    /** 위에 바로 보일 수 있는 값의 최대 글자 수다. 웹의 `CORE_LENGTH` 와 같다. */
    private const val CORE_LENGTH = 80

    /** 지운 에이전트의 이름이다. 웹의 `agentLabel(null)` 과 같다. */
    private const val DELETED_AGENT = "지운 에이전트"
    private val APPROVAL_KEY = Regex("approvals?:(.+)")

    /** JavaScript 가 객체의 키를 먼저 두는 배열 번호 모양이다. */
    private val INDEX_KEY = Regex("0|[1-9][0-9]{0,9}")
    private const val MAX_INDEX = 4_294_967_294L

    /** 실행하지 못한 승인 한 줄이 든 대기나 진행 중 작업을 찾는다. 승인 묶음과 맡긴 일은 단계로, 승인 한 건은 열쇠로 찾는다. */
    @JvmStatic
    fun find(view: WorkTreeView, actionId: UUID): Optional<ApprovalRetryTarget> {
        for (item in view.waiting + view.running) {
            val step = item.steps.firstOrNull { it.actionId == actionId && it.refusal != null }
            if (step != null) {
                return Optional.of(ApprovalRetryTarget(item, step, actionId, step.refusal, step.retry == true))
            }
            val key = APPROVAL_KEY.matchEntire(item.key)?.groupValues?.get(1)
            if (item.kind == WorkTreeKindView.APPROVAL && key == actionId.toString() && item.now.refusal != null) {
                return Optional.of(ApprovalRetryTarget(item, null, actionId, item.now.refusal, item.now.retry == true))
            }
        }
        return Optional.empty()
    }

    /**
     * 다시 시도 글이다.
     *
     * @param action 이 대화의 승인 목록에서 찾은 그 줄. 다른 대화의 줄이면 null 이고 작업 트리의 이름만 쓴다
     */
    @JvmStatic
    fun text(target: ApprovalRetryTarget, action: ConnectorActionView?, json: ObjectMapper): String {
        val title = action?.let { displayTitle(it.title, it.toolName) }
        val item = target.item
        val step = target.step
        val suffix = if (target.refusal == ConnectorAction.HIDDEN_ARGS) " 가려지는 내용 없이" else ""
        if (item.kind == WorkTreeKindView.TASK) {
            // 맡긴 일 하나는 하위 작업이 하나라 그 일 이름이 하위 작업 이름이다. 승인 단계면 단계 이름이 승인 제목이다.
            val subtask = if (step?.kind == WorkTreeStepKindView.SUBTASK) step.title else itemTitle(item)
            val approval = title ?: step?.takeIf { it.kind == WorkTreeStepKindView.APPROVAL }?.title
            val failed = quoted(approval, "승인") + " 을 실행하지 못했어"
            if (item.ended == true) {
                return agentName(step?.agent ?: item.agent) + "에게 " + quoted(subtask, "그 일") + " 을 다시 맡겨 줘. " + failed + suffix
            }
            return quoted(itemTitle(item), "그 일") + " 의 " + quoted(subtask, "그 일") + " 을 다시 해 줘. " + failed + suffix
        }
        val name = title ?: item.now.label ?: item.title
        val what = (action?.let { argTarget(it.argsJson, json) } ?: step?.title)?.strip()
        val where = if (what.isNullOrEmpty()) "" else "($what)"
        return "실행하지 못한 " + quoted(name, "승인") + where + "을 다시 해 줘" + suffix
    }

    /** 카드에 보일 도구 이름이다. 웹의 `actionDisplayTitle` 과 같다. */
    @JvmStatic
    fun displayTitle(title: String?, toolName: String?): String {
        val declared = title?.strip()
        if (!declared.isNullOrEmpty() && declared != ConnectorActionView.UNNAMED_TITLE) {
            return declared
        }
        return toolName?.strip().orEmpty().ifEmpty { ConnectorActionView.UNNAMED_TITLE }
    }

    /**
     * 승인 카드 위쪽에 보이는 첫 인자의 값이다. 웹의 `approvalArgs` 의 `core` 규칙과 같다. 비지 않은 값 가운데 앞에서 둘까지 한 줄로 짧게 읽히는 값이
     * 위에 보이고, 그런 값이 없으면 모든 값이 위에 보인다. 인자가 객체가 아니거나 값이 없으면 null 이다.
     */
    @JvmStatic
    fun argTarget(argsJson: String?, json: ObjectMapper): String? {
        if (argsJson == null) {
            return null
        }
        val parsed: JsonNode? = try {
            json.readTree(argsJson)
        } catch (_: JacksonException) {
            null
        }
        if (parsed == null || !parsed.isObject) {
            return null
        }
        val values = entries(parsed).map { it.value }.filterNot(::empty)
        // 위에 보이는 줄은 앞에서 둘까지이고 그 첫 줄이 대상이므로, 첫 짧은 값이 대상이다.
        // 짧은 값이 하나도 없으면 모든 줄이 위에 보이므로 첫 줄이다.
        return (values.firstOrNull(::shortValue) ?: values.firstOrNull())?.let(::readable)
    }

    private fun itemTitle(item: WorkTreeItem): String =
        item.title?.strip().orEmpty().ifEmpty { agentName(item.agent) + "에게 맡긴 일" }

    private fun agentName(label: AgentLabelView?): String = label?.name ?: DELETED_AGENT

    private fun quoted(text: String?, fallback: String): String = "\"" + text?.strip().orEmpty().ifEmpty { fallback } + "\""

    /** Java 의 `strip()` 과 같다. Kotlin 의 `trim()` 은 줄바꿈 없는 공백(U+00A0)도 지워 글이 달라진다. */
    private fun String.strip(): String = trim { Character.isWhitespace(it) }

    /** JavaScript 의 `Object.entries` 순서다. 배열 번호 모양의 키가 작은 수부터 먼저 오고, 그 밖의 키는 넣은 순서다. */
    private fun entries(node: JsonNode): List<Map.Entry<String, JsonNode>> {
        val (indexes, others) = node.properties().partition { INDEX_KEY.matches(it.key) && it.key.toLong() <= MAX_INDEX }
        return indexes.sortedBy { it.key.toLong() } + others
    }

    private fun empty(value: JsonNode): Boolean =
        value.isNull || value.isString && value.asString().isEmpty() || value.isContainer && value.isEmpty

    private fun shortValue(value: JsonNode): Boolean =
        value.isNumber || value.isBoolean ||
            value.isString && value.asString().let { '\n' !in it && '\r' !in it && it.length <= CORE_LENGTH }

    /** 웹의 `readableValue` 다. 글은 그대로, 숫자와 불린은 글로, 객체와 배열은 2칸 들여쓴 JSON 이다. */
    private fun readable(value: JsonNode): String = when {
        value.isString -> value.asString()
        value.isContainer -> buildString { stringify(value, "", this) }
        else -> scalar(value)
    }

    private fun scalar(value: JsonNode): String = when {
        value.isNumber -> number(value.doubleValue())
        value.isString -> StringNode.valueOf(value.asString()).toString()
        value.isBoolean -> value.asBoolean().toString()
        else -> "null"
    }

    /**
     * 브라우저의 숫자 글과 같게 쓴다. 웹은 JSON 숫자를 double 로 읽으므로 큰 정수도 double 로 바꾼 값이고, 절댓값이 `1e21` 이상이거나
     * `1e-6` 미만이면 `1e+21`, `1.5e-7` 처럼 지수로 쓴다.
     * double 범위 끝의 값은 다를 수 있다. 가장 작은 양수는 브라우저가 `5e-324`, 여기는 `4.9e-324` 이고, double 을 넘는 값은 브라우저가
     * `Infinity`, 여기는 `null` 이다. 승인 인자에 그런 값이 오지 않아 맞추지 않는다.
     */
    private fun number(number: Double): String {
        if (!number.isFinite()) {
            return "null"
        }
        if (number == 0.0) {
            return "0"
        }
        val decimal = number.toBigDecimal().stripTrailingZeros()
        if (abs(number) >= 1e-6 && abs(number) < 1e21) {
            return if (decimal.scale() <= 0) decimal.toBigInteger().toString() else decimal.toPlainString()
        }
        val digits = decimal.unscaledValue().abs().toString()
        val exponent = decimal.precision() - decimal.scale() - 1
        val mantissa = if (digits.length == 1) digits else "${digits[0]}.${digits.substring(1)}"
        return (if (number < 0) "-" else "") + mantissa + "e" + (if (exponent >= 0) "+" else "-") + abs(exponent)
    }

    /** `JSON.stringify(value, null, 2)` 와 같은 모양으로 쓴다. */
    private fun stringify(value: JsonNode, indent: String, out: StringBuilder) {
        if (!value.isContainer) {
            out.append(scalar(value))
            return
        }
        val items: List<Pair<String?, JsonNode>> =
            if (value.isArray) value.values().map { null to it } else entries(value).map { it.key to it.value }
        val (open, close) = if (value.isArray) "[" to "]" else "{" to "}"
        if (items.isEmpty()) {
            out.append(open).append(close)
            return
        }
        val inner = "$indent  "
        out.append(open)
        items.forEachIndexed { index, (key, element) ->
            out.append(if (index == 0) "\n" else ",\n").append(inner)
            if (key != null) {
                out.append(StringNode.valueOf(key)).append(": ")
            }
            stringify(element, inner, out)
        }
        out.append("\n").append(indent).append(close)
    }
}
