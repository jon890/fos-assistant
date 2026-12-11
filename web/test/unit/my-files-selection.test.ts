import assert from "node:assert/strict";
import { test } from "node:test";
import {
  afterBulkDelete,
  allSelected,
  clearGroup,
  selectGroup,
  SELECTION_LIMIT,
  toggle,
} from "../../src/lib/my-files-selection.ts";

const range = (from: number, count: number) =>
  Array.from({ length: count }, (_, index) => from + index);

test("하나씩 고르다 100개를 넘으려 하면 더 고르지 않고 상한에 닿았다고 알린다", () => {
  const full = range(1, SELECTION_LIMIT);
  const result = toggle(full, 1000);
  assert.equal(result.limited, true);
  assert.deepEqual(result.selected, full);
  // 고른 것을 푸는 것은 상한과 상관없이 된다.
  assert.equal(toggle(full, 1).selected.length, SELECTION_LIMIT - 1);
});

test("하나를 누르면 고르고 다시 누르면 푼다", () => {
  const picked = toggle([], 5);
  assert.deepEqual(picked, { selected: [5], limited: false });
  assert.deepEqual(toggle(picked.selected, 5).selected, []);
});

test("120장이 든 날짜 구분의 모두 고르기는 앞의 100장을 고르고 상한 안내를 낸다", () => {
  const group = range(1, 120);
  const result = selectGroup([], group);
  assert.deepEqual(result.selected, range(1, 100));
  assert.equal(result.limited, true);
  assert.equal(allSelected(result.selected, group), false);
});

test("모두 고르기는 이미 고른 것을 그대로 두고 남은 자리만큼만 앞에서부터 더 고른다", () => {
  const before = range(500, 95);
  const group = [1, 2, 500, 3, 4, 5, 6, 7];
  const result = selectGroup(before, group);
  // 500 은 이미 골랐다. 남은 자리 5개만큼 1, 2, 3, 4, 5 를 더 고르고 6, 7 은 고르지 못한다.
  assert.deepEqual(result.selected, [...before, 1, 2, 3, 4, 5]);
  assert.equal(result.selected.length, SELECTION_LIMIT);
  assert.equal(result.limited, true);
});

test("날짜 구분을 모두 고르면 모두 풀기 대상이 되고 모두 풀기는 그 구분만 푼다", () => {
  const group = [1, 2, 3];
  const result = selectGroup([9], group);
  assert.equal(result.limited, false);
  assert.equal(allSelected(result.selected, group), true);
  assert.deepEqual(clearGroup(result.selected, group), [9]);
  assert.equal(allSelected([], []), false);
});

test("여러 개 지우기 뒤에는 지운 것만 빠지고 지우지 못한 것은 고른 채 남는다", () => {
  assert.deepEqual(afterBulkDelete([1, 2, 3, 4, 5], [1, 3, 5]), [2, 4]);
});
