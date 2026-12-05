"use client";

import { useEffect, useState, type FormEvent } from "react";
import { Button } from "@fos/shared/components/ui/button.tsx";
import { Input } from "@fos/shared/components/ui/input.tsx";
import { Label } from "@fos/shared/components/ui/label.tsx";
import {
  fetchAdminBlockedSites,
  setAdminBlockedSites,
  type BlockedSites,
} from "../../lib/browser-api.ts";

/**
 * 관리자가 그룹에 막는 사이트를 더하고 지운다. 더한 사이트와 그 아래 주소는 에이전트가 목록에서도 보지 못하고 읽거나 열거나 누르지 않는다.
 * 이전 서버가 기본 목록을 보내는 동안만 접어서 보인다. 동작은 `docs/features/browser/agent-browser/design.md` 의 「PR4 관리자가 더하는 막는 사이트」 가 갖는다.
 */
export function AdminBlockedSites() {
  const [lists, setLists] = useState<BlockedSites | null>(null);
  const [input, setInput] = useState("");
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    void fetchAdminBlockedSites()
      .then(async (response) =>
        response.ok ? ((await response.json()) as BlockedSites) : null,
      )
      .catch(() => null)
      .then((value) => {
        if (value === null)
          setError("막는 사이트를 읽지 못했어요. 화면을 다시 열어 주세요.");
        else setLists(value);
      });
  }, []);

  async function save(sites: string[]): Promise<boolean> {
    setSaving(true);
    setError(null);
    try {
      const response = await setAdminBlockedSites(sites);
      if (response.ok) {
        setLists((await response.json()) as BlockedSites);
        return true;
      }
      setError(
        response.status === 400
          ? "사이트 주소를 확인해 주세요. example.com 처럼 점이 든 이름만 더할 수 있어요."
          : "목록을 바꾸지 못했어요. 잠시 뒤 다시 해 주세요.",
      );
    } catch {
      setError("요청을 보내지 못했어요. 잠시 뒤 다시 해 주세요.");
    } finally {
      setSaving(false);
    }
    return false;
  }

  async function add(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const site = input.trim();
    if (!lists || site === "") return;
    if (await save([...lists.sites, site])) setInput("");
  }

  return (
    <section
      aria-label="에이전트가 보지 않는 사이트"
      className="mb-4 space-y-2 rounded-md border border-border p-3"
    >
      <h2 className="text-sm font-medium">에이전트가 보지 않는 사이트</h2>
      <p className="text-sm text-muted-foreground">
        더한 사이트와 그 아래 주소는 에이전트가 탭 목록에서도 보지 못하고 읽거나
        열거나 누르지 않아요.
      </p>
      {lists && !lists.readable ? (
        <p role="alert" className="text-sm text-destructive">
          저장한 목록을 읽지 못해 지금은 모든 사이트를 막고 있어요. 사이트를
          다시 더하면 풀려요.
        </p>
      ) : null}
      {lists && lists.sites.length > 0 ? (
        <ul className="space-y-1">
          {lists.sites.map((site) => (
            <li
              key={site}
              className="flex items-center justify-between gap-2 text-sm"
            >
              <span className="break-all">{site}</span>
              <Button
                variant="outline"
                size="xs"
                disabled={saving}
                aria-label={`${site} 지우기`}
                onClick={() =>
                  void save(lists.sites.filter((each) => each !== site))
                }
              >
                지우기
              </Button>
            </li>
          ))}
        </ul>
      ) : lists ? (
        <p className="text-sm text-muted-foreground">더한 사이트가 없어요.</p>
      ) : null}
      <form
        className="flex items-end gap-2"
        onSubmit={(event) => void add(event)}
      >
        <div className="min-w-0 flex-1 space-y-1">
          <Label htmlFor="admin-blocked-site">더할 사이트</Label>
          <Input
            id="admin-blocked-site"
            value={input}
            placeholder="example.com"
            disabled={lists === null || saving}
            onChange={(event) => setInput(event.target.value)}
          />
        </div>
        <Button
          type="submit"
          variant="outline"
          disabled={lists === null || saving || input.trim() === ""}
        >
          더하기
        </Button>
      </form>
      {lists && lists.defaults.length > 0 ? (
        <details className="text-sm text-muted-foreground">
          <summary className="cursor-pointer">기본으로 막는 사이트</summary>
          <p className="mt-1 break-words">{lists.defaults.join(", ")}</p>
        </details>
      ) : null}
      {error ? (
        <p role="alert" className="text-sm text-destructive">
          {error}
        </p>
      ) : null}
    </section>
  );
}
