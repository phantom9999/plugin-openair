import { useEffect, useState } from "react";
import { onHostMessage } from "./bridge/client";
import type { InitPayload } from "./bridge/types";
import { HomeView } from "./views/HomeView";
import { SessionView } from "./views/SessionView";

export function App() {
  const [init, setInit] = useState<InitPayload | null>(null);

  useEffect(() => {
    return onHostMessage((msg) => {
      if (msg.type === "init") {
        setInit(msg.payload);
      } else if (msg.type === "theme") {
        setInit((prev) => (prev ? { ...prev, theme: msg.payload } : prev));
      }
    });
  }, []);

  if (!init) {
    return <div className="oa-loading">正在初始化 OpenAir...</div>;
  }

  return init.tabKind === "newTask" ? (
    <HomeView init={init} />
  ) : (
    <SessionView init={init} />
  );
}
