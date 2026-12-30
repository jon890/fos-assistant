package com.bifos.assistant.task.infra;

import com.bifos.assistant.task.infra.repository.TaskRepository;
import com.bifos.assistant.crypto.domain.SealedText;
import com.bifos.assistant.crypto.domain.TextCipher;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.util.RandomTokens;
import com.bifos.assistant.task.domain.Task;
import com.bifos.assistant.task.domain.type.TaskKind;
import com.bifos.assistant.task.domain.BriefingWebService;
import java.time.Instant;
import java.util.ArrayList;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * 아침 브리핑 줄의 {@code task.briefing_items} 를 풀고 고치고 다시 봉인한다(docs/features/proactive/briefing-personalization/design.md 의 「저장」).
 *
 * <p>이 칸의 유일한 쓰기 길이다. 쓰기는 그 사용자의 브리핑 줄을 잠근 트랜잭션에서 칸을 풀고 고친 뒤 전용 UPDATE 하나로 적는다. 그래서 먼저 읽어 둔 브리핑 엔티티의 저장이 이
 * 칸을 덮지 않는다(rule-68). AAD 는 {@code task:<작업 번호>:briefing_items:user:<작업 주인>} 이다. 암호화가 꺼진 설치는 평문 JSON 을 적는다.
 *
 * <p>JSON 은 {@code {"v": 1, "connectors": {"<플러그인 id>": "<지침>"}, "web": [{...}]}} 이다. {@code web} 은 브리핑이 내 브라우저로 읽는 웹 서비스이고
 * 더한 순서다. 이 클래스가 모르는 칸은 그대로 둔다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BriefingItems {

    /** 서비스 지침 하나의 상한이다. 앞뒤 빈칸을 뺀 글자 수다(설계 DECISION12). */
    public static final int GUIDE_MAX = 2_000;

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String CONNECTORS = "connectors";
    private static final String WEB = "web";
    /** 줄 번호의 글자표와 {@code w} 뒤의 글자 수다. */
    private static final String ID_ALPHABET = "0123456789abcdef";
    private static final int ID_LENGTH = 8;

    private final TaskRepository tasks;
    private final TextCipher cipher;
    private final TransactionTemplate transactions;


    /**
     * 그 브리핑 줄의 서비스 지침이다. 플러그인 id 마다 지침 글이고 칸이 비었으면 빈 표다.
     *
     * @return 풀지 못하면(데이터 key 없음, 깨진 암호문이나 JSON) 빈 값이다. 경고 로그에는 사용자 번호와 까닭 종류만 남긴다
     */
    public Optional<Map<String, String>> connectorGuides(Task task) {
        return read(task).map(Contents::guides);
    }


    /**
     * 요청자의 그 플러그인 지침을 바꾼다. 빈 글이면 그 열쇠를 지운다. 브리핑 줄이 있어야 한다.
     *
     * @throws ApiException 칸을 풀지 못하면 {@code BRIEFING_ITEMS_UNREADABLE}
     */
    public void updateConnectorGuide(Long userId, String connectorId, String instruction) {
        change(userId, new GuideChange(connectorId, instruction));
    }


    /**
     * 그 브리핑 줄의 웹 서비스다. 더한 순서이고 칸이 비었으면 빈 목록이다. 모양이 틀린 항목은 건너뛴다.
     *
     * @return 풀지 못하면 빈 값이다
     */
    public Optional<List<BriefingWebService>> webServices(Task task) {
        return read(task).map(Contents::web);
    }


    /**
     * 요청자의 웹 서비스 목록 끝에 하나를 더한다. 켜짐이고 로그인 필요 표시는 거짓이다. 번호는 여기서 정한다.
     *
     * @throws ApiException 칸을 풀지 못하면 {@code BRIEFING_ITEMS_UNREADABLE}
     */
    public void addWebService(Long userId, String name, String url, String site, String read, Instant now) {
        change(userId, new WebAddition(name, url, site, read, now));
    }


    /**
     * 요청자의 그 웹 서비스의 켜짐이나 읽을 것을 바꾼다. null 인 칸은 그대로 둔다.
     *
     * @throws ApiException 그 번호가 없으면 {@code BRIEFING_WEB_SERVICE_NOT_FOUND}, 칸을 풀지 못하면 {@code BRIEFING_ITEMS_UNREADABLE}
     */
    public void updateWebService(Long userId, String id, Boolean enabled, String read) {
        change(userId, new WebChange(id, enabled, read));
    }


    /**
     * 요청자의 그 웹 서비스를 읽을 것과 함께 지운다.
     *
     * @throws ApiException 그 번호가 없으면 {@code BRIEFING_WEB_SERVICE_NOT_FOUND}, 칸을 풀지 못하면 {@code BRIEFING_ITEMS_UNREADABLE}
     */
    public void deleteWebService(Long userId, String id) {
        change(userId, new WebRemoval(id));
    }


    /**
     * 읽기 결과로 웹 서비스의 「로그인 필요」 표시를 고친다. 번호마다 참이나 거짓이고, 그사이 지운 항목은 건너뛴다. 그 항목의 그 칸만 바꿔 그사이 바뀐 읽을 것을 덮지
     * 않는다(설계 「실패와 일관성」). 브리핑 줄이 없거나 칸을 풀지 못하면 아무것도 하지 않는다.
     */
    public void markLoginRequired(Long userId, Map<String, Boolean> byId) {
        if (!byId.isEmpty()) {
            change(userId, new LoginMarks(byId));
        }
    }


    private sealed interface Edit {
    }

    private record GuideChange(String connectorId, String instruction) implements Edit {
    }

    private record WebAddition(String name, String url, String site, String read, Instant now) implements Edit {
        StoredWeb create(Set<String> used) {
            String id = newId();
            while (used.contains(id)) {
                id = newId();
            }
            return new StoredWeb(id, name, url, site, read, true, false, now.toString());
        }
    }

    @JsonPropertyOrder({"id", "name", "url", "site", "read", "enabled", "loginRequired", "addedAt"})
    private record StoredWeb(String id, String name, String url, String site, String read, boolean enabled, boolean loginRequired, String addedAt) {
        BriefingWebService service() {
            return new BriefingWebService(id, name, url, site, read, enabled, loginRequired, parseTime(addedAt));
        }
    }

    private record WebChange(String id, Boolean enabled, String read) implements Edit {
    }

    private record WebRemoval(String id) implements Edit {
    }

    private record LoginMarks(Map<String, Boolean> byId) implements Edit {
    }


    /** 읽기 결과를 표시할 때는 이미 사라졌거나 열 수 없는 브리핑을 건너뛴다. */
    private void change(Long userId, Edit edit) {
        transactions.executeWithoutResult(status -> {
            Task task = tasks.findByOwnerUserIdAndKindForUpdate(userId, TaskKind.BRIEFING).orElse(null);
            if (task == null) {
                if (edit instanceof LoginMarks) {
                    return;
                }
                throw new ApiException(ErrorCode.AGENT_NOT_FOUND, "this user has no morning briefing");
            }
            Optional<String> plain = open(task);
            if (plain.isPresent() && apply(task, plain.get(), edit)) {
                return;
            }
            if (!(edit instanceof LoginMarks)) {
                throw new ApiException(ErrorCode.BRIEFING_ITEMS_UNREADABLE, "the briefing items could not be opened");
            }
        });
    }


    /** 원본에서 바뀐 칸만 고친다. 읽을 때 건너뛴 행과 모르는 칸도 저장 순서 그대로 남는다. */
    private boolean apply(Task task, String plain, Edit edit) {
        JsonNode root;
        try {
            root = JSON.readTree(plain);
        } catch (JacksonException ex) {
            root = null;
        }
        if (!(root instanceof ObjectNode items)) {
            log.warn("아침 브리핑 지침 칸을 풀지 못했다 userId={} reason=json", task.ownerUserId());
            return false;
        }
        if (!(edit instanceof LoginMarks)) {
            items.put("v", 1);
        }
        ArrayNode web = items.get(WEB) instanceof ArrayNode found ? found : null;
        Map<String, ObjectNode> firstById = new LinkedHashMap<>();
        if (web != null && !(edit instanceof GuideChange) && !(edit instanceof WebRemoval)) {
            for (JsonNode row : web) {
                if (row instanceof ObjectNode found) {
                    firstById.putIfAbsent(found.path("id").asString(""), found);
                }
            }
        }
        switch (edit) {
            case GuideChange(String connectorId, String instruction) -> {
                ObjectNode connectors = items.get(CONNECTORS) instanceof ObjectNode found ? found : items.putObject(CONNECTORS);
                if (instruction.isEmpty()) {
                    connectors.remove(connectorId);
                } else {
                    connectors.put(connectorId, instruction);
                }
            }
            case WebAddition addition -> {
                ArrayNode services = web == null ? items.putArray(WEB) : web;
                JsonNode row = JSON.valueToTree(addition.create(firstById.keySet()));
                services.add(row);
            }
            case WebRemoval(String id) -> {
                int index = 0;
                while (web != null && index < web.size() && !id.equals(web.get(index).path("id").asString(""))) {
                    index++;
                }
                if (web == null || index == web.size()) {
                    throw webNotFound();
                }
                web.remove(index);
            }
            case WebChange(String id, Boolean enabled, String read) -> {
                ObjectNode row = firstById.get(id);
                if (row == null) {
                    throw webNotFound();
                }
                if (enabled != null) {
                    row.put("enabled", enabled.booleanValue());
                }
                if (read != null) {
                    row.put("read", read);
                }
            }
            case LoginMarks(Map<String, Boolean> byId) -> {
                boolean changed = false;
                for (Map.Entry<String, Boolean> entry : byId.entrySet()) {
                    ObjectNode row = firstById.get(entry.getKey());
                    if (row != null && row.path("loginRequired").asBoolean(false) != entry.getValue()) {
                        row.put("loginRequired", entry.getValue().booleanValue());
                        changed = true;
                    }
                }
                if (!changed) {
                    return true;
                }
            }
        }
        write(task, JSON.writeValueAsString(items));
        return true;
    }


    private static String newId() {
        return "w" + RandomTokens.of(ID_ALPHABET, ID_LENGTH);
    }


    private static ApiException webNotFound() {
        return new ApiException(ErrorCode.BRIEFING_WEB_SERVICE_NOT_FOUND, "this briefing web service does not exist");
    }


    private Optional<String> open(Task task) {
        if (task.briefingItems() == null) {
            return Optional.of("{}");
        }
        String plain = task.briefingItems();
        if (task.briefingItemsKeyId() != null) {
            Optional<String> opened = cipher.open(task.briefingItemsKeyId(), task.ownerUserId(), aad(task), task.briefingItems());
            if (opened.isEmpty()) {
                log.warn("아침 브리핑 지침 칸을 풀지 못했다 userId={} reason=key", task.ownerUserId());
                return Optional.empty();
            }
            plain = opened.get();
        }
        return Optional.of(plain);
    }


    private void write(Task task, String plain) {
        Optional<SealedText> sealed = cipher.enabled() ? cipher.seal(task.ownerUserId(), aad(task), plain) : Optional.empty();
        tasks.writeBriefingItems(task.id(), sealed.map(SealedText::content).orElse(plain), sealed.map(SealedText::keyId).orElse(null));
    }


    private record Contents(Map<String, String> guides, List<BriefingWebService> web) {
    }


    private Optional<Contents> read(Task task) {
        Optional<String> plain = open(task);
        if (plain.isEmpty()) {
            return Optional.empty();
        }
        JsonNode root;
        try {
            root = JSON.readTree(plain.get());
        } catch (JacksonException ex) {
            root = null;
        }
        if (!(root instanceof ObjectNode items)) {
            log.warn("아침 브리핑 지침 칸을 풀지 못했다 userId={} reason=json", task.ownerUserId());
            return Optional.empty();
        }
        Map<String, String> guides = new LinkedHashMap<>();
        JsonNode connectors = items.get(CONNECTORS);
        if (connectors != null && connectors.isObject()) {
            connectors.properties().forEach(entry -> {
                if (entry.getValue().isString() && !entry.getValue().asString().isBlank()) {
                    guides.put(entry.getKey(), entry.getValue().asString());
                }
            });
        }
        List<BriefingWebService> services = new ArrayList<>();
        if (items.get(WEB) instanceof ArrayNode web) {
            for (JsonNode row : web) {
                String id = row.path("id").asString("");
                String url = row.path("url").asString("");
                String site = row.path("site").asString("");
                if (id.isEmpty() || url.isEmpty() || site.isEmpty()) {
                    continue;
                }
                services.add(new StoredWeb(id, row.path("name").asString(site), url, site, row.path("read").asString(""),
                    row.path("enabled").asBoolean(false), row.path("loginRequired").asBoolean(false), row.path("addedAt").asString("")).service());
            }
        }
        return Optional.of(new Contents(guides, List.copyOf(services)));
    }


    private static Instant parseTime(String value) {
        try {
            return Instant.parse(value);
        } catch (RuntimeException ex) {
            return null;
        }
    }


    private static String aad(Task task) {
        return "task:" + task.id() + ":briefing_items:user:" + task.ownerUserId();
    }
}
