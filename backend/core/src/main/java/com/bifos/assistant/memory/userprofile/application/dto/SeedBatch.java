package com.bifos.assistant.memory.userprofile.application.dto;

import java.util.List;

/**
 * 처음 나누기나 다시 나누기 실행 하나에 넣는 기억 묶음이다(docs/features/memory/user-profile/design.md 의 「처음 나누기(PR2)」 1단계와 「다시 나누기」).
 * 실행을 여는 쪽이 만들어 그 실행이 끝날 때까지 들고 있고, 결과를 적을 때 이 묶음에 든 기억만 받는다.
 *
 * @param userId 기억의 주인
 * @param resplit 다시 나누기 묶음인가. 거짓이면 처음 나누기 묶음이다
 * @param entries 입력 차례의 기억. 다시 볼 기억이 앞이다
 * @param cursorAfter 적은 뒤의 {@code seed.cursor}
 * @param recheckCursorAfter 적은 뒤의 {@code seed.recheckCursor}. 시작 뒤 바뀐 기억을 보는 차례가 아니면 null
 */
public record SeedBatch(Long userId, boolean resplit, List<Entry> entries, Long cursorAfter, Long recheckCursorAfter) {

    public SeedBatch {
        entries = List.copyOf(entries);
    }


    /**
     * 기억 하나다. 원문이다. 실행용 읽기를 거치지 않는다.
     *
     * @param memoryId 기억 번호
     * @param revision 입력에 넣을 때의 revision
     * @param fields 볼 칸 키. 처음 나누기는 다섯 칸 모두, 다시 나누기는 앞 가림에 있던 칸이다
     */
    public record Entry(Long memoryId, int revision, String title, String summary, String content, List<String> fields) {

        public Entry {
            fields = List.copyOf(fields);
        }
    }
}
