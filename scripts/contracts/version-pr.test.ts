import assert from "node:assert/strict";
import { test } from "node:test";
import { selectVersionPr, type ListedPull } from "./version-pr.ts";

const owner = "jon890";
const login = "contract-bot[bot]";

function pull(partial: Partial<ListedPull> & Pick<ListedPull, "number">): ListedPull {
  return {
    author: { login },
    headRepositoryOwner: { login: owner },
    isCrossRepository: false,
    ...partial,
  };
}

test("이 저장소 브랜치와 봇 작성자가 맞는 PR 만 고른다", () => {
  const pulls = [
    pull({ number: 9, headRepositoryOwner: { login: "other" }, isCrossRepository: true }),
    pull({ number: 8, author: { login: "person" } }),
    pull({ number: 7 }),
  ];
  assert.equal(selectVersionPr(pulls, owner, login), 7);
});

test("다른 저장소의 같은 이름 브랜치는 버전 PR 로 세지 않는다", () => {
  const pulls = [pull({ number: 4, headRepositoryOwner: { login: "other" }, isCrossRepository: true })];
  assert.equal(selectVersionPr(pulls, owner, login), null);
});
