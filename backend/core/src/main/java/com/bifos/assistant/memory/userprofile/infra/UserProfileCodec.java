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
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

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


    /** 칸 하나의 저장 모양이다. 칸의 값은 칸마다 타입이 달라 JSON 으로 바꾼 뒤 담는다. */
    @JsonPropertyOrder({"value", "state", "memoryIds", "sourceUpdatedAt"})
    private record StoredSlot(JsonNode value, SlotState state, @JsonInclude(JsonInclude.Include.NON_EMPTY) List<Long> memoryIds,
        @JsonInclude(JsonInclude.Include.NON_NULL) String sourceUpdatedAt) {
    }

    @JsonPropertyOrder({"version", "seed", "onboarding", "asked"})
    private record StoredProgress(int version, @JsonInclude(JsonInclude.Include.NON_NULL) StoredSeed seed,
        UserProfileProgress.Onboarding onboarding, List<String> asked) {
    }

    /** 처음 나누기 상태의 저장 모양이다. 시작 시각, 다시 볼 기억, 다시 보기 번호는 없으면 적지 않는다. */
    @JsonPropertyOrder({"state", "attempts", "cursor", "startedAt", "retry", "recheckCursor"})
    private record StoredSeed(String state, Integer attempts, Long cursor, @JsonInclude(JsonInclude.Include.NON_NULL) String startedAt,
        @JsonInclude(JsonInclude.Include.NON_EMPTY) List<UserProfileProgress.Retry> retry,
        @JsonInclude(JsonInclude.Include.NON_NULL) Long recheckCursor) {
    }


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
        ObjectNode root = JSON.createObjectNode().put("version", VERSION);
        profile.slots().forEach((field, slot) -> root.set(field.key(), JSON.valueToTree(new StoredSlot(
            JSON.valueToTree(slot.value()), slot.state(), slot.memoryIds(), textOf(slot.sourceUpdatedAt())))));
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
        UserProfileProgress.Seed seed = progress.seed();
        return JSON.writeValueAsString(new StoredProgress(VERSION,
            seed == null ? null : new StoredSeed(
                seed.state(), seed.attempts(), seed.cursor(), textOf(seed.startedAt()), seed.retry(), seed.recheckCursor()),
            progress.onboarding(), progress.asked()));
    }


    private static String textOf(Instant at) {
        return at == null ? null : at.toString();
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
