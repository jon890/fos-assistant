import assert from "node:assert/strict";
import { test } from "node:test";
import {
  createGoneDropper,
  dropGoneAttachments,
  withoutGoneAttachments,
} from "../../src/components/chat/gone-attachments.ts";
import type { Turn } from "../../src/components/chat/message-types.ts";

test("하루 정리로 지운 첨부 거절이면 응답의 번호만 빼고 나머지 번호를 남긴다", () => {
  assert.deepEqual(dropGoneAttachments([1, 2, 3], "ATTACHMENT_GONE", [2]), {
    kept: [1, 3],
    gone: [2],
  });
});

test("다른 거절이거나 보낸 번호가 응답에 없으면 빼지 않는다", () => {
  assert.equal(dropGoneAttachments([1, 2], "VALIDATION_FAILED", [2]), null);
  assert.equal(dropGoneAttachments([1, 2], "ATTACHMENT_GONE", undefined), null);
  assert.equal(dropGoneAttachments([1, 2], "ATTACHMENT_GONE", [9]), null);
});

test("한 번의 보내기에서 지운 첨부는 한 번만 빼고 두 번째 거절은 빼지 않는다", () => {
  const dropped: number[][] = [];
  const dropper = createGoneDropper([1, 2, 3], (gone) => dropped.push(gone));
  assert.equal(dropper.drop("ATTACHMENT_GONE", [1]), true);
  assert.deepEqual(dropper.ids(), [2, 3]);
  assert.equal(dropper.drop("ATTACHMENT_GONE", [2]), false);
  assert.deepEqual(dropper.ids(), [2, 3]);
  assert.deepEqual(dropped, [[1]]);
});

test("내 말풍선에서 뺀 첨부만 지우고 다른 말풍선은 그대로 둔다", () => {
  const attachment = (id: number) => ({
    id,
    originalName: `${id}.png`,
    contentType: "image/png",
    byteSize: 1,
    visible: true,
    expiresAt: "",
  });
  const turns = [
    { id: "old", role: "USER", content: "a", attachments: [attachment(2)] },
    {
      id: "pending",
      role: "USER",
      content: "b",
      attachments: [attachment(1), attachment(2)],
    },
  ] as Turn[];
  const next = withoutGoneAttachments(turns, "pending", [2]);
  assert.deepEqual(
    next.map((turn) => turn.attachments?.map((item) => item.id)),
    [[2], [1]],
  );
});
