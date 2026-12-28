// 다른 렌더러에서 도는 끼워진 화면까지 이은 프레임 트리를 만든다. 최상위 세션의 Page.getFrameTree 는 같은 렌더러의 화면만 준다.
// 사이트가 출처마다 렌더러를 나누라고 알리면(Origin-Agent-Cluster) 등록 도메인이 같은 화면도 따로 돈다.
// 읽기(frames.ts)와 로그인 요약(login-page.ts)이 이 트리를 함께 쓴다. 한쪽만 보면 로그인 화면인지 보지 못한 화면의 단추를 비서에게 연다.

import type { CDPSession, Frame, Page, Protocol } from "playwright-core";
import { within } from "./photo-check.ts";

export interface Tree {
  frame: Protocol.Page.Frame;
  childFrames?: Tree[];
  /** 이 화면을 읽고 다루는 세션이다. */
  session: CDPSession;
  /** 다른 렌더러의 화면이면 그 화면의 세션이다. */
  own?: CDPSession;
}

/** 트리에 잇지 않은 다른 렌더러의 화면이다. */
export interface Apart {
  id: string;
  /** 이 화면을 끼운 화면의 번호다. */
  parent: string;
  url: string;
  why: "other_site" | "loading" | "unsupported";
}

export const hostOf = (url: string) => {
  try {
    const parsed = new URL(url);
    return parsed.protocol === "https:" ? parsed.hostname : "";
  } catch {
    return "";
  }
};

/** 최상위 화면과 등록 도메인이 같은 https 화면인가. 등록 도메인은 Chromium 이 프레임마다 알린 값이다. */
export function sameSite(
  top: { frame: Protocol.Page.Frame },
  child: { frame: Protocol.Page.Frame },
): boolean {
  const host = hostOf(child.frame.url);
  return (
    host !== "" &&
    (host === hostOf(top.frame.url) ||
      (!!child.frame.domainAndRegistry &&
        child.frame.domainAndRegistry === top.frame.domainAndRegistry))
  );
}

/** 붙기 전에 주소만으로 고른 같은 사이트의 후보인가. 붙은 뒤 {@link sameSite} 로 다시 본다. */
export function nearby(top: Protocol.Page.Frame, url: string): boolean {
  const host = hostOf(url);
  const domain = top.domainAndRegistry;
  return (
    host !== "" &&
    (host === hostOf(top.url) ||
      (!!domain && (host === domain || host.endsWith("." + domain))))
  );
}

/** 한 세션이 본 트리다. */
export const treeIn = (
  session: CDPSession,
  { frame, childFrames }: Protocol.Page.FrameTree,
): Tree => ({
  frame,
  session,
  childFrames: childFrames?.map((child) => treeIn(session, child)),
});

// 다른 렌더러의 화면에 붙은 세션이다. 화면이 있는 동안 다시 써서 읽을 때마다 세션이 쌓이지 않게 한다
const sessions = new WeakMap<Frame, CDPSession>();

/** 그 화면만의 렌더러에 붙어 그 세션이 본 트리를 준다. 부모와 같은 렌더러이거나 붙지 못하거나 답이 없으면 던진다. */
async function attach(frame: Frame): Promise<Tree> {
  const read = async (own: CDPSession): Promise<Tree> => {
    // 멈춘 렌더러의 명령은 최상위 세션을 떼도 끝나지 않는다. 명령마다 기다림을 끊는다
    const session = {
      send: (...command: Parameters<CDPSession["send"]>) =>
        within(own.send(...command)),
    } as CDPSession;
    const { frameTree } = await session.send("Page.getFrameTree");
    return { ...treeIn(session, frameTree), own };
  };
  const known = sessions.get(frame);
  if (known)
    try {
      return await read(known);
    } catch (error) {
      sessions.delete(frame);
      void known.detach().catch(() => {});
      if ((error as Error).message === "timeout") throw error;
    }
  const own = await within(frame.page().context().newCDPSession(frame));
  sessions.set(frame, own);
  return read(own);
}

/**
 * 그 문서의 출처다. `sandbox` 로 출처를 버린 화면(opaque)은 사이트가 스스로 믿지 않는 화면이라 등록 도메인이 같아도 읽지 않는다.
 * 주소와 다르면(moved) 트리를 본 뒤에 다른 문서로 바뀌었다. origin 은 격리된 실행 공간에서 읽은 `self.origin` 이다.
 */
export const originOf = (
  url: string,
  origin: unknown,
): "kept" | "opaque" | "moved" =>
  origin === "null"
    ? "opaque"
    : origin === new URL(url).origin
      ? "kept"
      : "moved";

/**
 * 최상위 세션이 본 트리에 다른 렌더러의 화면을 잇는다. 등록 도메인이 같은 화면에만 붙는다. 나머지는 읽지 않고 apart 로 알린다.
 * 출처를 버린 화면인지는 읽는 쪽이 {@link originOf} 으로 본다.
 */
export async function wholeTree(
  page: Page,
  session: CDPSession,
  top: Protocol.Page.FrameTree,
): Promise<{ tree: Tree; apart: Apart[] }> {
  const tree = treeIn(session, top);
  const apart: Apart[] = [];
  const frames = page.frames().slice(1);
  if (!frames.length) return { tree, apart };
  const nodes = new Map<string, Tree>();
  const note = (at: Tree) => {
    nodes.set(at.frame.id, at);
    at.childFrames?.forEach(note);
  };
  note(tree);
  const { targetInfos } = await session.send("Target.getTargets");
  let left = targetInfos.filter(
    ({ type, targetId }) => type === "iframe" && !nodes.has(targetId),
  );
  if (!left.length) return { tree, apart };
  const opened = (
    await Promise.all(
      frames
        .filter((frame) => nearby(top.frame, frame.url()))
        .map((frame) => attach(frame).catch(() => null)),
    )
  ).filter((each) => each !== null);
  const at = (id: string) => opened.findIndex(({ frame }) => frame.id === id);
  // 로그인 요약과 읽기가 같은 차례로 앞의 몇 개를 고르게 한다
  left.sort((a, b) => at(a.targetId) - at(b.targetId));
  // 두 겹이면 부모를 먼저 이어야 자식을 이을 수 있다. 잇지 않은 화면의 안은 보지 않는다
  for (let before = -1; left.length !== before;) {
    before = left.length;
    left = left.filter(({ targetId: id, url, parentFrameId }) => {
      const parent = nodes.get(parentFrameId ?? top.frame.id);
      if (!parent) return true;
      const own = opened[at(id)];
      if (own && sameSite(tree, own)) {
        (parent.childFrames ??= []).push(own);
        note(own);
        return false;
      }
      let why: Apart["why"] = "other_site";
      // 열지 못한 화면은 붙어 보면 주소가 오류 화면의 것이다
      if (own && !own.frame.url) why = "loading";
      else if (own && !hostOf(own.frame.url)) why = "unsupported";
      else if (!own && nearby(top.frame, url)) why = "loading";
      else if (!own && !hostOf(url)) why = "unsupported";
      apart.push({ id, parent: parent.frame.id, url, why });
      return false;
    });
  }
  return { tree, apart };
}
