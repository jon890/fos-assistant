package com.bifos.assistant.memory.userprofile.infra;

import com.bifos.assistant.memory.userprofile.domain.UserProfile;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.Dates;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.Place;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.Slot;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.SlotState;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.Tone;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.Work;
import com.bifos.assistant.memory.userprofile.domain.UserProfileField;
import com.bifos.assistant.memory.userprofile.domain.UserProfileProgress;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code app_user.user_profile_text} 와 {@code user_profile_progress} 의 JSON 글을 바꾼다. 모양은
 * {@code docs/features/memory/user-profile/design.md} 의 「저장(PR1)」 이 갖는다.
 *
 * <p>칸이 비면 빈 프로필과 빈 진행 상태다. 모르는 버전이거나 깨진 글은 빈 값으로 보지 않고 오류로 올린다. 빈 값으로 보면 다음 쓰기가 값을 지운다. 오류
 * 메시지에 글을 넣지 않는다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class UserProfileCodec {

    private static final int VERSION = 1;
    private static final JsonMapper JSON = JsonMapper.builder().build();


    public static UserProfile decodeProfile(String value) {
        if (value == null || value.isBlank()) {
            return UserProfile.empty();
        }
        try {
            JsonNode root = versioned(JSON.readTree(value), "user_profile_text");
            EnumMap<UserProfileField, Slot> slots = new EnumMap<>(UserProfileField.class);
            for (UserProfileField field : UserProfileField.values()) {
                JsonNode slot = root.get(field.key());
                if (slot != null && !slot.isNull()) {
                    slots.put(field, slotOf(field, slot));
                }
            }
            return new UserProfile(slots);
        } catch (JacksonException | IllegalArgumentException | NullPointerException ex) {
            throw new IllegalStateException("user_profile_text is broken", ex);
        }
    }


    /** 빈 프로필이면 null 을 돌려줘 칸을 비운다. */
    public static String encodeProfile(UserProfile profile) {
        if (profile.slots().isEmpty()) {
            return null;
        }
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("version", VERSION);
        profile.slots().forEach((field, slot) -> {
            Map<String, Object> stored = new LinkedHashMap<>();
            stored.put("value", slot.value());
            stored.put("state", slot.state().name());
            if (!slot.memoryIds().isEmpty()) {
                stored.put("memoryIds", slot.memoryIds());
            }
            if (slot.sourceUpdatedAt() != null) {
                stored.put("sourceUpdatedAt", slot.sourceUpdatedAt().toString());
            }
            root.put(field.key(), stored);
        });
        return JSON.writeValueAsString(root);
    }


    public static UserProfileProgress decodeProgress(String value) {
        if (value == null || value.isBlank()) {
            return UserProfileProgress.empty();
        }
        try {
            JsonNode root = versioned(JSON.readTree(value), "user_profile_progress");
            return new UserProfileProgress(
                treeTo(root.get("seed"), UserProfileProgress.Seed.class),
                treeTo(root.get("onboarding"), UserProfileProgress.Onboarding.class),
                strings(root.get("asked")));
        } catch (JacksonException | IllegalArgumentException ex) {
            throw new IllegalStateException("user_profile_progress is broken", ex);
        }
    }


    public static String encodeProgress(UserProfileProgress progress) {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("version", VERSION);
        if (progress.seed() != null) {
            root.put("seed", seedOf(progress.seed()));
        }
        root.put("onboarding", progress.onboarding());
        root.put("asked", progress.asked());
        return JSON.writeValueAsString(root);
    }


    /** 처음 나누기 상태다. 비었거나 없는 칸은 적지 않는다. */
    private static Map<String, Object> seedOf(UserProfileProgress.Seed seed) {
        Map<String, Object> stored = new LinkedHashMap<>();
        stored.put("state", seed.state());
        stored.put("attempts", seed.attempts());
        stored.put("cursor", seed.cursor());
        if (seed.startedAt() != null) {
            stored.put("startedAt", seed.startedAt().toString());
        }
        if (!seed.retry().isEmpty()) {
            stored.put("retry", seed.retry());
        }
        if (seed.recheckCursor() != null) {
            stored.put("recheckCursor", seed.recheckCursor());
        }
        return stored;
    }


    private static JsonNode versioned(JsonNode root, String column) {
        if (root == null || !root.isObject() || root.path("version").asInt(-1) != VERSION) {
            throw new IllegalStateException(column + " has an unknown version");
        }
        return root;
    }


    private static Slot slotOf(UserProfileField field, JsonNode slot) {
        Object value = switch (field) {
            case NAME -> slot.get("value").asString();
            case TONE -> JSON.treeToValue(slot.get("value"), Tone.class);
            case PLACE -> JSON.treeToValue(slot.get("value"), Place.class);
            case DATES -> JSON.treeToValue(slot.get("value"), Dates.class);
            case WORK -> JSON.treeToValue(slot.get("value"), Work.class);
        };
        List<Long> memoryIds = new ArrayList<>();
        slot.path("memoryIds").forEach(id -> memoryIds.add(id.asLong()));
        JsonNode source = slot.get("sourceUpdatedAt");
        return new Slot(value, SlotState.valueOf(slot.get("state").asString()), memoryIds,
            source == null || source.isNull() ? null : Instant.parse(source.asString()));
    }


    private static <T> T treeTo(JsonNode node, Class<T> type) {
        return node == null || node.isNull() ? null : JSON.treeToValue(node, type);
    }


    private static List<String> strings(JsonNode node) {
        List<String> values = new ArrayList<>();
        if (node != null) {
            node.forEach(item -> values.add(item.asString()));
        }
        return values;
    }
}
