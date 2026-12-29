package com.bifos.assistant.instruction.domain;

import com.bifos.assistant.shared.contract.admin.InstructionSaveReason;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** {@code memory_revision.reason} 에 적는, 지시문이 바뀐 까닭이다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class InstructionReason {

    /** 관리자가 고쳤다. */
    public static final String EDIT = "EDIT";

    /** 빈 DB 에 사본으로 처음 넣었다. 앞 버전이 없어 이력 줄에는 적히지 않고 첫 버전을 보일 때만 쓴다. */
    public static final String SEED = "SEED";

    /** 배포의 변경 파일이 만들었다. 저장할 때는 뒤에 {@code :<변경 파일>} 이 붙는다. */
    public static final String CHANGE = "CHANGE";

    private static final Pattern RESTORE = Pattern.compile("RESTORE:([1-9]\\d{0,8})");


    /** 그 버전으로 되돌렸다. */
    public static String restore(int revision) {
        return "RESTORE:" + revision;
    }


    /** 그 변경 파일이 새 모양 번호의 글을 만들었다. */
    public static String change(InstructionId id) {
        return CHANGE + ":" + id.key() + "/" + id.contract() + ".md";
    }


    /** 화면에 알릴 까닭의 종류다. 무엇으로 되돌렸는지와 변경 파일의 이름은 뺀다. */
    public static InstructionSaveReason kind(String reason) {
        if (restoredFrom(reason) != null) {
            return InstructionSaveReason.RESTORE;
        }
        return reason.startsWith(CHANGE) ? InstructionSaveReason.CHANGE : InstructionSaveReason.valueOf(reason);
    }


    /** 사람이 저장하거나 되돌린 버전의 까닭인가. */
    public static boolean byPerson(String reason) {
        return EDIT.equals(reason) || restoredFrom(reason) != null;
    }


    /** 되돌리기면 되돌린 버전이고 아니면 null 이다. */
    public static Integer restoredFrom(String reason) {
        Matcher matcher = RESTORE.matcher(reason == null ? "" : reason);
        return matcher.matches() ? Integer.valueOf(matcher.group(1)) : null;
    }
}
