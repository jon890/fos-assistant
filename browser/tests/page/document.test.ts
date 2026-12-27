import assert from "node:assert/strict";
import test from "node:test";
import {
  checkedDocument,
  documentRequest,
} from "../../service/page/document.ts";

test("검사한 공개 HTTPS 주소의 첫 최상위 GET만 보낸다", () => {
  const url = checkedDocument("https://example.org", { ownedSites: [] });
  const entry = {
    frameId: "top",
    resourceType: "Document",
    requestId: "r",
    request: { method: "GET", url },
  };
  assert.ok(documentRequest(entry, "top", url));
  assert.equal(documentRequest(entry, "child", url), false);
  assert.equal(documentRequest(entry, "top", url + "other"), false);
  for (const bad of [
    "http://example.org",
    "https://user@example.org",
    "https://example.org:3000",
    "https://example.org/#fragment",
  ]) {
    assert.throws(() => checkedDocument(bad, { ownedSites: [] }));
  }
});
