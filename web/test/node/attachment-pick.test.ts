import assert from "node:assert/strict";
import test, { type TestContext } from "node:test";
import type { AttachmentItem } from "../../src/components/chat/composer-attachment-utils.ts";
import {
  answerFetch,
  loadChatHook,
  settleUntil,
  withNoops,
} from "./screen-hooks.ts";

/**
 * 고른 사진과 파일을 무엇까지 올리고 무엇을 알리는지 입력창의 hook 을 직접 불러 본다(docs/features/chat/attachment/flow.md).
 * 실제로 올리고 보내는 것은 chat-attachment.spec.ts 가 본다.
 */

type Attachments = {
  addFiles(files: File[]): Promise<boolean>;
  removeItem(key: string): void;
};

const { useComposerAttachments } = loadChatHook<{
  useComposerAttachments(context: object): Attachments;
}>("use-composer-attachments.ts");

const png = (name: string) => new File(["png"], name, { type: "image/png" });
const pngs = (count: number, name = "photo") =>
  Array.from({ length: count }, (_, index) => png(`${name}-${index}.png`));

/** 입력창 하나다. 올린 파일의 이름, 마지막 안내, 지금 붙은 첨부를 본다. */
function composer(t: TestContext) {
  const itemsRef: { current: AttachmentItem[] } = { current: [] };
  const uploaded: string[] = [];
  let notice: string | null = null;
  const requests = answerFetch(t, (_path, init) => {
    if (init?.method === "DELETE") return new Response(null, { status: 204 });
    uploaded.push(((init?.body as FormData).get("file") as File).name);
    return Response.json({ id: uploaded.length });
  });
  const attachments = useComposerAttachments(
    withNoops({
      itemsRef,
      items: [],
      outgoingRef: { current: null },
      mountedRef: { current: true },
      pendingRemovalRef: { current: new Set() },
      sendingItemsRef: { current: [] },
      setPickNotice: (next: string | null) => (notice = next),
      running: false,
      ensureConversationId: async () => "conversation",
      readsDocuments: true,
    }),
  );
  return {
    ...attachments,
    uploaded,
    requests,
    items: () => itemsRef.current,
    notice: () => notice,
    uploadsDone: () =>
      settleUntil(
        () => itemsRef.current.every((item) => item.status !== "uploading"),
        "올리기가 끝나지 않았다",
      ),
  };
}

test("31장을 고르면 앞의 30장만 올리고 넘은 한 장을 알린다", async (t) => {
  const input = composer(t);
  await input.addFiles(pngs(31));
  await input.uploadsDone();
  assert.equal(input.items().length, 30);
  assert.ok(input.items().every((item) => item.status === "done"));
  assert.equal(input.uploaded.includes("photo-30.png"), false);
  assert.match(input.notice()!, /30장까지.* 1장은 올리지 못했어요/);
});

test("이미 열여섯 장을 붙였으면 열여섯 장을 더 골라도 남은 열네 장만 올리고 알린다", async (t) => {
  const input = composer(t);
  await input.addFiles(pngs(16));
  await input.uploadsDone();
  assert.equal(input.notice(), null);
  await input.addFiles(pngs(16, "more"));
  await input.uploadsDone();
  assert.equal(input.items().length, 30);
  assert.equal(input.uploaded.length, 30);
  assert.match(input.notice()!, /30장까지.* 2장은 올리지 못했어요/);
});

test("20MB 까지 올리고 1바이트라도 넘으면 올리지 않고 알린다", async (t) => {
  const limit = 20 * 1024 * 1024;
  const sized = (name: string, size: number) =>
    new File([new Uint8Array(size)], name, { type: "image/png" });
  const input = composer(t);
  await input.addFiles([sized("big.png", limit + 1)]);
  assert.deepEqual(input.items(), []);
  assert.deepEqual(input.requests, []);
  assert.match(input.notice()!, /20MB까지/);
  await input.addFiles([sized("large.png", limit)]);
  await input.uploadsDone();
  assert.deepEqual(input.uploaded, ["large.png"]);
  assert.equal(input.notice(), null);
});

test("사진과 받는 파일 형식이 아니면 올리지 않고 받는 형식을 알린다", async (t) => {
  const input = composer(t);
  await input.addFiles([
    new File(["PK"], "archive.zip", { type: "application/zip" }),
  ]);
  assert.deepEqual(input.items(), []);
  assert.deepEqual(input.requests, []);
  assert.match(input.notice()!, /PDF, DOCX, PPTX, XLSX, MD, TXT, CSV 파일만/);
});

test("하나를 지우면 그 첨부만 빠지고 서버에서도 그 첨부를 지운다", async (t) => {
  const input = composer(t);
  await input.addFiles([png("a.png"), png("b.png")]);
  await input.uploadsDone();
  const [first] = input.items();
  input.removeItem(first!.key);
  assert.deepEqual(
    input.items().map((item) => item.file.name),
    ["b.png"],
  );
  assert.equal(
    input.requests.at(-1),
    `DELETE /api/chat/conversations/conversation/attachments/${first!.attachmentId}`,
  );
});
