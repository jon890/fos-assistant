import type { Turn } from "./message-types";

/** 하루 정리로 지운 첨부를 보내기에서 뺐을 때 입력창 위에 보이는 안내다(attachment 스펙 REQ7) */
export const GONE_ATTACHMENT_NOTICE =
  "올린 지 하루가 지나 빠진 파일이에요. 다시 올려 주세요";

/**
 * 보내기 거절이 하루 정리로 지운 첨부 때문이면 남길 번호와 뺄 번호를 돌려준다. 아니면 null 이다.
 *
 * <p>화면은 응답의 번호만 믿고 뺀다. 어느 첨부가 하루가 지났는지 스스로 셈하지 않는다(attachment 설계 「거절 응답」).
 * 보낸 번호 가운데 응답에 든 것이 없으면 뺄 것이 없으므로 null 이다.
 */
export function dropGoneAttachments(
  sent: number[],
  code: string | null | undefined,
  goneIds: number[] | null | undefined,
): { kept: number[]; gone: number[] } | null {
  if (code !== "ATTACHMENT_GONE" || !goneIds) return null;
  const gone = sent.filter((id) => goneIds.includes(id));
  if (gone.length === 0) return null;
  return { kept: sent.filter((id) => !gone.includes(id)), gone };
}

/**
 * 한 번의 보내기에서 보낼 첨부 번호를 들고, 하루 정리로 지운 첨부 거절을 한 번만 받아 그 번호를 뺀다.
 *
 * <p>`drop` 은 뺐으면 참이다. 두 번째 거절부터는 거짓이라 같은 거절을 되풀이하지 않는다(attachment 설계 「화면」).
 */
export function createGoneDropper(
  attachmentIds: number[],
  onDropped: (gone: number[]) => void,
) {
  let ids = attachmentIds;
  let dropped = false;
  return {
    ids: () => ids,
    drop(code: string, goneIds?: number[] | null): boolean {
      const result = dropped ? null : dropGoneAttachments(ids, code, goneIds);
      if (result === null) return false;
      dropped = true;
      ids = result.kept;
      onDropped(result.gone);
      return true;
    },
  };
}

/** 띄워 둔 내 말풍선에서 뺀 첨부를 지운다. 다시 보낸 메시지와 말풍선이 같은 첨부를 보이게 한다 */
export function withoutGoneAttachments(
  turns: Turn[],
  turnId: Turn["id"],
  gone: number[],
): Turn[] {
  return turns.map((turn) =>
    turn.id === turnId && turn.attachments
      ? {
          ...turn,
          attachments: turn.attachments.filter(
            (attachment) => !gone.includes(attachment.id),
          ),
        }
      : turn,
  );
}
