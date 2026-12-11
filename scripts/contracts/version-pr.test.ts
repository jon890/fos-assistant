import assert from "node:assert/strict";
import { test } from "node:test";
import { isSameBot, selectVersionPr, type ListedPull } from "./version-pr.ts";

const owner = "jon890";
const login = "contract-bot[bot]";

function pull(
  partial: Partial<ListedPull> & Pick<ListedPull, "number">,
): ListedPull {
  return {
    author: { login },
    headRepositoryOwner: { login: owner },
    isCrossRepository: false,
    ...partial,
  };
}

test("이 저장소 브랜치와 봇 작성자가 맞는 PR 만 고른다", () => {
  const pulls = [
    pull({
      number: 9,
      headRepositoryOwner: { login: "other" },
      isCrossRepository: true,
    }),
    pull({ number: 8, author: { login: "person" } }),
    pull({ number: 7 }),
  ];
  assert.equal(selectVersionPr(pulls, owner, login), 7);
});

test("다른 저장소의 같은 이름 브랜치는 버전 PR 로 세지 않는다", () => {
  const pulls = [
    pull({
      number: 4,
      headRepositoryOwner: { login: "other" },
      isCrossRepository: true,
    }),
  ];
  assert.equal(selectVersionPr(pulls, owner, login), null);
});

test("gh pr list 가 돌려주는 app/<slug> 표기의 봇 PR 도 열린 버전 PR 로 찾는다", () => {
  const pulls = [pull({ number: 1516, author: { login: "app/contract-bot" } })];
  assert.equal(selectVersionPr(pulls, owner, login), 1516);
});

test("다른 App 이나 사람이 연 같은 브랜치 PR 은 버전 PR 로 세지 않는다", () => {
  const pulls = [
    pull({ number: 3, author: { login: "app/other-bot" } }),
    pull({ number: 2, author: { login: "other-bot[bot]" } }),
    pull({ number: 1, author: { login: "contract-bot" } }),
  ];
  assert.equal(selectVersionPr(pulls, owner, login), null);
});

test("봇 표기 비교는 <slug>[bot] 과 app/<slug> 만 같은 봇으로 보고 비어 있는 값은 제외한다", () => {
  assert.equal(isSameBot("contract-bot[bot]", login), true);
  assert.equal(isSameBot("app/contract-bot", login), true);
  assert.equal(isSameBot("app/contract-bot[bot]", login), false);
  assert.equal(isSameBot(undefined, login), false);
  assert.equal(isSameBot("app/", "[bot]"), false);
});
