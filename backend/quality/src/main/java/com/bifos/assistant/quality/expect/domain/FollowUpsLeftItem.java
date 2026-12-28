package com.bifos.assistant.quality.expect.domain;

import com.bifos.assistant.followup.domain.type.FollowUpStatus;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 마지막 대화에 남은 열린 할 일과 제안 전체를 본다. 적은 것마다 서로 다른 줄 하나가 맞고 남는 줄이 없어야 한다. 빈 목록은 하나도 없어야 한다는 뜻이다. 어긋남에는 제목을 담지
 * 않는다.
 */
public final class FollowUpsLeftItem extends ExpectItem<List<FollowUpLeftExpect>> {

    public FollowUpsLeftItem() {
        super(ExpectKeys.FOLLOW_UPS_LEFT);
    }


    /** 끝난 줄은 읽지 않으므로 끝난 상태를 적으면 늘 미달이다. */
    @Override
    public String problem(List<FollowUpLeftExpect> expected) {
        boolean valid = expected.stream().allMatch(item -> item.title() != null && Arrays.stream(item.title().split("\\|", -1)).noneMatch(String::isBlank)
            && (item.status() == null || item.status() == FollowUpStatus.PROPOSED || item.status() == FollowUpStatus.OPEN));
        return valid ? null : "has an unsupported " + key().name();
    }


    @Override
    public List<String> misses(List<FollowUpLeftExpect> expected, ExpectSource source) {
        List<FollowUpLeft> left = new ArrayList<>(source.followUpsLeft());
        List<String> misses = new ArrayList<>();
        if (left.size() != expected.size()) {
            misses.add("FOLLOW_UPS_LEFT:" + expected.size() + "/" + left.size());
        }
        for (int index = 0; index < expected.size(); index++) {
            FollowUpLeftExpect wanted = expected.get(index);
            FollowUpLeft found = left.stream().filter(row -> matches(wanted, row)).findFirst().orElse(null);
            if (found == null) {
                misses.add("FOLLOW_UP_MISSING:" + (index + 1));
            } else {
                left.remove(found);
            }
        }
        return misses;
    }


    private static boolean matches(FollowUpLeftExpect wanted, FollowUpLeft row) {
        return Arrays.stream(wanted.title().split("\\|")).anyMatch(row.title()::contains)
            && (wanted.status() == null || wanted.status() == row.status())
            && (wanted.dueOn() == null || wanted.dueOn().equals(row.dueOn()));
    }
}
