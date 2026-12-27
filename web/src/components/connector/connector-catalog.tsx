"use client";

import Link from "next/link";
import { useRouter } from "next/navigation";
import {
  useCallback,
  useEffect,
  useRef,
  useState,
  type MouseEvent,
} from "react";
import { BrowserSection } from "@/components/connector/browser-section";
import { ConnectorCard } from "@/components/connector/connector-catalog-card";
import { useConnectorExamples } from "@/components/connector/connector-examples";
import { usePluginDisconnect } from "@/components/connector/plugin-disconnect";
import {
  SAVED_LOGINS_TITLE_ID,
  SavedLoginSection,
} from "@/components/connector/saved-login-rows";
import { Button } from "@/components/ui/button";
import { EmptyState } from "@/components/ui/empty-state";
import { Notice } from "@/components/ui/notice";
import { PageFrame } from "@/components/ui/page-frame";
import { ListSkeleton, LoadFailure } from "@/components/ui/page-state";
import { readConnectors, type ConnectorSummary } from "@/lib/connection";
import {
  CONNECTION_FILTERS,
  connectionFilterHref,
  connectRequestText,
  deletedLoginsShown,
  pluginShown,
  savedLoginsShown,
  type ConnectionFilter,
} from "@/lib/connection-filter";
import { PAGE_HEADS } from "@/lib/page-head";
import {
  fetchSavedLogins,
  withGuide,
  type SavedLoginList,
} from "@/lib/saved-logins";
import { sendInChat } from "@/lib/use-cases";
import { cn } from "@/lib/utils";

/** 저장한 로그인 목록을 읽는다. 읽지 못하면 `null` 이다. 플러그인 목록과 따로 실패한다. */
async function readSavedLogins(): Promise<SavedLoginList | null> {
  try {
    const response = await fetchSavedLogins();
    return response.ok ? ((await response.json()) as SavedLoginList) : null;
  } catch {
    return null;
  }
}

/** 등급 구역이다. 순서는 안정, 실험이다(connector-tiers 설계 "PR2 연결 화면"). */
const TIER_SECTIONS = [
  { tier: "stable", title: "안정" },
  { tier: "experimental", title: "실험" },
] as const;

/** 구역 제목의 id 다. 탭이 이 제목으로 스크롤하고 초점을 옮긴다. */
function tierHeadingId(tier: string): string {
  return `connector-tier-${tier}`;
}

/**
 * 등급 구역마다 플러그인을 나눈다. 구역 안은 서비스 이름 순이다(chat-service-connection design 「PR3 연결 관리 화면」,
 * connector-tiers design 「PR2 연결 화면」). 연결한 것과 아닌 것은 필터로 나눠 본다. 항목이 없는 구역은 뺀다.
 */
function tierSections(connectors: ConnectorSummary[]) {
  return TIER_SECTIONS.map(({ tier, title }) => ({
    tier,
    title,
    items: connectors
      .filter(
        (item) => (item.tier === "stable" ? "stable" : "experimental") === tier,
      )
      .sort((a, b) => a.title.localeCompare(b.title, "ko")),
  })).filter((section) => section.items.length > 0);
}

/**
 * 같은 화면의 구역 제목으로 스크롤하고 초점을 옮긴다.
 * 주소의 해시와 질의를 바꾸지 않으려고 기본 이동을 막는다(connector-tiers 설계 DECISION9).
 */
function moveToSection(event: MouseEvent<HTMLAnchorElement>, tier: string) {
  const heading = document.getElementById(tierHeadingId(tier));
  if (!heading) return;
  event.preventDefault();
  heading.scrollIntoView({ block: "start" });
  heading.focus({ preventScroll: true });
}

/** 필터마다 비었을 때의 문구다. */
function emptyText(filter: ConnectionFilter): {
  title: string;
  description: string;
} {
  if (filter === "connected")
    return {
      title: "아직 연결한 서비스가 없어요",
      description: '대화에서 "○○ 연결해 줘" 라고 말하면 연결할 수 있어요.',
    };
  if (filter === "not_connected")
    return {
      title: "더 연결할 서비스가 없어요",
      description: "연결할 수 있는 서비스를 모두 연결했어요.",
    };
  return {
    title: "연결할 수 있는 서비스가 없어요",
    description: "관리자가 서비스를 열면 여기에 나타나요.",
  };
}

/** 목록 위의 「전체」, 「연결함」, 「연결 안 함」 이다. 값은 주소에 남는다(chat-service-connection spec DECISION95). */
function FilterChips({ filter }: { filter: ConnectionFilter }) {
  return (
    <nav aria-label="연결 필터" className="flex flex-wrap gap-x-2 gap-y-3">
      {CONNECTION_FILTERS.map(({ value, label }) => (
        <Link
          key={label}
          href={connectionFilterHref(value)}
          prefetch={false}
          replace
          scroll={false}
          aria-current={value === filter ? "page" : undefined}
          data-testid="connection-filter"
          className={cn(
            "touch-area rounded-full border border-border px-3 py-1 text-sm focus-visible:outline-none focus-visible:ring-3 focus-visible:ring-ring/50",
            value === filter
              ? "bg-primary text-primary-foreground"
              : "text-foreground hover:bg-accent",
          )}
        >
          {label}
        </Link>
      ))}
    </nav>
  );
}

/**
 * 「외부 서비스 연결」 화면이다. 연결 목록과 저장한 로그인 목록을 함께 읽어 한 목록으로 그린다(chat-service-connection design
 * 「PR3 연결 관리 화면」). 플러그인은 등급 구역으로 나누고, 저장한 로그인은 그 뒤에, 「지운 로그인의 기록」 은 전체에서만 맨 아래에 둔다.
 * 새 연결은 대화가 기본이라 「연결하기」 는 대화 탭에서 「○○ 연결해 줘」 를 보낸다.
 */
export function ConnectorCatalog({ filter }: { filter: ConnectionFilter }) {
  const router = useRouter();
  const [connectors, setConnectors] = useState<ConnectorSummary[] | null>(null);
  const [error, setError] = useState<string | null>(null);
  // undefined 는 읽는 중, null 은 읽지 못함이다
  const [saved, setSaved] = useState<SavedLoginList | null | undefined>(
    undefined,
  );

  const load = useCallback(() => {
    void readConnectors().then((result) => {
      if (result.ok) {
        setConnectors(result.data);
        setError(null);
      } else setError(result.message);
    });
  }, []);
  const loadSaved = useCallback(() => {
    void readSavedLogins().then(setSaved);
  }, []);

  useEffect(load, [load]);
  useEffect(loadSaved, [loadSaved]);

  // 위 목록과 저장한 로그인을 다 읽었는지다. 읽는 동안은 위 목록이 길어져 링크가 닿을 자리가 밀린다.
  const ready = (connectors !== null || error !== null) && saved !== undefined;
  const moved = useRef(false);
  useEffect(() => {
    if (moved.current || !ready) return;
    moved.current = true;
    if (window.location.hash === `#${SAVED_LOGINS_TITLE_ID}`)
      document
        .getElementById(SAVED_LOGINS_TITLE_ID)
        ?.scrollIntoView({ block: "start" });
  }, [ready]);

  const sections = connectors
    ? tierSections(connectors.filter((item) => pluginShown(filter, item)))
    : [];
  const savedCount = saved && savedLoginsShown(filter) ? saved.items.length : 0;
  const deletedCount =
    saved && deletedLoginsShown(filter) ? saved.deleted.length : 0;
  const empty =
    connectors !== null &&
    saved !== undefined &&
    sections.length === 0 &&
    savedCount === 0 &&
    deletedCount === 0;

  /** 다시 읽는 동안 뼈대를 보여 눌린 것이 보이게 한다. */
  function retry() {
    setError(null);
    setConnectors(null);
    load();
  }

  function connect(connector: ConnectorSummary) {
    sendInChat(connectRequestText(connector.title), router.push);
  }

  const examples = useConnectorExamples(connectors, connect);
  // 끊은 뒤에는 연결 목록과 함께 템플릿 묶음도 다시 읽는다. 끊은 서비스의 예시가 옛 묶음으로 「시작하기」 를 보이지 않게 한다.
  const disconnect = usePluginDisconnect(() => {
    load();
    examples.reload();
  });

  /** 끊기나 다시 읽기로 바뀐 저장한 로그인 목록을 그리고, 없어진 로그인은 끊은 결과의 안내에서도 뺀다. */
  function showSaved(next: SavedLoginList | null) {
    if (saved && next) {
      const left = new Set(next.items.map(({ siteName }) => siteName));
      disconnect.loginsRemoved(
        saved.items
          .map(({ siteName }) => siteName)
          .filter((name) => !left.has(name)),
      );
    }
    setSaved(next);
  }

  return (
    <PageFrame {...PAGE_HEADS.connections}>
      <div className="space-y-6">
        <FilterChips filter={filter} />
        {disconnect.view}
        {error ? (
          <LoadFailure
            message={`서비스 목록을 읽지 못했어요. ${error}`}
            onRetry={retry}
          />
        ) : connectors === null ? (
          <ListSkeleton />
        ) : empty ? (
          <EmptyState {...emptyText(filter)} />
        ) : (
          <>
            {/* 탭은 같은 화면의 구역으로 옮기는 링크다. 내용을 바꾸지 않으므로 탭 목록 역할을 쓰지 않는다. */}
            {sections.length > 0 ? (
              <nav aria-label="플러그인 구역" className="flex gap-2">
                {sections.map(({ tier, title }) => (
                  <a
                    key={tier}
                    href={`#${tierHeadingId(tier)}`}
                    data-testid="connector-tier-tab"
                    onClick={(event) => moveToSection(event, tier)}
                    className="touch-area rounded-md border border-border px-3 py-1 text-sm text-foreground hover:bg-accent focus-visible:outline-none focus-visible:ring-3 focus-visible:ring-ring/50"
                  >
                    {title}
                  </a>
                ))}
              </nav>
            ) : null}
            {sections.map(({ tier, title, items }) => (
              <section
                key={tier}
                aria-labelledby={tierHeadingId(tier)}
                className="space-y-3"
              >
                <h2
                  id={tierHeadingId(tier)}
                  tabIndex={-1}
                  className="scroll-mt-4 rounded-sm text-lg font-semibold focus-visible:outline-none focus-visible:ring-3 focus-visible:ring-ring/50"
                >
                  {title}
                </h2>
                {/* 본문 폭(max-w-4xl)에서 세 열은 카드 설명이 잘려 두 열까지만 둔다(app-shell spec DECISION26).
                    모든 줄을 같은 높이로 두지 않는다. 카드 하나가 바뀐 점을 펼쳐도 그 줄만 길어진다. */}
                <ul
                  data-testid="connector-grid"
                  className="grid grid-cols-1 gap-4 md:grid-cols-2"
                >
                  {items.map((connector) => (
                    <li key={connector.id} className="min-w-0">
                      <ConnectorCard
                        connector={connector}
                        locked={disconnect.busy}
                        examples={examples.of(connector)}
                        onConnect={connect}
                        onDisconnect={disconnect.ask}
                        onOpenExample={(example) =>
                          examples.open(connector, example)
                        }
                      />
                    </li>
                  ))}
                </ul>
              </section>
            ))}
          </>
        )}
        {/* 저장한 로그인은 플러그인 목록과 따로 읽고 따로 보인다. 플러그인 목록이 실패해도 끊기와 스위치를 쓸 수 있어야 한다 */}
        {saved ? (
          <SavedLoginSection
            list={saved}
            showItems={savedLoginsShown(filter)}
            showDeleted={deletedLoginsShown(filter)}
            onList={showSaved}
            onGuide={(site, guide) =>
              setSaved((current) =>
                current ? withGuide(current, site, guide) : current,
              )
            }
            onReload={() => void readSavedLogins().then(showSaved)}
          />
        ) : null}
        {saved === null && savedLoginsShown(filter) ? (
          <Notice variant="error" role="alert">
            저장한 로그인을 읽지 못했어요.{" "}
            <Button variant="link" onClick={loadSaved}>
              다시 읽기
            </Button>
          </Notice>
        ) : null}
        {/* 브라우저 칸은 필터와 상관없이 맨 아래에 둔다(handoff-screen 스펙 REQ10) */}
        <BrowserSection ready={ready} />
      </div>
      {examples.view}
    </PageFrame>
  );
}
