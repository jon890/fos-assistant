"use client";

import { ExternalLink } from "lucide-react";
import Link from "next/link";
import { useCallback, useEffect, useState, type MouseEvent } from "react";
import { ConnectionBadge } from "@/components/connector/connection-badge";
import { STANDARD_PLUGIN_NOTICE } from "@/components/connector/connector-tools";
import { Button } from "@/components/ui/button";
import {
  Card,
  CardContent,
  CardDescription,
  CardFooter,
  CardHeader,
  CardTitle,
} from "@/components/ui/card";
import { EmptyState } from "@/components/ui/empty-state";
import { PageFrame } from "@/components/ui/page-frame";
import { ListSkeleton, LoadFailure } from "@/components/ui/page-state";
import { PAGE_HEADS } from "@/lib/page-head";
import { ConnectorChangeList } from "@/components/connector/connector-changes";
import {
  ConnectorIcon,
  ConnectorDetailsFold,
  ConnectorLink,
  ConnectorLinks,
} from "@/components/connector/connector-identity";
import {
  connectorAppearanceLinkHref,
  readConnectors,
  toolRiskCounts,
  type ConnectorSummary,
} from "@/lib/connection";

/** 직접 만든 서비스의 주소다. 목록 카드가 「서비스 열기」 로 바로 연다. 그 밖의 링크는 「자세히」 안에 둔다. */
function ownServiceHref(connector: ConnectorSummary): string | null {
  return connector.linkKind === "own"
    ? connectorAppearanceLinkHref(connector.link)
    : null;
}

/** 「자세히」 에 넣을 링크다. 직접 만든 서비스의 주소는 카드 아래 단추가 열므로 빼고 README 만 남긴다. */
function foldLinks(connector: ConnectorSummary): ConnectorSummary {
  return ownServiceHref(connector) ? { ...connector, link: null } : connector;
}

/** 「자세히」 에 넣을 줄(도구 요약, 링크)이 있는지 본다. */
function hasDetails(connector: ConnectorSummary): boolean {
  const links = foldLinks(connector);
  return (
    (connector.available && connector.tools.length > 0) ||
    connectorAppearanceLinkHref(links.link) !== null ||
    connectorAppearanceLinkHref(links.readmeUrl) !== null
  );
}

/** 카드 본문에 그릴 줄이 하나라도 있는지 본다. 없으면 빈 본문이 카드 아래 여백만 남기므로 본문을 그리지 않는다. */
function hasCardContent(connector: ConnectorSummary): boolean {
  return (
    !connector.available ||
    connector.standardPlugin ||
    unused(connector) ||
    hasDetails(connector)
  );
}

/** 「도구 3개 · 조회 1 · 쓰기 2」 처럼 도구 수와 위험도별 수를 한 줄로 만든다. */
function toolSummary(tools: ConnectorSummary["tools"]): string {
  const parts = toolRiskCounts(tools).map(
    ({ label, count }) => `${label} ${count}`,
  );
  return [`도구 ${tools.length}개`, ...parts].join(" · ");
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

/** 등급 구역마다 플러그인을 나눈다. 구역 안은 연결한 것을 먼저 둔다. 항목이 없는 구역은 뺀다. */
function tierSections(connectors: ConnectorSummary[]) {
  return TIER_SECTIONS.map(({ tier, title }) => {
    const items = connectors.filter(
      (item) => (item.tier === "stable" ? "stable" : "experimental") === tier,
    );
    return {
      tier,
      title,
      items: [
        ...items.filter((item) => item.myStatus !== "DISCONNECTED"),
        ...items.filter((item) => item.myStatus === "DISCONNECTED"),
      ],
    };
  }).filter((section) => section.items.length > 0);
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

/** 연결 하나의 화면 주소다. */
function connectionHref(id: string): string {
  return `/connections/${id}`;
}

/** 연결됐는데 쓰는 에이전트가 없는 카드다. 눌러 들어가면 전문 에이전트 만들기를 권한다. */
function unused(connector: ConnectorSummary): boolean {
  return (
    connector.available &&
    connector.myStatus === "READY" &&
    connector.bindings.length === 0
  );
}

/** 바뀐 점 펼침의 id 다. 버전 단추가 `aria-controls` 로 가리킨다. */
function changesPanelId(id: string): string {
  return `connector-changes-${id}`;
}

/**
 * 제목 옆의 버전이다. 바뀐 점이 있으면 단추로 그려 누르면 카드 안에 펼친다. 없으면 글자만 그린다.
 * 카드 전체를 덮는 링크보다 위에 두어 눌러도 상세 화면으로 가지 않는다.
 */
function CardVersion({
  connector,
  open,
  onToggle,
}: {
  connector: ConnectorSummary;
  open: boolean;
  onToggle: () => void;
}) {
  if (!connector.version) return null;
  const label = `v${connector.version}`;
  const className = "shrink-0 text-sm font-normal text-muted-foreground";
  if (!connector.changes || connector.changes.length === 0)
    return (
      <span data-testid="connector-version" className={className}>
        {label}
      </span>
    );
  return (
    <button
      type="button"
      data-testid="connector-version"
      aria-expanded={open}
      aria-controls={changesPanelId(connector.id)}
      onClick={onToggle}
      className={`${className} relative z-10 cursor-pointer rounded-sm underline decoration-dotted underline-offset-4 hover:text-foreground focus-visible:outline-2 focus-visible:outline-ring`}
    >
      {label}
      <span className="sr-only"> 바뀐 점</span>
    </button>
  );
}

function ConnectorCard({ connector }: { connector: ConnectorSummary }) {
  const [changesOpen, setChangesOpen] = useState(false);
  const serviceHref = ownServiceHref(connector);
  const disconnected = connector.myStatus === "DISCONNECTED";
  return (
    <Card
      data-testid="connector-card"
      className="relative h-full min-w-0 transition-colors duration-fast hover:bg-accent has-[[data-slot=card-link]:focus-visible]:ring-3 has-[[data-slot=card-link]:focus-visible]:ring-ring/50"
    >
      <CardHeader>
        <div className="flex min-w-0 items-start gap-3">
          <ConnectorIcon icon={connector.icon} />
          <div className="min-w-0 flex-1 space-y-1">
            <div className="flex min-w-0 items-baseline gap-2">
              <CardTitle className="min-w-0" title={connector.title}>
                <Link
                  data-slot="card-link"
                  prefetch={false}
                  href={connectionHref(connector.id)}
                  className="after:absolute after:inset-0 focus-visible:outline-none"
                >
                  <span className="block truncate">{connector.title}</span>
                </Link>
              </CardTitle>
              <CardVersion
                connector={connector}
                open={changesOpen}
                onToggle={() => setChangesOpen((open) => !open)}
              />
            </div>
            <CardDescription
              className="min-h-5 break-words"
              data-testid="connector-description"
            >
              {connector.description}
            </CardDescription>
          </div>
        </div>
        {changesOpen && connector.changes ? (
          <div
            id={changesPanelId(connector.id)}
            data-testid="connector-card-changes"
            className="relative z-10 mt-3 min-w-0 cursor-auto space-y-2"
          >
            <ConnectorChangeList changes={connector.changes} />
            <ConnectorLink
              link={connector.changelogUrl}
              title={connector.title}
              label="전체 기록"
              testId="connector-changelog-link"
            />
          </div>
        ) : null}
        <ConnectionBadge className="mt-3" status={connector.myStatus} />
      </CardHeader>
      {hasCardContent(connector) ? (
        <CardContent className="min-w-0 space-y-1">
          {connector.available ? (
            connector.tools.length > 0 ? null : connector.standardPlugin ? (
              <p
                className="text-sm text-muted-foreground"
                data-testid="connector-standard-notice"
              >
                {STANDARD_PLUGIN_NOTICE}
              </p>
            ) : null
          ) : (
            <p className="text-sm text-muted-foreground">
              지금은 쓸 수 없어요.
            </p>
          )}
          {unused(connector) ? (
            <p className="line-clamp-2 break-words text-sm text-foreground">
              아직 쓰는 에이전트가 없어요. 눌러서 전문 에이전트를 만들어 주세요.
            </p>
          ) : null}
          {hasDetails(connector) ? (
            <ConnectorDetailsFold className="relative z-10">
              {connector.available && connector.tools.length > 0 ? (
                <p
                  className="break-words text-muted-foreground"
                  data-testid="connector-tool-summary"
                >
                  {toolSummary(connector.tools)}
                </p>
              ) : null}
              <ConnectorLinks
                connector={foldLinks(connector)}
                title={connector.title}
              />
            </ConnectorDetailsFold>
          ) : null}
        </CardContent>
      ) : null}
      {/* 연결 확인은 카드를 눌러 들어간 연결 화면에서 한다. 카드 아래에는 연결하기와 직접 만든 서비스 열기만 둔다. */}
      {disconnected || serviceHref ? (
        <CardFooter className="mt-auto flex-wrap gap-2">
          {serviceHref ? (
            <Button asChild variant="outline" className="relative z-10 flex-1">
              <a
                data-testid="connector-service-link"
                href={serviceHref}
                target="_blank"
                rel="noopener noreferrer"
              >
                서비스 열기
                <ExternalLink aria-hidden className="size-3.5 shrink-0" />
                <span className="sr-only">({connector.title}, 새 탭)</span>
              </a>
            </Button>
          ) : null}
          {disconnected ? (
            <Button asChild className="relative z-10 flex-1">
              <Link
                data-testid="connector-action"
                prefetch={false}
                href={connectionHref(connector.id)}
              >
                연결하기
                <span className="sr-only">({connector.title})</span>
              </Link>
            </Button>
          ) : null}
        </CardFooter>
      ) : null}
    </Card>
  );
}

export function ConnectorCatalog() {
  const [connectors, setConnectors] = useState<ConnectorSummary[] | null>(null);
  const [error, setError] = useState<string | null>(null);

  const load = useCallback(() => {
    void readConnectors().then((result) => {
      if (result.ok) {
        setConnectors(result.data);
        setError(null);
      } else setError(result.message);
    });
  }, []);

  useEffect(load, [load]);

  const sections = connectors ? tierSections(connectors) : [];

  /** 다시 읽는 동안 뼈대를 보여 눌린 것이 보이게 한다. */
  function retry() {
    setError(null);
    setConnectors(null);
    load();
  }

  return (
    <PageFrame
      {...PAGE_HEADS.connections}
      action={
        // 사이트 로그인이 필요한 연결은 내 브라우저를 쓴다. 설정 목록까지 돌아가지 않고 여기서 간다.
        <Link
          href="/browser"
          className="text-sm text-foreground underline underline-offset-4 hover:text-foreground-soft"
        >
          내 브라우저
        </Link>
      }
    >
      {error ? (
        <LoadFailure
          message={`서비스 목록을 읽지 못했어요. ${error}`}
          onRetry={retry}
        />
      ) : connectors === null ? (
        <ListSkeleton />
      ) : connectors.length === 0 ? (
        <EmptyState
          title="연결할 수 있는 서비스가 없어요"
          description="관리자가 서비스를 열면 여기에 나타나요."
        />
      ) : (
        <div className="space-y-6">
          {/* 탭은 같은 화면의 구역으로 옮기는 링크다. 내용을 바꾸지 않으므로 탭 목록 역할을 쓰지 않는다. */}
          <nav aria-label="플러그인 구역" className="flex gap-2">
            {sections.map(({ tier, title }) => (
              <a
                key={tier}
                href={`#${tierHeadingId(tier)}`}
                data-testid="connector-tier-tab"
                onClick={(event) => moveToSection(event, tier)}
                className="rounded-md border border-border px-3 py-1 text-sm text-foreground hover:bg-accent focus-visible:outline-none focus-visible:ring-3 focus-visible:ring-ring/50"
              >
                {title}
              </a>
            ))}
          </nav>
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
                    <ConnectorCard connector={connector} />
                  </li>
                ))}
              </ul>
            </section>
          ))}
        </div>
      )}
    </PageFrame>
  );
}
