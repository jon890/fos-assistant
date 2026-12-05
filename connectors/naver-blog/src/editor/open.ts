import { fieldCandidates } from "./fields.ts";
import {
  filterOpenDiagnostics,
  type OpenDiagnostics,
  type OpenReason,
} from "./open-diagnostics.ts";
import {
  blockingPopup,
  clearProgress,
  dismissPopup,
  type EditorPage,
  requireClearScreen,
  TITLE_SELECTOR,
} from "./page.ts";

const OPEN_TRIES = 40;

/**
 * 원문 없이 최상위 문서와 프레임의 구조만 살핀다. 실행 문맥은 바꾸지 않는다.
 * 화면 종류는 사이트 주소나 문서 제목이 아니라 어느 사이트에나 있는 구조로 나눈다.
 * 보이는 비밀번호 칸이 있으면 로그인, 글을 쓸 수 있는 칸이나 편집기 흔적이 있으면 편집기, 둘 다 없으면 그 밖의 화면이다.
 * 그 밖의 화면은 보이는 입력 칸과 글자가 있는지로만 모양을 나눠(`screen`) 오류에 담는다. 화면 글은 읽지 않는다.
 */
export async function probe(page: EditorPage, attempts: number) {
  const last = await page.js(`(() => {
  const openProbe = true;
  ${fieldCandidates(TITLE_SELECTOR, true)}
  const frames = document.querySelectorAll('iframe, frame');
  const docs = [document];
  let frameCandidates = 0;
  for (const frame of [...frames].slice(0, 100)) {
    try {
      const doc = frame.contentDocument;
      if (!doc) continue;
      docs.push(doc);
      frameCandidates += doc.querySelectorAll(${JSON.stringify(TITLE_SELECTOR)}).length;
    } catch { /* 다른 출처의 프레임은 읽지 않는다. */ }
  }
  // 조상까지 투명하거나 숨은 칸은 보이지 않는 것으로 친다. 제목 칸 판정(fieldCandidates)과 같은 기준이다.
  const shown = e => { const r = e.getBoundingClientRect();
    return r.width > 0 && r.height > 0 &&
      e.checkVisibility({opacityProperty: true, visibilityProperty: true, contentVisibilityAuto: true}); };
  const password = docs.some(d => [...d.querySelectorAll('input[type=password]')].slice(0, 20).some(shown));
  const writable = docs.some(d => !!d.querySelector('[contenteditable]:not([contenteditable=false])'));
  const page = password ? "login" :
    nodes.length || frameCandidates || writable || editors.length || inputFrames.length ? "editor" : "other";
  // 예상 밖 화면의 모양. 글의 내용은 읽지 않고 보이는 입력 칸이 있는지와 글자가 있는지만 본다.
  const fields = page === "other" && docs.some(d =>
    [...d.querySelectorAll('input:not([type=hidden]):not([type=password]), textarea, select')].slice(0, 50).some(shown));
  const screen = page !== "other" ? undefined : fields ? "form" :
    (document.body?.innerText ?? "").trim().length ? "notice" : "blank";
  const reason = page === "login" ? "login_required" :
    page !== "editor" ? "page_loading" : nodes.length > 100 || prepared.length > 1 ? "title_ambiguous" :
    !nodes.length ? (frameCandidates ? "frame_only" : "title_missing") : !el ? "title_unready" : "ready";
  return {reason, page, screen, document_state: document.readyState,
    page_focused: document.hasFocus(), page_visible: document.visibilityState === "visible",
    candidates: nodes.length, prepared: prepared.length,
    sized: candidates.filter(c => c.sized).length, editable: candidates.filter(c => c.editable).length,
    visible: candidates.filter(c => c.visible).length, frames: frames.length, frame_candidates: frameCandidates,
    editors: editors.length, input_frames: inputFrames.length, buffer_ready: bufferReady};
})()`);
  return filterOpenDiagnostics({ attempts, last })!;
}

/** 새 탭의 유일한 준비 제목을 기다리고 읽기 경로의 작성 중인 글 알림은 보존한다. */
export async function open(page: EditorPage, { keepDraftNotice = false } = {}) {
  const interval = page.times.openSeconds / OPEN_TRIES;
  let diagnostics: OpenDiagnostics;
  const fail = (
    code: "login_required" | "editor_failed",
    message: string,
    reason?: OpenReason,
  ) => {
    if (reason) diagnostics.last.reason = reason;
    return page.fail(code, message, { open_diagnostics: diagnostics });
  };
  for (let i = 0; i < OPEN_TRIES; i++) {
    await page.sleep(interval);
    diagnostics = await probe(page, i + 1);
    if (diagnostics.last.reason === "login_required")
      throw fail("login_required", "로그인 화면으로 넘어갔다");
    if (diagnostics.last.page !== "editor") continue;

    // 제목이 없거나 숨겨져 있어도 읽기 경로의 복구 알림을 먼저 보존한다.
    let note = await blockingPopup(page);
    if (
      note.includes("작성 중인 글이 있습니다") &&
      note.includes("이어서 작성하시겠습니까")
    ) {
      if (keepDraftNotice) return "draft_notice";
      if (!(await dismissPopup(page, "취소")))
        throw fail(
          "editor_failed",
          "작성 중인 글 알림을 닫지 못했다",
          "draft_notice",
        );
      note = await requireClearScreen(page);
    }
    if (note) throw fail("editor_failed", "알림이 떠 있어 멈춘다", "popup");
    // 알림을 처리하는 동안 교체된 필드를 다시 판정한다.
    diagnostics = await probe(page, i + 1);
    if (diagnostics.last.reason === "login_required")
      throw fail("login_required", "로그인 화면으로 넘어갔다");
    if (diagnostics.last.reason !== "ready") continue;
    await clearProgress(page);
    return "ready";
  }
  // 끝까지 편집기 흔적이 없으면 편집기가 실리지 않은 예상 밖 화면이다. 읽기 도구가 화면 모양을 담은 오류로 알린다.
  if (diagnostics!.last.page === "other")
    throw fail(
      "editor_failed",
      "글쓰기 화면이 아닌 화면에서 멈췄다",
      "unexpected_page",
    );
  throw fail("editor_failed", "글쓰기 화면이 뜨지 않았다");
}
