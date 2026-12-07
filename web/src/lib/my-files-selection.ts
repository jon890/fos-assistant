// 「내 파일」 골라 지우기의 순수 함수다(스펙 workspace REQ25, DECISION35, DECISION45).
// `web/test/unit/my-files-selection.test.ts` 가 `node --test` 로 직접 읽으므로 import 는 상대 경로만 쓴다.

/** 한 번에 고를 수 있는 파일 수다. 여러 개 지우기 API 가 받는 서로 다른 번호의 상한과 같다. */
export const SELECTION_LIMIT = 100;

/** 고른 번호다. 고른 차례를 지킨다. */
export type Selection = readonly number[];

/** 고르기를 바꾼 결과다. `limited` 는 상한에 닿아 고르려던 것을 다 고르지 못했다는 뜻이다. */
export type SelectionChange = { selected: Selection; limited: boolean };

/** 하나를 고르거나 푼다. 이미 상한만큼 골랐으면 더 고르지 않는다. */
export function toggle(selected: Selection, id: number): SelectionChange {
  if (selected.includes(id))
    return {
      selected: selected.filter((value) => value !== id),
      limited: false,
    };
  if (selected.length >= SELECTION_LIMIT) return { selected, limited: true };
  return { selected: [...selected, id], limited: false };
}

/**
 * 날짜 구분 하나를 모두 고른다. 이미 고른 것은 그대로 두고, 그 구분의 불러온 파일을 앞에서부터 남은 자리만큼 고른다.
 * 남은 자리가 모자라 다 고르지 못하면 `limited` 다.
 */
export function selectGroup(
  selected: Selection,
  group: readonly number[],
): SelectionChange {
  const room = SELECTION_LIMIT - selected.length;
  const missing = group.filter((id) => !selected.includes(id));
  const added = missing.slice(0, Math.max(room, 0));
  return {
    selected: [...selected, ...added],
    limited: added.length < missing.length,
  };
}

/** 날짜 구분 하나의 고른 것을 모두 푼다. */
export function clearGroup(
  selected: Selection,
  group: readonly number[],
): Selection {
  return selected.filter((id) => !group.includes(id));
}

/** 그 날짜 구분을 모두 골랐는가. 다 골랐으면 「모두 풀기」 를 보인다. */
export function allSelected(
  selected: Selection,
  group: readonly number[],
): boolean {
  return group.length > 0 && group.every((id) => selected.includes(id));
}

/** 여러 개 지우기의 결과를 반영한다. 지운 것은 빼고 지우지 못한 것은 고른 채 둔다. */
export function afterBulkDelete(
  selected: Selection,
  deleted: readonly number[],
): Selection {
  return selected.filter((id) => !deleted.includes(id));
}
