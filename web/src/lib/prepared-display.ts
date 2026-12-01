type DisplayRow = { label: string; value: string };

export type PreparedDisplay = {
  available: boolean;
  scope: DisplayRow[];
  title: string | null;
  rows: DisplayRow[];
  notices: { tone: "info" | "warning"; text: string }[];
};
