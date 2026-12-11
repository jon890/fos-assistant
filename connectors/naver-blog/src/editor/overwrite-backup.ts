import { randomUUID } from "node:crypto";
import type { DraftContent } from "../changes.ts";
import {
  type DocumentDraft,
  DocumentShapeError,
  documentToDraft,
  type EditorDocument,
} from "../document.ts";
import {
  editorDocument,
  type TempDraft,
  tempDraftCount,
  tempDrafts,
} from "./drafts.ts";
import { EditorError } from "./editor-error.ts";
import { open } from "./open.ts";
import { clickSave, setDocument, withTitle } from "./overwrite-page.ts";
import {
  ABORTED,
  closeTab,
  type EditorOptions,
  type EditorPage,
  openWriteTab,
} from "./page.ts";
import { settings } from "./settings.ts";

/** 원본 사본의 제목 머리. 사용자가 네이버 목록에서 사본을 찾는 표식이다. */
export const BACKUP_PREFIX = "[덮어쓰기 전 원본] ";
const TITLE_MAX = 100;
export const SAVE_TRIES = 25;

/** 편집기 문서를 글로 읽는다. 모양이 다르면 `editor_failed` 다. 문서의 글은 싣지 않는다. */
export function readContent(
  page: EditorPage,
  doc: EditorDocument,
): DocumentDraft {
  try {
    return documentToDraft(doc);
  } catch (error) {
    if (error instanceof DocumentShapeError)
      throw page.fail("editor_failed", error.message);
    throw error;
  }
}

type Backup = { draftId: string; title: string; savedBefore: number };

/**
 * 원래 문서를 복제해 문서 번호를 비우고 제목만 사본 제목으로 바꿔 새 탭의 빈 편집기에 넣고 임시저장한다.
 * 목록 응답에 새 글이 하나 생기고 그 제목이 사본 제목이며, 원래 글의 제목과 고친 시각이 그대로일 때만 사본 번호를 돌려준다.
 * 원래 글이 바뀌었으면 `backup_failed` 와 `original_changed` 이고, 그때 새 사본이 보였으면 그 번호도 싣는다.
 * 사본의 저장 단추를 누른 뒤의 실패는 사본이 생겼는지 모르므로 중단 말고는 모두 `backup_failed` 다.
 * 연 탭은 성공이든 실패든 닫는다.
 */
export async function backup(
  pageA: EditorPage,
  cdpUrl: string,
  blogId: string,
  draftId: string,
  original: EditorDocument,
  content: DocumentDraft,
  current: DraftContent,
  options: EditorOptions,
): Promise<Backup> {
  const before = await tempDrafts(pageA, blogId);
  const savedBefore = await tempDraftCount(pageA, blogId);
  const originalBefore = before.find((draft) => draft.draft_id === draftId);
  const known = new Set(before.map((draft) => draft.draft_id));
  const title = [...(BACKUP_PREFIX + content.title)]
    .slice(0, TITLE_MAX)
    .join("");
  const copy: EditorDocument = {
    ...withTitle(original, title),
    documentId: "",
  };

  const tab = await openWriteTab(cdpUrl, blogId, options).catch((error) => {
    if (error instanceof EditorError)
      throw new EditorError(error.code, "backup", error.message, error.extra);
    throw error;
  });
  const pageB = tab.page;
  pageB.stage = "backup";
  try {
    await open(pageB);
    await setDocument(pageB, copy);
    const doc = await editorDocument(pageB);
    const id = String(doc.documentId ?? "");
    if (id === draftId || known.has(id))
      throw pageB.fail(
        "editor_failed",
        "사본 탭의 문서 번호가 기존 글을 가리킨다",
      );
    const read = readContent(pageB, doc);
    if (read.title !== title || read.body !== content.body)
      throw pageB.fail(
        "editor_failed",
        "사본 탭에 넣은 문서가 원래 글과 다르다",
      );
    await settings(
      pageB,
      {
        title,
        category: current.category,
        tags: current.tags,
        body: content.body,
      },
      randomUUID(),
    );
    if (!(await clickSave(pageB)))
      throw pageB.fail("backup_failed", "사본의 저장 단추를 찾지 못했다");

    let originalChanged = false;
    let created: TempDraft | undefined;
    try {
      const interval = pageB.times.saveSeconds / SAVE_TRIES;
      for (let i = 0; i < SAVE_TRIES; i++) {
        await pageB.sleep(interval);
        const now = await tempDrafts(pageB, blogId);
        // 원래 글이 200개 경계 밖으로 밀려나 보이지 않으면 바뀐 것으로 보지 않는다.
        const originalNow = now.find((draft) => draft.draft_id === draftId);
        originalChanged = Boolean(
          originalBefore &&
          originalNow &&
          (originalNow.title !== originalBefore.title ||
            originalNow.saved_at !== originalBefore.saved_at),
        );
        const fresh = now.filter((draft) => !known.has(draft.draft_id));
        const named = fresh.filter((draft) => draft.title === title);
        created =
          fresh.length === 1 && named.length === 1 ? named[0] : undefined;
        if (originalChanged || created) break;
      }
    } catch (error) {
      if (error instanceof EditorError && error.message === ABORTED)
        throw error;
      throw pageB.fail(
        "backup_failed",
        "사본의 저장 단추를 누른 뒤 확인하지 못했다",
      );
    }
    if (originalChanged)
      throw pageB.fail(
        "backup_failed",
        "사본을 저장하는 동안 원래 글이 바뀌었다",
        {
          original_changed: true,
          ...(created ? { backup_draft_id: created.draft_id } : {}),
        },
      );
    if (!created)
      throw pageB.fail("backup_failed", "목록에 사본이 생기지 않았다");
    return { draftId: created.draft_id, title, savedBefore };
  } finally {
    pageB.close();
    await closeTab(cdpUrl, tab.targetId).catch(() => {});
  }
}
