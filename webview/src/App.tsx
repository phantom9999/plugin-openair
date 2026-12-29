import { useEffect, useState } from "react";
import { DEFAULT_UI_SETTINGS, onHostMessage } from "./bridge/client";
import type {
  AgentChange,
  AgentEntry,
  AgentTask,
  InitPayload,
  ProviderSnapshot,
  UiSettings,
} from "./bridge/types";
import { HomeView } from "./views/HomeView";
import { SessionView } from "./views/SessionView";

export function App() {
  const [init, setInit] = useState<InitPayload | null>(null);
  const [providers, setProviders] = useState<ProviderSnapshot[]>([]);
  const [task, setTask] = useState<AgentTask | null>(null);
  const [entries, setEntries] = useState<AgentEntry[]>([]);
  const [changes, setChanges] = useState<AgentChange[]>([]);
  const [uiSettings, setUiSettings] = useState<UiSettings>(DEFAULT_UI_SETTINGS);

  useEffect(() => {
    return onHostMessage((msg) => {
      if (msg.type === "init") {
        setInit(msg.payload);
        setProviders(msg.payload.providers ?? []);
        setTask(msg.payload.task ?? null);
        setEntries(msg.payload.entries ?? []);
        setChanges(msg.payload.changes ?? []);
        setUiSettings({ ...DEFAULT_UI_SETTINGS, ...(msg.payload.settings ?? {}) });
      } else if (msg.type === "theme") {
        setInit((prev) => (prev ? { ...prev, theme: msg.payload } : prev));
      } else if (msg.type === "settings") {
        setUiSettings({ ...DEFAULT_UI_SETTINGS, ...msg.payload });
      } else if (msg.type === "providers") {
        setProviders(msg.payload);
      } else if (msg.type === "taskUpdated") {
        setTask(msg.payload);
      } else if (msg.type === "entriesUpdated") {
        setEntries(msg.payload.entries);
      } else if (msg.type === "changesUpdated") {
        setChanges(msg.payload.changes);
      }
    });
  }, []);

  if (!init) {
    return <div className="oa-loading">正在初始化 OpenAir…</div>;
  }

  return init.tabKind === "newTask" ? (
    <HomeView init={init} providers={providers} uiSettings={uiSettings} />
  ) : (
    <SessionView
      init={init}
      providers={providers}
      task={task}
      entries={entries}
      changes={changes}
      uiSettings={uiSettings}
      onChangesUpdated={setChanges}
    />
  );
}
