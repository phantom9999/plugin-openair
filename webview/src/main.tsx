import { StrictMode } from "react";
import { createRoot } from "react-dom/client";
import { installBridge } from "./bridge/client";
import "./styles/tokens.css";
import "./styles/global.css";
import { App } from "./App";

installBridge();

createRoot(document.getElementById("root")!).render(
  <StrictMode>
    <App />
  </StrictMode>,
);
