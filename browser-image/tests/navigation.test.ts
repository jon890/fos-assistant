import assert from "node:assert/strict";
import test from "node:test";
import { errors, type Response } from "playwright-core";
import {
  guardedNavigationFailure,
  navigateDocument,
} from "../service/navigation.ts";
import { DeadlineExceeded } from "../service/operations.ts";
import { ScreenFailure } from "../service/sites.ts";

const URL = "https://example.com/";

test("이동을 감시하다 차단했거나 이전 주소가 응답한 뒤 실패했으면 재시도를 허용하지 않는다", () => {
  const failure = new ScreenFailure("navigation_retryable");
  assert.equal(
    guardedNavigationFailure(1, false, failure).code,
    "blocked_site",
  );
  assert.equal(
    guardedNavigationFailure(0, true, failure).code,
    "page_unreachable",
  );
  assert.equal(guardedNavigationFailure(0, false, failure), failure);
});

test("연결이 거부되면 브라우저가 확인한 일시 접속 오류를 돌려준다", async () => {
  const page = {
    goto: async () => {
      throw new Error(`page.goto: net::ERR_CONNECTION_REFUSED at ${URL}`);
    },
  };

  await assert.rejects(
    navigateDocument(page, URL, 1000, new AbortController().signal),
    {
      code: "navigation_retryable",
    },
  );
});

test("접근 거절이나 호출 제한을 응답한 화면은 읽을 수 있는 거절로 구분한다", async () => {
  for (const status of [403, 429]) {
    const page = { goto: async () => ({ status: () => status }) as Response };
    await assert.rejects(
      navigateDocument(page, URL, 1000, new AbortController().signal),
      {
        code: "site_refused_screen",
      },
    );
  }
});

test("법적 제한으로 접근할 수 없는 응답에서는 화면을 읽으라고 안내하지 않는다", async () => {
  const page = { goto: async () => ({ status: () => 451 }) as Response };
  await assert.rejects(
    navigateDocument(page, URL, 1000, new AbortController().signal),
    {
      code: "site_refused",
    },
  );
});

test("인증서 오류와 응답 여부를 모르는 시간 초과는 재시도 가능한 접속 오류로 분류하지 않는다", async () => {
  for (const error of [
    new Error(`page.goto: net::ERR_CERT_AUTHORITY_INVALID at ${URL}`),
    new Error(`page.goto: net::ERR_CONNECTION_RESET at ${URL}`),
    new errors.TimeoutError(`page.goto: Timeout while navigating to ${URL}`),
  ]) {
    const page = {
      goto: async () => {
        throw error;
      },
    };
    await assert.rejects(
      navigateDocument(page, URL, 1000, new AbortController().signal),
      {
        code: "page_unreachable",
      },
    );
  }
});

test("호출 마감을 넘겼으면 접속 오류보다 마감 결과를 먼저 돌려준다", async () => {
  const page = {
    goto: async () => {
      throw new Error(`page.goto: net::ERR_CONNECTION_REFUSED at ${URL}`);
    },
  };

  await assert.rejects(
    navigateDocument(page, URL, 1000, AbortSignal.abort()),
    DeadlineExceeded,
  );
});
