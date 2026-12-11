package com.bifos.assistant.worktree.application;

import com.bifos.assistant.connector.action.application.dto.ConnectorActionView;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.shared.contract.agent.WorkTreeItem;
import com.bifos.assistant.shared.contract.agent.WorkTreeKindView;
import com.bifos.assistant.shared.contract.agent.WorkTreeStep;
import com.bifos.assistant.shared.contract.agent.WorkTreeStepKindView;
import com.bifos.assistant.shared.contract.agent.WorkTreeView;
import com.bifos.assistant.shared.contract.common.AgentLabelView;
import com.bifos.assistant.worktree.application.dto.ApprovalRetryTarget;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.StringNode;

/**
 * 「다시 시도」 의 대상 찾기와 사람 글이다. 웹이 만들던 것을 그대로 옮겼다(docs/features/agent/work-tree/design.md 의 「실행하지 못한 승인」,
 * docs/features/admin/eval-screen-actions/design.md 의 「다시 시도」 3번, DECISION13). 사람에게 보이는 글이 웹과 같아야 한다.
 *
 * <ul>
 * <li>승인 작업: {@code 실행하지 못한 "<승인 제목>"(<대상>)을 다시 해 줘}
 * <li>맡긴 일이 열려 있다: {@code "<일 이름>" 의 "<하위 작업 이름>" 을 다시 해 줘. "<승인 제목>" 을 실행하지 못했어}
 * <li>맡긴 일이 끝났다: {@code <맡은 에이전트 이름>에게 "<하위 작업 이름>" 을 다시 맡겨 줘. "<승인 제목>" 을 실행하지 못했어}
 * </ul>
 *
 * <p>가려진 글로 막혔으면 끝에 「가려지는 내용 없이」 를 붙인다. 같은 인자로 다시 부르면 같은 자리에서 막히기 때문이다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class ApprovalRetryText {
    /** 위에 바로 보일 수 있는 값의 최대 글자 수다. 웹의 {@code CORE_LENGTH} 와 같다. */
    private static final int CORE_LENGTH = 80;
    /** 지운 에이전트의 이름이다. 웹의 {@code agentLabel(null)} 과 같다. */
    private static final String DELETED_AGENT = "지운 에이전트";
    private static final Pattern APPROVAL_KEY = Pattern.compile("^approvals?:(.+)$");
    /** JavaScript 가 객체의 키를 먼저 두는 배열 번호 모양이다. */
    private static final Pattern INDEX_KEY = Pattern.compile("^(0|[1-9][0-9]{0,9})$");
    private static final long MAX_INDEX = 4_294_967_294L;


    /** 실행하지 못한 승인 한 줄이 든 대기나 진행 중 작업을 찾는다. 승인 묶음과 맡긴 일은 단계로, 승인 한 건은 열쇠로 찾는다. */
    static Optional<ApprovalRetryTarget> find(WorkTreeView view, UUID actionId) {
        for (WorkTreeItem item : Stream.concat(view.waiting().stream(), view.running().stream()).toList()) {
            Optional<WorkTreeStep> step = item.steps().stream()
                .filter(row -> actionId.equals(row.actionId()) && row.refusal() != null)
                .findFirst();
            if (step.isPresent()) {
                return Optional.of(new ApprovalRetryTarget(item, step.get(), actionId, step.get().refusal(), Boolean.TRUE.equals(step.get().retry())));
            }
            Matcher key = APPROVAL_KEY.matcher(item.key());
            if (item.kind() == WorkTreeKindView.APPROVAL && key.matches() && key.group(1).equals(actionId.toString())
                && item.now().refusal() != null) {
                return Optional.of(new ApprovalRetryTarget(item, null, actionId, item.now().refusal(), Boolean.TRUE.equals(item.now().retry())));
            }
        }
        return Optional.empty();
    }


    /**
     * 다시 시도 글이다.
     *
     * @param action 이 대화의 승인 목록에서 찾은 그 줄. 다른 대화의 줄이면 null 이고 작업 트리의 이름만 쓴다
     */
    static String text(ApprovalRetryTarget target, ConnectorActionView action, ObjectMapper json) {
        String title = action == null ? null : displayTitle(action.title(), action.toolName());
        String object = action == null ? null : argTarget(action.argsJson(), json);
        WorkTreeItem item = target.item();
        WorkTreeStep step = target.step();
        String suffix = ConnectorAction.HIDDEN_ARGS.equals(target.refusal()) ? " 가려지는 내용 없이" : "";
        if (item.kind() == WorkTreeKindView.TASK) {
            // 맡긴 일 하나는 하위 작업이 하나라 그 일 이름이 하위 작업 이름이다. 승인 단계면 단계 이름이 승인 제목이다.
            String subtask = step != null && step.kind() == WorkTreeStepKindView.SUBTASK ? step.title() : itemTitle(item);
            String approval = title != null ? title : step != null && step.kind() == WorkTreeStepKindView.APPROVAL ? step.title() : null;
            String failed = quoted(approval, "승인") + " 을 실행하지 못했어";
            if (Boolean.TRUE.equals(item.ended())) {
                AgentLabelView agent = step != null && step.agent() != null ? step.agent() : item.agent();
                return agentName(agent) + "에게 " + quoted(subtask, "그 일") + " 을 다시 맡겨 줘. " + failed + suffix;
            }
            return quoted(itemTitle(item), "그 일") + " 의 " + quoted(subtask, "그 일") + " 을 다시 해 줘. " + failed + suffix;
        }
        String name = title != null ? title : item.now().label() != null ? item.now().label() : item.title();
        String what = object != null ? object : step != null ? step.title() : null;
        String where = what != null && !what.strip().isEmpty() ? "(" + what.strip() + ")" : "";
        return "실행하지 못한 " + quoted(name, "승인") + where + "을 다시 해 줘" + suffix;
    }


    /** 카드에 보일 도구 이름이다. 웹의 {@code actionDisplayTitle} 과 같다. */
    static String displayTitle(String title, String toolName) {
        String declared = title == null ? null : title.strip();
        if (declared != null && !declared.isEmpty() && !declared.equals(ConnectorActionView.UNNAMED_TITLE)) {
            return declared;
        }
        String tool = toolName == null ? "" : toolName.strip();
        return tool.isEmpty() ? ConnectorActionView.UNNAMED_TITLE : tool;
    }


    /**
     * 승인 카드 위쪽에 보이는 첫 인자의 값이다. 웹의 {@code approvalArgs} 의 {@code core} 규칙과 같다. 비지 않은 값 가운데 앞에서 둘까지 한 줄로 짧게 읽히는 값이
     * 위에 보이고, 그런 값이 없으면 모든 값이 위에 보인다. 인자가 객체가 아니거나 값이 없으면 null 이다.
     */
    static String argTarget(String argsJson, ObjectMapper json) {
        if (argsJson == null) {
            return null;
        }
        JsonNode parsed;
        try {
            parsed = json.readTree(argsJson);
        } catch (JacksonException ex) {
            return null;
        }
        if (parsed == null || !parsed.isObject()) {
            return null;
        }
        String first = null;
        for (Map.Entry<String, JsonNode> entry : entries(parsed)) {
            JsonNode value = entry.getValue();
            if (empty(value)) {
                continue;
            }
            if (shortValue(value)) {
                // 위에 보이는 줄은 앞에서 둘까지이고 그 첫 줄이 대상이므로, 첫 짧은 값이 대상이다.
                return readable(value);
            }
            if (first == null) {
                first = readable(value);
            }
        }
        // 짧은 값이 하나도 없으면 모든 줄이 위에 보이므로 첫 줄이다.
        return first;
    }


    private static String itemTitle(WorkTreeItem item) {
        String title = item.title() == null ? "" : item.title().strip();
        if (!title.isEmpty()) {
            return title;
        }
        return agentName(item.agent()) + "에게 맡긴 일";
    }


    private static String agentName(AgentLabelView label) {
        return label == null || label.name() == null ? DELETED_AGENT : label.name();
    }


    private static String quoted(String text, String fallback) {
        String trimmed = text == null ? "" : text.strip();
        return "\"" + (trimmed.isEmpty() ? fallback : trimmed) + "\"";
    }


    /** JavaScript 의 {@code Object.entries} 순서다. 배열 번호 모양의 키가 작은 수부터 먼저 오고, 그 밖의 키는 넣은 순서다. */
    private static List<Map.Entry<String, JsonNode>> entries(JsonNode object) {
        List<Map.Entry<String, JsonNode>> indexes = new ArrayList<>();
        List<Map.Entry<String, JsonNode>> others = new ArrayList<>();
        for (Map.Entry<String, JsonNode> entry : object.properties()) {
            boolean index = INDEX_KEY.matcher(entry.getKey()).matches() && Long.parseLong(entry.getKey()) <= MAX_INDEX;
            (index ? indexes : others).add(entry);
        }
        indexes.sort((left, right) -> Long.compare(Long.parseLong(left.getKey()), Long.parseLong(right.getKey())));
        indexes.addAll(others);
        return indexes;
    }


    private static boolean empty(JsonNode value) {
        if (value.isNull() || value.isString() && value.asString().isEmpty()) {
            return true;
        }
        return value.isContainer() && value.isEmpty();
    }


    private static boolean shortValue(JsonNode value) {
        if (value.isNumber() || value.isBoolean()) {
            return true;
        }
        return value.isString() && !value.asString().contains("\n") && !value.asString().contains("\r")
            && value.asString().length() <= CORE_LENGTH;
    }


    /** 웹의 {@code readableValue} 다. 글은 그대로, 숫자와 불린은 글로, 객체와 배열은 2칸 들여쓴 JSON 이다. */
    private static String readable(JsonNode value) {
        if (value.isString()) {
            return value.asString();
        }
        if (!value.isContainer()) {
            return scalar(value);
        }
        StringBuilder out = new StringBuilder();
        stringify(value, "", out);
        return out.toString();
    }


    private static String scalar(JsonNode value) {
        if (value.isNumber()) {
            return number(value.doubleValue());
        }
        if (value.isString()) {
            return StringNode.valueOf(value.asString()).toString();
        }
        return value.isBoolean() ? String.valueOf(value.asBoolean()) : "null";
    }


    /**
     * 브라우저의 숫자 글과 같게 쓴다. 웹은 JSON 숫자를 double 로 읽으므로 큰 정수도 double 로 바꾼 값이고, 절댓값이 {@code 1e21} 이상이거나
     * {@code 1e-6} 미만이면 {@code 1e+21}, {@code 1.5e-7} 처럼 지수로 쓴다.
     * double 범위 끝의 값은 다를 수 있다. 가장 작은 양수는 브라우저가 {@code 5e-324}, 여기는 {@code 4.9e-324} 이고, double 을 넘는 값은 브라우저가
     * {@code Infinity}, 여기는 {@code null} 이다. 승인 인자에 그런 값이 오지 않아 맞추지 않는다.
     */
    private static String number(double number) {
        if (!Double.isFinite(number)) {
            return "null";
        }
        if (number == 0) {
            return "0";
        }
        BigDecimal decimal = new BigDecimal(Double.toString(number)).stripTrailingZeros();
        double size = Math.abs(number);
        if (size >= 1e-6 && size < 1e21) {
            return decimal.scale() <= 0 ? decimal.toBigInteger().toString() : decimal.toPlainString();
        }
        String digits = decimal.unscaledValue().abs().toString();
        int exponent = decimal.precision() - decimal.scale() - 1;
        String mantissa = digits.length() == 1 ? digits : digits.charAt(0) + "." + digits.substring(1);
        return (number < 0 ? "-" : "") + mantissa + "e" + (exponent >= 0 ? "+" : "-") + Math.abs(exponent);
    }


    /** {@code JSON.stringify(value, null, 2)} 와 같은 모양으로 쓴다. */
    private static void stringify(JsonNode value, String indent, StringBuilder out) {
        if (!value.isContainer()) {
            out.append(scalar(value));
            return;
        }
        boolean array = value.isArray();
        List<Map.Entry<String, JsonNode>> items = new ArrayList<>();
        if (array) {
            for (JsonNode element : value) {
                items.add(Map.entry("", element));
            }
        } else {
            items.addAll(entries(value));
        }
        if (items.isEmpty()) {
            out.append(array ? "[]" : "{}");
            return;
        }
        String inner = indent + "  ";
        out.append(array ? "[" : "{");
        for (int index = 0; index < items.size(); index++) {
            out.append(index == 0 ? "\n" : ",\n").append(inner);
            if (!array) {
                out.append(StringNode.valueOf(items.get(index).getKey())).append(": ");
            }
            stringify(items.get(index).getValue(), inner, out);
        }
        out.append("\n").append(indent).append(array ? "]" : "}");
    }
}
