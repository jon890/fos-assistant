import { expect, test } from "bun:test";
import { readKakaopaySecuritiesUrls } from "./kakaopay-securities.ts";

const page = (count: number, ids: string[]) => ({
  ok: true,
  status: 200,
  text: JSON.stringify({
    count,
    results: ids.map((addressKey) => ({ addressKey })),
  }),
});

test("공식 목록의 공고를 마지막 쪽까지 읽는다", async () => {
  const pages = [page(3, ["a1", "b2"]), page(3, ["c3"])];
  expect(await readKakaopaySecuritiesUrls(async (n) => pages[n - 1])).toEqual([
    "https://career.kakaopaysec.com/job_posting/a1",
    "https://career.kakaopaysec.com/job_posting/b2",
    "https://career.kakaopaysec.com/job_posting/c3",
  ]);
});

test("목록이 404 이거나 중간에 끊기면 공고 0건으로 보지 않고 실패로 알린다", async () => {
  await expect(
    readKakaopaySecuritiesUrls(async () => ({
      ok: false,
      status: 404,
      text: "",
    })),
  ).rejects.toThrow("HTTP 404");
  const pages = [page(3, ["a1", "b2"]), page(3, [])];
  await expect(
    readKakaopaySecuritiesUrls(async (n) => pages[n - 1]),
  ).rejects.toThrow("전체 3건 가운데 2건만 왔다");
});

test("공고 주소를 만들 칸이 없는 항목이 있으면 0건으로 보지 않고 실패로 알린다", async () => {
  await expect(
    readKakaopaySecuritiesUrls(async () => ({
      ok: true,
      status: 200,
      text: JSON.stringify({ count: 1, results: [{}] }),
    })),
  ).rejects.toThrow("꼴이 다르다");
});
