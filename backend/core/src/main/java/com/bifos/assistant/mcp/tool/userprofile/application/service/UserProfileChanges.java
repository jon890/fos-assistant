package com.bifos.assistant.mcp.tool.userprofile.application.service;

import com.bifos.assistant.memory.userprofile.domain.UserProfile;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.Anniversary;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.Dates;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.Formality;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.Length;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.MonthDay;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.Place;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.Tone;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.Work;
import com.bifos.assistant.memory.userprofile.domain.UserProfileField;
import com.bifos.assistant.memory.userprofile.domain.UserProfileRejectedException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 프로필 바꾸기 도구가 받은 인자를 칸별 새 값으로 바꾼다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class UserProfileChanges {
    /** 인자를 칸별 새 값으로 바꾼다. 일부 키만 준 칸은 지금 값과 합친다. */
    static Map<UserProfileField, Object> of(UserProfile current, JsonNode arguments) {
        Map<UserProfileField, Object> changes = new EnumMap<>(UserProfileField.class);
        if (arguments.has("name")) {
            changes.put(UserProfileField.NAME, text(arguments.get("name")));
        }
        if (arguments.has("tone")) {
            JsonNode tone = arguments.get("tone");
            Tone now = current.value(UserProfileField.TONE, Tone.class).orElse(new Tone(null, null));
            changes.put(UserProfileField.TONE, tone.isNull() ? null : new Tone(
                tone.has("formality") ? enumOf(Formality.class, tone.get("formality")) : now.formality(),
                tone.has("length") ? enumOf(Length.class, tone.get("length")) : now.length()));
        }
        if (arguments.has("place")) {
            JsonNode place = arguments.get("place");
            Place now = current.value(UserProfileField.PLACE, Place.class).orElse(new Place(null, null));
            changes.put(UserProfileField.PLACE, place.isNull() ? null : new Place(
                place.has("region") ? text(place.get("region")) : now.region(),
                place.has("timezone") ? text(place.get("timezone")) : now.timezone()));
        }
        if (arguments.has("work")) {
            JsonNode work = arguments.get("work");
            Work now = current.value(UserProfileField.WORK, Work.class).orElse(new Work(null, null));
            changes.put(UserProfileField.WORK, work.isNull() ? null : new Work(
                work.has("job") ? text(work.get("job")) : now.job(),
                work.has("company") ? text(work.get("company")) : now.company()));
        }
        if (arguments.has("birthday") || arguments.has("anniversaries_set") || arguments.has("anniversaries_remove")) {
            changes.put(UserProfileField.DATES, datesOf(current.value(UserProfileField.DATES, Dates.class).orElse(new Dates(null, null)), arguments));
        }
        return changes;
    }


    private static Dates datesOf(Dates now, JsonNode arguments) {
        MonthDay birthday = now.birthday();
        if (arguments.has("birthday")) {
            JsonNode node = arguments.get("birthday");
            birthday = node.isNull() ? null : new MonthDay(node.path("month").asInt(0), node.path("day").asInt(0));
        }
        Map<String, Anniversary> byName = new LinkedHashMap<>();
        now.anniversaries().forEach(anniversary -> byName.put(anniversary.name(), anniversary));
        arguments.path("anniversaries_remove").forEach(name -> byName.remove(name.asString().strip()));
        for (JsonNode item : arguments.path("anniversaries_set")) {
            String name = item.path("name").asString("").strip();
            JsonNode year = item.get("year");
            byName.put(name, new Anniversary(name, item.path("month").asInt(0), item.path("day").asInt(0),
                year == null || year.isNull() ? null : year.asInt()));
        }
        return new Dates(birthday, new ArrayList<>(byName.values()));
    }


    private static String text(JsonNode node) {
        return node == null || node.isNull() ? null : node.asString();
    }


    private static <E extends Enum<E>> E enumOf(Class<E> type, JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        try {
            return Enum.valueOf(type, node.asString());
        } catch (IllegalArgumentException ex) {
            throw new UserProfileRejectedException(UserProfileField.TONE, "TONE_UNKNOWN");
        }
    }
}
