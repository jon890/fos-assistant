package com.bifos.assistant.shared.util;

import java.util.Set;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 글에 화면에서 보이지 않는 문자가 있는지 본다. 사람이 읽고 확인한 글이 그대로 다른 곳에 전해질 때, 사람에게 보이지 않은 지시가 함께 가지 않게 한다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class HiddenCharacters {

    private static final int ZERO_WIDTH_JOINER = 0x200D;
    private static final int TEXT_STYLE = 0xFE0E;
    private static final int EMOJI_STYLE = 0xFE0F;
    private static final int KEYCAP = 0x20E3;
    /** 유니코드 분류는 글자나 결합 문자이지만 아무것도 그리지 않는 문자다. 결합 자소 이음, 한글 채움 문자, 점자 빈칸, 옛 문자의 빈자리다. */
    private static final Set<Integer> BLANKS = Set.of(0x034F, 0x115F, 0x1160, 0x17B4, 0x17B5, 0x2800, 0x3164, 0xFFA0, 0x13441, 0x13442, 0x16FE4,
        0x1D159);


    /** 줄바꿈과 탭은 받는다. 이모지의 모양을 정하거나 잇는 문자는 이모지에 붙은 자리에서만 받는다. */
    public static boolean in(String text) {
        int[] points = text.codePoints().toArray();
        for (int i = 0; i < points.length; i++) {
            if (hidden(points[i]) && !joinsEmoji(points, i)) {
                return true;
            }
        }
        return false;
    }


    private static boolean joinsEmoji(int[] points, int at) {
        if (at == 0) {
            return false;
        }
        int before = points[at - 1];
        int after = at + 1 < points.length ? points[at + 1] : 0;
        return switch (points[at]) {
            // 숫자와 #, * 도 유니코드 분류로는 이모지라, 그 뒤는 네모 숫자를 만드는 자리만 받는다
            case TEXT_STYLE, EMOJI_STYLE -> Character.isExtendedPictographic(before) || Character.isEmoji(before) && after == KEYCAP;
            case ZERO_WIDTH_JOINER -> (Character.isExtendedPictographic(before) || Character.isEmojiModifier(before) || before == EMOJI_STYLE)
                && Character.isExtendedPictographic(after);
            default -> false;
        };
    }


    private static boolean hidden(int point) {
        if (point == '\n' || point == '\r' || point == '\t') {
            return false;
        }
        return switch (Character.getType(point)) {
            case Character.CONTROL, Character.FORMAT, Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR, Character.SURROGATE,
                Character.PRIVATE_USE, Character.UNASSIGNED -> true;
            default -> BLANKS.contains(point) || variationSelector(point);
        };
    }


    private static boolean variationSelector(int point) {
        return point >= 0xFE00 && point <= 0xFE0F || point >= 0xE0100 && point <= 0xE01EF || point >= 0x180B && point <= 0x180F;
    }
}
