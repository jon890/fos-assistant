import { draftRevision } from "./changes.ts";
import {
  DocumentShapeError,
  documentPhotos,
  documentToDraft,
} from "./document.ts";
import {
  assertEmptyEditor,
  editorDocument,
  loadDraft,
  type TempList,
  tempDrafts,
  tempList,
} from "./editor/drafts.ts";
import { open } from "./editor/open.ts";
import { filterOpenDiagnostics } from "./editor/open-diagnostics.ts";
import {
  ABORTED,
  closeTab,
  EditorError,
  type EditorOptions,
  type EditorPage,
  openWriteTab,
} from "./editor/page.ts";
import { settleReadPopup } from "./editor/read-popup.ts";
import { readSettings } from "./editor/settings.ts";
import { logToolDiagnostic, type ScreenKind, ToolError } from "./errors.ts";
import {
  JOB_ID_PATTERN,
  jobAlive,
  lockFile,
  openJobDir,
  readLock,
  readState,
} from "./jobs.ts";
import { readConnection, sessionStatus, type Env } from "./session.ts";

/** 읽기 도구 하나의 시간 상한. Hermes 의 도구 호출 제한(300초)보다 짧다. */
const READ_LIMIT_MS = 120_000;

export type ReadOptions = Omit<EditorOptions, "signal"> & { limitMs?: number };

/** 실패 뒤 로그인 쿠키를 다시 볼 때의 시간 상한. */
const LOGIN_CHECK_MS = 5_000;

/** 진단 스크립트가 실패하면 빈 객체가 오므로, 칸이 하나라도 있어야 화면 진단을 읽은 것으로 본다. */
function hasDiagnosis(diagnosis: unknown) {
  return (
    typeof diagnosis === "object" &&
    diagnosis !== null &&
    Object.keys(diagnosis).length > 0
  );
}

/**
 * 편집기 단계의 실패를 도구 오류로 바꾼다. 화면에서 읽은 글과 문장은 싣지 않는다.
 * 까닭을 모르는 실패는 로그인 쿠키를 한 번 더 보고, 쿠키가 없으면 로그인이 풀린 것으로 알린다.
 * 읽는 도중 세션이 끝나면 목록 응답이 로그인 화면으로 넘어가 모양 오류로만 보이기 때문이다.
 * 쿠키가 있는데 끝까지 편집기 흔적이 없던 화면이면 구조로 나눈 화면 종류(`screen`)를 담은 `NAVER_BLOG_PAGE_CHANGED` 다.
 * 쿠키가 있는데 화면 진단(`extra.diagnosis`)을 실은 편집기 실패는 `NAVER_BLOG_EDITOR_CHANGED` 다. 진단을 읽는 자리는 발행 설정과 카테고리 목록을 여는 단계다.
 * 그 밖의 실패(시간 초과, 중단, 목록 응답 오류, 문서 모양 오류)는 `NAVER_BLOG_UNAVAILABLE` 로 둔다.
 * 모델에게는 코드만 가므로, 단계와 화면 진단은 표준 오류에 한 줄로 남긴다.
 */
async function toolErrorOf(
  env: Env,
  tool: string,
  error: unknown,
): Promise<ToolError> {
  if (error instanceof ToolError) return error;
  if (error instanceof EditorError && error.code === "login_required")
    return new ToolError("NAVER_BLOG_LOGIN_REQUIRED");
  logToolDiagnostic(
    tool,
    error instanceof EditorError
      ? error
      : { name: error instanceof Error ? error.constructor.name : undefined },
    error instanceof EditorError,
  );
  try {
    await sessionStatus(env, { timeoutMs: LOGIN_CHECK_MS });
  } catch (checked) {
    // 편집기 오류로 감싸여도 사람이 브라우저를 넘겨받아 멈췄으면 중계가 다시 거절하므로 여기서 찾는다
    if (
      checked instanceof ToolError &&
      (checked.code === "NAVER_BLOG_LOGIN_REQUIRED" ||
        checked.handoff?.need === "human_browser")
    )
      return checked;
  }
  const screen = unexpectedScreen(error);
  if (screen) return new ToolError("NAVER_BLOG_PAGE_CHANGED", null, screen);
  if (
    error instanceof EditorError &&
    error.code === "editor_failed" &&
    error.message !== ABORTED &&
    hasDiagnosis(error.extra.diagnosis)
  )
    return new ToolError("NAVER_BLOG_EDITOR_CHANGED");
  return new ToolError("NAVER_BLOG_UNAVAILABLE");
}

/**
 * 그 블로그의 잠금을 살아 있는 작업이 쥐고 있으면 `NAVER_BLOG_BUSY` 다. 잠금을 만들거나 지우지 않는다.
 * 읽기 도구가 저장 작업과 같은 편집기를 함께 쓰지 않게 탭을 열기 전에 부른다.
 */
export async function assertIdle(dir: string, blogId: string) {
  const lock = await readLock(lockFile(dir, blogId));
  if (!lock) return;
  const holder =
    lock.jobId && JOB_ID_PATTERN.test(lock.jobId)
      ? await readState(dir, lock.jobId)
      : null;
  if (jobAlive(holder, lock.createdAt)) throw new ToolError("NAVER_BLOG_BUSY");
}

/**
 * 사람에게 넘기며 남긴 탭이다. 이 MCP 서버 프로세스의 메모리에만 있다.
 * 다음 읽기가 새 탭을 열기 전에 모두 닫는다. 다음 호출은 「다 했어요」 뒤의 새 turn 에서 오므로 사람의 일은 끝났다고 본다.
 * 프로세스가 다시 뜨면 목록이 사라지고, 그 탭은 사람이 닫을 때까지 남는다.
 */
const leftTabs = new Set<string>();

/** 테스트가 앞 테스트의 남긴 탭을 지운다. */
export function forgetLeftTabs() {
  leftTabs.clear();
}

/** 앞서 남긴 탭을 닫는다. 닫지 못해도 읽기는 잇는다. 사람이 이미 닫은 탭일 수 있다. */
async function closeLeftTabs(cdpUrl: string) {
  const tabs = [...leftTabs];
  leftTabs.clear();
  for (const id of tabs) await closeTab(cdpUrl, id).catch(() => {});
}

/**
 * 편집기 흔적이 끝까지 없던 화면에서 멈춘 실패면 그 화면의 구조 종류를, 아니면 `null` 을 준다.
 * 열기가 `unexpected_page` 와 `screen` 으로 알린다. 종류는 진단 필터를 거친 정해진 값뿐이다.
 */
function unexpectedScreen(error: unknown): ScreenKind | null {
  if (!(error instanceof EditorError) || error.code !== "editor_failed")
    return null;
  const diagnostics = filterOpenDiagnostics(error.extra.open_diagnostics);
  if (diagnostics?.last.reason !== "unexpected_page") return null;
  return diagnostics.last.screen ?? "blank";
}

/**
 * 그 블로그의 글쓰기 화면을 새 탭에 열고 `work` 를 돌린 뒤 탭을 닫는다. `tool` 은 실패 진단 줄에 싣는 도구 이름이다.
 * 같은 블로그에 돌고 있는 저장 작업이 있으면 탭을 열지 않고 `NAVER_BLOG_BUSY` 다.
 * 「작성 중인 글이 있습니다」 알림은 닫지 않고 `notice` 로 알린다. 닫으면 사용자가 쓰던 자동저장본이 버려질 수 있다.
 * 읽기는 잠금을 잡지 않는다. 읽는 동안 시작한 저장 작업은 자기 탭의 화면을 따로 대조한다.
 * 탭이 로그인 화면으로 넘어가면 그 탭을 남기고 `login` 넘기기로 끝난다. 편집기가 없는 화면이라 남겨도 글이 실린 편집기가 남지 않는다.
 * 비밀번호 칸도 편집기 흔적도 없는 예상 밖 화면은 넘기지 않는다(로그인만 넘긴다, 사용자 결정 2026-11-12 과 2026-12-05). 탭을 닫고 화면 종류를 담은 `NAVER_BLOG_PAGE_CHANGED` 다.
 * 그 밖의 실패는 지금처럼 탭을 먼저 닫은 뒤 까닭을 가린다.
 */
export async function withWriteTab<T>(
  env: Env,
  tool: string,
  options: ReadOptions,
  work: (page: EditorPage, blogId: string, notice: boolean) => Promise<T>,
): Promise<T> {
  const { cdpUrl, blogId } = readConnection(env);
  await assertIdle(await openJobDir(env), blogId);
  const { limitMs = READ_LIMIT_MS, ...times } = options;
  const controller = new AbortController();
  const limit = setTimeout(() => controller.abort(), limitMs);
  let tab: Awaited<ReturnType<typeof openWriteTab>> | null = null;
  let keep = false;
  try {
    await closeLeftTabs(cdpUrl);
    try {
      tab = await openWriteTab(cdpUrl, blogId, {
        ...times,
        signal: controller.signal,
      });
      await tab.page.observeAutosaveRequests();
      const opened = await open(tab.page, { keepDraftNotice: true });
      return await work(tab.page, blogId, opened === "draft_notice");
    } catch (error) {
      if (
        tab &&
        error instanceof EditorError &&
        error.code === "login_required"
      ) {
        keep = true;
        leftTabs.add(tab.targetId);
        throw new ToolError("NAVER_BLOG_LOGIN_REQUIRED", {
          need: "login",
          tab: tab.targetId,
        });
      }
      // 사람이 브라우저를 넘겨받았다. 그 탭은 사람의 것이라 닫지 않고 남긴다(닫기도 거절된다)
      if (
        tab &&
        error instanceof ToolError &&
        error.handoff?.need === "human_browser"
      ) {
        keep = true;
        leftTabs.add(tab.targetId);
        throw new ToolError(error.code, {
          need: "human_browser",
          tab: tab.targetId,
        });
      }
      throw error;
    } finally {
      clearTimeout(limit);
      if (tab) {
        tab.page.close();
        if (!keep) await closeTab(cdpUrl, tab.targetId).catch(() => {});
      }
    }
  } catch (error) {
    throw await toolErrorOf(env, tool, error);
  }
}

/**
 * 글쓰기 화면을 연 뒤 늦게 뜬 알림을 읽기 전에 처리하고, 「작성 중인 글」 알림이 떠 있는지 돌려준다.
 * 열 때 이미 그 알림을 봤으면(`notice`) 더 누르지 않고 그대로 알린다.
 */
export async function settleBeforeRead(
  page: EditorPage,
  notice: boolean,
  { screenNeeded = true } = {},
) {
  if (notice) return true;
  return (await settleReadPopup(page, { screenNeeded })) === "draft_notice";
}

/** 목록에 싣는 제목의 최대 글자 수. */
const TITLE_MAX = 200;

/**
 * 임시저장 글의 번호와 제목, 고친 시각을 목록 차례대로 돌려준다. 편집기에 글을 불러오지 않는다.
 * 「작성 중인 글」 알림이 떠 있어도 목록 응답은 받을 수 있어 그대로 읽는다. 늦게 뜬 도움말 알림은 닫고, 닫을 수 없는 알림이 남아도 읽는다.
 */
export function listDrafts(env: Env, options: ReadOptions = {}) {
  return withWriteTab(
    env,
    "list_drafts",
    options,
    async (page, blogId, notice) => {
      // 목록은 화면이 아니라 응답으로 읽어서 닫을 수 없는 알림이 떠 있어도 읽는다.
      await settleBeforeRead(page, notice, { screenNeeded: false });
      const drafts = (await tempDrafts(page, blogId)).map((draft) => ({
        ...draft,
        title: [...draft.title].slice(0, TITLE_MAX).join(""),
      }));
      return {
        count: drafts.length,
        drafts,
        autosave_requests: page.autosaveRequests,
      };
    },
  );
}

/**
 * 읽기 앞뒤의 임시저장 목록을 견준 결과. 읽는 동안 네이버 자동저장이 목록을 바꿨는지 알리는 관측값이다.
 * 탭을 닫은 뒤의 자동저장과 목록에 보이지 않는 편집기 상태는 담지 못한다. 뒤 목록을 읽지 못하면 `null` 이다.
 */
export function autosaveCheck(
  before: TempList,
  after: TempList | null,
  draftId: string,
) {
  if (!after) return null;
  const savedAt = (list: TempList) =>
    list.drafts.find((draft) => draft.draft_id === draftId)?.saved_at ?? null;
  const found = after.drafts.some((draft) => draft.draft_id === draftId);
  const check = {
    count_before: before.count,
    count_after: after.count,
    saved_at_before: savedAt(before),
    saved_at_after: savedAt(after),
  };
  return {
    ...check,
    changed:
      !found ||
      check.count_before !== check.count_after ||
      check.saved_at_before !== check.saved_at_after
        ? true
        : check.saved_at_before === null && check.saved_at_after === null
          ? null
          : false,
  };
}

/**
 * 승인 뒤 임시저장 글 하나를 편집기에 불러와 제목, 카테고리, 태그, 본문을 읽는다.
 * 저장 단추는 누르지 않지만 불러오면서 네이버 자동저장이 발생할 수 있어 WRITE 도구다.
 * 본문은 한 줄이 한 문단이고, 글이 아닌 구성요소는 `[기존 사진 1]` 같은 줄이다.
 * `revision` 은 그 네 칸의 지문이다. 별도로 읽는 사진 메타데이터는 지문에 넣지 않는다.
 * 「작성 중인 글」 알림이 떠 있거나 새 탭의 편집기에 글이 남아 있으면 불러오지 않고 `NAVER_BLOG_EDITOR_IN_USE` 다.
 * 읽기 앞뒤의 목록을 견준 `autosave_check` 를 함께 돌려준다.
 */
export function readDraft(
  env: Env,
  draftId: string,
  options: ReadOptions = {},
) {
  return withWriteTab(
    env,
    "read_draft",
    options,
    async (page, blogId, notice) => {
      if (await settleBeforeRead(page, notice))
        throw new ToolError("NAVER_BLOG_EDITOR_IN_USE");
      const before = await tempList(page, blogId);
      if (!before.drafts.some((draft) => draft.draft_id === draftId))
        throw new ToolError("NAVER_BLOG_DRAFT_NOT_FOUND");
      await assertEmptyEditor(page, before.drafts);
      await loadDraft(page, blogId, draftId, before.drafts);
      let content;
      let photos;
      try {
        const document = await editorDocument(page);
        content = documentToDraft(document);
        photos = documentPhotos(document);
      } catch (error) {
        if (error instanceof DocumentShapeError)
          throw page.fail("editor_failed", error.message);
        throw error;
      }
      const { category, tags } = await readSettings(page);
      const draft = {
        title: content.title,
        category,
        tags,
        body: content.body,
      };
      const after = await tempList(page, blogId).catch(() => null);
      return {
        draft_id: draftId,
        revision: draftRevision(draft),
        ...draft,
        ...photos,
        autosave_check: autosaveCheck(before, after, draftId),
        autosave_requests: page.autosaveRequests,
      };
    },
  );
}
