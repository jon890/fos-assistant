"use client";

import { useRef, useState, type KeyboardEvent } from "react";
import { ChevronRight, FileText, Folder } from "lucide-react";
import { Badge } from "@fos/shared/components/ui/badge.tsx";
import { Button } from "@fos/shared/components/ui/button.tsx";
import { cn } from "cn";
import type { PlaybookSite } from "../../lib/playbook-api.ts";

type Selection = { site: string; path: string };

type Node = {
  key: string;
  label: string;
  site: string;
  // 사이트가 아닌 브라우저 공통 요령의 맨 위 폴더면 참이다.
  common?: boolean;
  // 파일이면 사이트 안의 경로, 폴더면 undefined 다.
  path?: string;
  children: Node[];
};

type Row = { node: Node; level: number; parent?: string };

// 사이트를 맨 위 폴더로, 경로의 `/` 앞 낱말을 하위 폴더로, 파일을 잎으로 만든다.
function buildTree(sites: PlaybookSite[]): Node[] {
  return sites.map((site) => {
    const root: Node = {
      key: site.site,
      label: site.title,
      site: site.site,
      common: site.common,
      children: [],
    };
    for (const path of site.paths) {
      const parts = path.split("/");
      let folder = root;
      for (const part of parts.slice(0, -1)) {
        const key = `${folder.key}/${part}`;
        let next = folder.children.find((child) => child.key === key);
        if (!next) {
          next = { key, label: part, site: site.site, children: [] };
          folder.children.push(next);
        }
        folder = next;
      }
      folder.children.push({
        key: `${site.site}/${path}`,
        label: parts.at(-1) ?? path,
        site: site.site,
        path,
        children: [],
      });
    }
    return root;
  });
}

function fileKey(selection: Selection) {
  return `${selection.site}/${selection.path}`;
}

// 사이트 폴더는 고른 파일의 사이트만 펼치고, 사이트 안의 하위 폴더는 펼쳐 둔다.
function isOpen(node: Node, open: Record<string, boolean>) {
  return open[node.key] ?? node.key !== node.site;
}

function visibleRows(
  nodes: Node[],
  open: Record<string, boolean>,
  level = 1,
  parent?: string,
): Row[] {
  return nodes.flatMap((node) => [
    { node, level, parent },
    ...(node.path === undefined && isOpen(node, open)
      ? visibleRows(node.children, open, level + 1, node.key)
      : []),
  ]);
}

export function PlaybookFileTree({
  sites,
  selected,
  blocked,
  proposalCounts,
  onSelect,
}: {
  sites: PlaybookSite[];
  selected: Selection;
  blocked: boolean;
  proposalCounts: ReadonlyMap<string, number>;
  onSelect: (selection: Selection) => void;
}) {
  const tree = buildTree(sites);
  const [open, setOpen] = useState<Record<string, boolean>>(() => ({
    [selected.site]: true,
  }));
  const [focused, setFocused] = useState(fileKey(selected));
  const [collapsed, setCollapsed] = useState(false);
  const [previousSelection, setPreviousSelection] = useState(selected);
  const list = useRef<HTMLUListElement>(null);
  const selectedKey = fileKey(selected);
  if (selected !== previousSelection) {
    // 정리 후보에서 고른 파일도 폴더 트리 안에서 바로 찾을 수 있게 펼친다.
    let folder = selected.site;
    const expanded = { ...open, [folder]: true };
    for (const part of selected.path.split("/").slice(0, -1)) {
      folder = `${folder}/${part}`;
      expanded[folder] = true;
    }
    setPreviousSelection(selected);
    setOpen(expanded);
    setFocused(selectedKey);
  }
  const rows = visibleRows(tree, open);
  const active = rows.some((row) => row.node.key === focused)
    ? focused
    : (rows.find((row) => row.node.key === selectedKey)?.node.key ??
      rows[0]?.node.key);

  function focus(key: string | undefined) {
    if (!key) return;
    setFocused(key);
    list.current
      ?.querySelector<HTMLElement>(`[data-key="${CSS.escape(key)}"]`)
      ?.focus();
  }

  function toggle(node: Node, value = !isOpen(node, open)) {
    setOpen((current) => ({ ...current, [node.key]: value }));
  }

  function choose(node: Node) {
    if (node.path === undefined) toggle(node);
    else if (!blocked) onSelect({ site: node.site, path: node.path });
    setFocused(node.key);
  }

  function onKeyDown(event: KeyboardEvent, row: Row, index: number) {
    const { node } = row;
    const folder = node.path === undefined;
    const keys: Record<string, () => void> = {
      ArrowDown: () => focus(rows[index + 1]?.node.key),
      ArrowUp: () => focus(rows[index - 1]?.node.key),
      Home: () => focus(rows[0]?.node.key),
      End: () => focus(rows.at(-1)?.node.key),
      ArrowRight: () => {
        if (!folder) return;
        if (!isOpen(node, open)) toggle(node, true);
        else focus(node.children[0]?.key);
      },
      ArrowLeft: () => {
        if (folder && isOpen(node, open)) toggle(node, false);
        else focus(row.parent);
      },
      Enter: () => choose(node),
      " ": () => choose(node),
    };
    const action = keys[event.key];
    if (!action) return;
    event.preventDefault();
    event.stopPropagation();
    action();
  }

  return (
    <div className="space-y-2">
      <Button
        variant="outline"
        className="h-auto min-h-(--control-height) w-full flex-wrap justify-between lg:hidden"
        aria-expanded={!collapsed}
        aria-controls="playbook-file-tree"
        onClick={() => setCollapsed(!collapsed)}
      >
        <span className="max-w-full truncate font-mono text-xs">
          {selected.path}
        </span>
        <span className="shrink-0">
          {collapsed ? "파일 목록 펼치기" : "파일 목록 접기"}
        </span>
      </Button>
      <ul
        ref={list}
        id="playbook-file-tree"
        role="tree"
        aria-label="공용 파일"
        className={cn("space-y-0.5 text-sm", collapsed && "hidden lg:block")}
      >
        {rows
          .filter((row) => row.level === 1)
          .map((row) => (
            <TreeNode
              key={row.node.key}
              node={row.node}
              level={1}
              open={open}
              rows={rows}
              active={active}
              selectedKey={selectedKey}
              blocked={blocked}
              proposalCounts={proposalCounts}
              onChoose={choose}
              onKeyDown={onKeyDown}
            />
          ))}
      </ul>
    </div>
  );
}

function TreeNode({
  node,
  level,
  open,
  rows,
  active,
  selectedKey,
  blocked,
  proposalCounts,
  onChoose,
  onKeyDown,
}: {
  node: Node;
  level: number;
  open: Record<string, boolean>;
  rows: Row[];
  active: string | undefined;
  selectedKey: string;
  blocked: boolean;
  proposalCounts: ReadonlyMap<string, number>;
  onChoose: (node: Node) => void;
  onKeyDown: (event: KeyboardEvent, row: Row, index: number) => void;
}) {
  const folder = node.path === undefined;
  const expanded = folder && isOpen(node, open);
  const selected = node.key === selectedKey;
  const disabled = !folder && blocked && !selected;
  const count = folder ? 0 : (proposalCounts.get(node.key) ?? 0);
  const index = rows.findIndex((row) => row.node.key === node.key);
  return (
    <li
      data-key={node.key}
      role="treeitem"
      aria-level={level}
      aria-expanded={folder ? expanded : undefined}
      aria-selected={folder ? undefined : selected}
      aria-disabled={disabled || undefined}
      tabIndex={node.key === active ? 0 : -1}
      onClick={(event) => {
        event.stopPropagation();
        onChoose(node);
      }}
      onKeyDown={(event) => {
        if (event.target === event.currentTarget)
          onKeyDown(event, rows[index]!, index);
      }}
      className="rounded-md outline-none focus-visible:ring-[3px] focus-visible:ring-ring/50"
    >
      <span
        className={cn(
          "flex min-w-0 cursor-pointer items-center gap-1.5 rounded-md py-1.5 pr-2 hover:bg-accent",
          selected && "bg-secondary font-semibold text-secondary-foreground",
          disabled && "cursor-not-allowed text-muted-foreground",
        )}
        // 깊이는 연속값이라 클래스로 나눌 수 없어 들여쓰기를 inline 으로 준다.
        style={{ paddingLeft: `${(level - 1) * 1.25 + 0.25}rem` }}
      >
        {folder ? (
          <ChevronRight
            aria-hidden
            className={cn(
              "size-4 shrink-0 transition-transform",
              expanded && "rotate-90",
            )}
          />
        ) : (
          <span aria-hidden className="size-4 shrink-0" />
        )}
        {folder ? (
          <Folder aria-hidden className="size-4 shrink-0" />
        ) : (
          <FileText aria-hidden className="size-4 shrink-0" />
        )}
        <span
          className={cn("min-w-0 flex-1 break-all", !folder && "font-mono")}
        >
          {node.label}
        </span>
        {node.common ? <Badge variant="secondary">공통</Badge> : null}
        {count ? (
          <Badge variant="info" aria-label={`공용 제안 ${count}건`}>
            {count}
          </Badge>
        ) : null}
      </span>
      {expanded ? (
        <ul role="group">
          {node.children.map((child) => (
            <TreeNode
              key={child.key}
              node={child}
              level={level + 1}
              open={open}
              rows={rows}
              active={active}
              selectedKey={selectedKey}
              blocked={blocked}
              proposalCounts={proposalCounts}
              onChoose={onChoose}
              onKeyDown={onKeyDown}
            />
          ))}
        </ul>
      ) : null}
    </li>
  );
}
