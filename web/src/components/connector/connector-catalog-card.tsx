"use client";

import { ExternalLink } from "lucide-react";
import Link from "next/link";
import { useState } from "react";
import { COMPACT_BUTTON } from "@/components/connector/compact-button";
import { ConnectionBadge } from "@/components/connector/connection-badge";
import { ConnectorChangeList } from "@/components/connector/connector-changes";
import { ConnectorExamples } from "@/components/connector/connector-examples";
import {
  ConnectorIcon,
  ConnectorDetailsFold,
  ConnectorLink,
  ConnectorLinks,
} from "@/components/connector/connector-identity";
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
import {
  connectorAppearanceLinkHref,
  type ConnectorSummary,
} from "@/lib/connection";
import {
  examplesHeading,
  type ConnectorExample,
} from "@/lib/connector-examples";
import { CONNECTOR_REMOVED_MESSAGE } from "@/lib/connector-onboarding";
import { cn } from "@/lib/utils";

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

/** 「할 수 있는 일 모두 보기」 를 둘 카드인지 본다. 쓸 수 없는 플러그인은 그 화면에 할 수 있는 일이 없다. */
function hasAbilities(connector: ConnectorSummary): boolean {
  return connector.available && connector.tools.length > 0;
}

/** 「자세히」 에 넣을 링크가 있는지 본다. */
function hasDetails(connector: ConnectorSummary): boolean {
  const links = foldLinks(connector);
  return (
    hasAbilities(connector) ||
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

/** 연결 하나의 화면 주소다. */
function connectionHref(id: string): string {
  return `/connections/${id}`;
}

/** 연결됐는데 쓰는 에이전트가 없는 카드다. 서버가 다음 주기에 붙이고, 멈췄으면 상세 화면이 까닭을 보인다. */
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
      className={`${className} touch-area z-10 cursor-pointer rounded-sm underline decoration-dotted underline-offset-4 hover:text-foreground focus-visible:outline-2 focus-visible:outline-ring`}
    >
      {label}
      <span className="sr-only"> 바뀐 점</span>
    </button>
  );
}

/**
 * 「외부 서비스 연결」 목록의 플러그인 카드다. 연결한 카드를 누르면 연결 하나의 화면으로 간다. 연결할 수 있는데 아직 연결하지 않은 카드와
 * 「연결하기」 는 연결 화면 대신 대화에서 「○○ 연결해 줘」 를 보낸다(chat-service-connection spec DECISION16). 연결 화면 안에서 새 연결의
 * 입력 칸을 채우는 길은 두지 않는다. 연결이 있는 카드에는 「끊기」 가 있다(chat-service-connection spec REQ4).
 */
export function ConnectorCard({
  connector,
  locked,
  examples = [],
  onConnect,
  onDisconnect,
  onOpenExample,
}: {
  connector: ConnectorSummary;
  /** 다른 카드의 끊기가 도는 동안 끊기를 막는다 */
  locked: boolean;
  /** 이 서비스로 할 수 있는 일의 예시다. 템플릿 묶음을 읽지 못했으면 비어 있다(task-catalog spec REQ28) */
  examples?: ConnectorExample[];
  onConnect(connector: ConnectorSummary): void;
  onDisconnect(connector: ConnectorSummary): void;
  onOpenExample?(example: ConnectorExample): void;
}) {
  const [changesOpen, setChangesOpen] = useState(false);
  const serviceHref = ownServiceHref(connector);
  const connectable =
    connector.myStatus === "DISCONNECTED" && connector.available;
  const connected = connector.myStatus !== "DISCONNECTED";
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
                {connectable ? (
                  <button
                    type="button"
                    data-slot="card-link"
                    onClick={() => onConnect(connector)}
                    className="block w-full min-w-0 cursor-pointer text-left after:absolute after:inset-0 focus-visible:outline-none"
                  >
                    <span className="block truncate">{connector.title}</span>
                  </button>
                ) : (
                  <Link
                    data-slot="card-link"
                    prefetch={false}
                    href={connectionHref(connector.id)}
                    className="after:absolute after:inset-0 focus-visible:outline-none"
                  >
                    <span className="block truncate">{connector.title}</span>
                  </Link>
                )}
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
              {CONNECTOR_REMOVED_MESSAGE}
            </p>
          )}
          {unused(connector) ? (
            <p className="line-clamp-2 break-words text-sm text-foreground">
              아직 쓰는 에이전트가 없어요. 눌러서 상태를 확인해 주세요.
            </p>
          ) : null}
          {hasDetails(connector) ? (
            <ConnectorDetailsFold className="relative z-10">
              {hasAbilities(connector) ? (
                <Link
                  href={connectionHref(connector.id)}
                  prefetch={false}
                  data-testid="connector-abilities-link"
                  className="touch-area block w-fit text-foreground underline underline-offset-4"
                >
                  할 수 있는 일 모두 보기
                  <span className="sr-only"> {connector.title}</span>
                </Link>
              ) : null}
              <ConnectorLinks
                connector={foldLinks(connector)}
                title={connector.title}
              />
            </ConnectorDetailsFold>
          ) : null}
        </CardContent>
      ) : null}
      {examples.length > 0 && onOpenExample ? (
        <CardContent className="min-w-0">
          <ConnectorExamples
            examples={examples}
            heading={examplesHeading(connector.myStatus)}
            onOpen={onOpenExample}
          />
        </CardContent>
      ) : null}
      <CardActions
        connector={connector}
        serviceHref={serviceHref}
        connectable={connectable}
        connected={connected}
        locked={locked}
        onConnect={onConnect}
        onDisconnect={onDisconnect}
      />
    </Card>
  );
}

/** 카드 아래 단추다. 대화로 가는 연결하기, 끊기, 직접 만든 서비스 열기만 둔다. */
function CardActions({
  connector,
  serviceHref,
  connectable,
  connected,
  locked,
  onConnect,
  onDisconnect,
}: {
  connector: ConnectorSummary;
  serviceHref: string | null;
  connectable: boolean;
  connected: boolean;
  locked: boolean;
  onConnect(connector: ConnectorSummary): void;
  onDisconnect(connector: ConnectorSummary): void;
}) {
  return (
    <>
      {/* 연결 확인은 카드를 눌러 들어간 연결 화면에서 한다. 카드 아래에는 대화로 가는 연결하기, 끊기, 직접 만든 서비스 열기만 둔다. */}
      {connectable || connected || serviceHref ? (
        <CardFooter className="mt-auto flex-wrap gap-x-2 gap-y-3">
          {serviceHref ? (
            <Button
              asChild
              variant="outline"
              className={cn(COMPACT_BUTTON, "relative z-10")}
            >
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
          {connectable ? (
            <Button
              data-testid="connector-action"
              className={cn(COMPACT_BUTTON, "relative z-10")}
              onClick={() => onConnect(connector)}
            >
              연결하기
              <span className="sr-only">({connector.title})</span>
            </Button>
          ) : null}
          {connected ? (
            <Button
              data-testid="connector-disconnect"
              variant="outline"
              className={cn(COMPACT_BUTTON, "relative z-10")}
              disabled={locked}
              onClick={() => onDisconnect(connector)}
              aria-label={`${connector.title} 끊기`}
            >
              끊기
            </Button>
          ) : null}
        </CardFooter>
      ) : null}
    </>
  );
}
