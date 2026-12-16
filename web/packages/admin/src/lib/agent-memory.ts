import type { components } from "@fos/shared/contracts/control-plane";
/** 에이전트가 받는 Memory 영역의 관리 화면 값이다. 칸의 뜻은 `docs/features/memory/memory/README.md` 가 갖는다. */

export type AgentMemoryCollection =
  components["schemas"]["AgentMemoryCollectionView"];

export type AgentMemoryChange = components["schemas"]["AgentMemoryChangeView"];

export type AgentMemorySetting =
  components["schemas"]["AgentMemorySettingView"];

/** 관리자가 고르는 중인 값이다. 영역의 key 마다 받음을 갖는다. */
export type AgentMemoryDraft = Record<string, { granted: boolean }>;

export function draftOf(setting: AgentMemorySetting): AgentMemoryDraft {
  return Object.fromEntries(
    setting.collections.map((collection) => [
      collection.key,
      { granted: collection.granted },
    ]),
  );
}

/** 저장 요청에 보낼 값이다. 받는 영역만 key 순서로 낸다. 떼지 못하는 영역(`fixed`)은 서버가 무시하므로 보내지 않는다. */
export function grantsOf(
  setting: AgentMemorySetting,
  draft: AgentMemoryDraft,
): { collection: string }[] {
  const fixed = new Set(
    setting.collections
      .filter((collection) => collection.fixed)
      .map((collection) => collection.key),
  );
  return Object.keys(draft)
    .sort()
    .filter((key) => !fixed.has(key) && draft[key].granted)
    .map((key) => ({ collection: key }));
}

export function draftChanged(
  setting: AgentMemorySetting,
  draft: AgentMemoryDraft,
): boolean {
  return setting.collections.some(
    (collection) =>
      collection.granted !==
      (draft[collection.key]?.granted ?? collection.granted),
  );
}

/** 지금 고른 값 기준으로 이 영역에서 대화에 실리지 않을 항목이 있으면 알리는 문구다. */
export function missingNotice(
  collection: AgentMemoryCollection,
  row: { granted: boolean },
): string | null {
  return !row.granted && collection.entryCount > 0
    ? `항목 ${collection.entryCount}개가 있지만 받지 않아요.`
    : null;
}

export function countedForLabel(setting: AgentMemorySetting): string {
  return setting.countedFor === "OWNER" && setting.ownerName !== null
    ? `주인(${setting.ownerName})의 기억과 그룹 기억을 셌어요.`
    : "주인이 없어 그룹 기억만 셌어요.";
}

/** 최근 변경 한 줄의 설명이다. `displayName` 은 지금 응답에서 그 영역의 이름이고, 없으면 key 를 넘긴다. */
export function changeLabel(
  change: AgentMemoryChange,
  displayName: string,
): string {
  switch (change.changeType) {
    case "GRANTED":
      return `${displayName} 붙임`;
    case "REVOKED":
      return `${displayName} 뗌`;
  }
}
