// 다른 렌더러에서 도는 끼워진 화면까지 이은 프레임 트리를 만든다. 최상위 세션의 Page.getFrameTree 는 같은 렌더러의 화면만 준다.
// 사이트가 출처마다 렌더러를 나누라고 알리면(Origin-Agent-Cluster) 등록 도메인이 같은 화면도 따로 돈다.
// 읽기(frames.ts)와 로그인 요약(login-page.ts)이 이 트리를 함께 쓴다. 한쪽만 보면 로그인 화면인지 보지 못한 화면의 단추를 비서에게 연다.

import { setTimeout as pause } from "node:timers/promises";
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

const TRY_MS = 50;
const TRIES = 20;

/**
 * 그 화면만의 렌더러에 붙어 look 의 답을 준다. 부모와 같은 렌더러면 null 이다. 붙지 못하거나 답이 없으면 던진다.
 */
async function attach<T>(
  frame: Frame,
  look: (own: CDPSession) => Promise<T>,
): Promise<T | null> {
  const known = sessions.get(frame);
  if (known)
    try {
      return await look(known);
    } catch (error) {
      sessions.delete(frame);
      void known.detach().catch(() => {});
      if ((error as Error).message === "timeout") throw error;
    }
  let own: CDPSession;
  try {
    own = await within(frame.page().context().newCDPSession(frame));
  } catch (error) {
    if (/separate CDP session/.test(String(error))) return null;
    throw error;
  }
  sessions.set(frame, own);
  return look(own);
}

async function ownTree(own: CDPSession): Promise<Tree> {
  // 멈춘 렌더러의 명령은 최상위 세션을 떼도 끝나지 않는다. 명령마다 기다림을 끊는다
  const session = {
    send: (...command: Parameters<CDPSession["send"]>) =>
      within(own.send(...command)),
  } as CDPSession;
  const { frameTree } = await session.send("Page.getFrameTree");
  return { ...treeIn(session, frameTree), own };
}

const idsIn = ({ frame, childFrames }: Protocol.Page.FrameTree): string[] => [
  frame.id,
  ...(childFrames ?? []).flatMap(idsIn),
];

/**
 * 이 창에서 세션이 따로인 끼워진 화면을 사이트와 상관없이 모두 준다. 이동을 감시하는 데만 쓰고 안을 읽지 않는다. 하나라도 붙지 못하면
 * 잠시 다시 해 보고 던진다. 이미 붙은 화면이 멈춰 있는 것은 괜찮다. 감시는 브라우저가 켠다.
 */
export async function apartSessions(
  page: Page,
  session: CDPSession,
): Promise<CDPSession[]> {
  const named = async (own: CDPSession) => ({
    own,
    id: (await within(own.send("Target.getTargetInfo"))).targetInfo.targetId,
  });
  for (let left = TRIES; ; left--)
    try {
      const inside = page.frames().slice(1);
      const found = (
        await Promise.all(inside.map((frame) => attach(frame, named)))
      ).filter((each) => each !== null);
      const { targetInfos } = await session.send("Target.getTargets");
      const rest = targetInfos.filter(
        ({ type, targetId }) =>
          type === "iframe" && !found.some(({ id }) => id === targetId),
      );
      // 다른 탭의 화면일 수 있다. 이 창의 화면이 끼웠는지 보고, 확인하지 못하면 이 창의 것으로 본다
      if (rest.length) {
        const trees = await Promise.all(
          [session, ...found.map(({ own }) => own)].map((each) =>
            within(each.send("Page.getFrameTree")),
          ),
        );
        const here = trees.flatMap(({ frameTree }) => idsIn(frameTree));
        if (
          rest.some(({ parentFrameId }) => here.includes(parentFrameId ?? ""))
        )
          throw new Error("missed");
      }
      return found.map(({ own }) => own);
    } catch (error) {
      if (!left || (error as Error).message === "timeout") throw error;
      await pause(TRY_MS);
    }
}

/**
 * 그 문서가 주소의 출처를 그대로 갖는가. `sandbox` 로 출처를 버린 화면은 사이트가 스스로 믿지 않는 화면이라 등록 도메인이 같아도 읽지 않는다.
 * origin 은 격리된 실행 공간에서 읽은 `self.origin` 이다.
 */
export const keepsOrigin = (url: string, origin: unknown): boolean =>
  origin !== "null" && origin === new URL(url).origin;

/**
 * 최상위 세션이 본 트리에 다른 렌더러의 화면을 잇는다. 등록 도메인이 같은 화면에만 붙는다. 나머지는 읽지 않고 apart 로 알린다.
 * 출처를 버린 화면인지는 읽는 쪽이 {@link keepsOrigin} 으로 본다.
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
        .map((frame) => attach(frame, ownTree).catch(() => null)),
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
      if (own && !hostOf(own.frame.url)) why = "unsupported";
      else if (!own && nearby(top.frame, url)) why = "loading";
      else if (!own && !hostOf(url)) why = "unsupported";
      apart.push({ id, parent: parent.frame.id, url, why });
      return false;
    });
  }
  return { tree, apart };
}
