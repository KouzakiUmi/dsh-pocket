// ACP reports termination via session/prompt, never via session/cancel itself.
// Port the per-connection watchdog and Windows teardown from upstream 5f6509746f
// while keeping Pocket's Pi compaction watchdog and Unix process-group handling.
export function patchAcpLifecycle(source) {
  const start = source.indexOf('var AcpConnection = class {');
  const open = source.indexOf('async function openAcpSession(', start);
  const end = source.indexOf('\n}\n', open);
  if (start < 0 || open < 0 || end < 0) throw new Error('Review ACP lifecycle against the new bundle');
  let session = source.slice(open, end);
  const edit = (from, to) => {
    if (session.split(from).length !== 2) throw new Error('Review ACP lifecycle near ' + from);
    session = session.replace(from, () => to);
  };

  // Pi 0.0.36 sends the same welcome banner in the response and in an
  // unprompted chunk (also possible *after* prompt starts). Keep the metadata
  // on ready. Only the first matching chunk from this new Pi session is an echo.
  edit('  let seeded = false;', `  let piStartupInfo;
  let piEcho;
  const earlyUpdates = [];
  let earlyBytes = 0;
  let cancelTimer;
  const clearCancel = () => {
    clearTimeout(cancelTimer);
    cancelTimer = void 0;
  };
  let seeded = false;`);
  edit('        translator = new AcpTranslator(sessionId, paths, agentKey);', `        translator = new AcpTranslator(sessionId, paths, agentKey);
        const banner = agentKey === "pi" ? state._meta?.piAcp?.startupInfo : void 0;
        if (typeof banner === "string" && banner.length > 0) {
          piEcho = banner;
          piStartupInfo = banner.trim().slice(0, 8192);
        }
        if (!sessionId.trim()) throw new Error(backendId + ": session/new returned no session id");
        if (earlyBytes > 1048576) throw new Error(backendId + ": too many updates before session/new");`);
  edit('        emit(config.seed(state));', `        emit(config.seed(state));
        for (const pending of earlyUpdates) notification("session/update", pending);
        earlyUpdates.length = 0;`);
  edit('    if (typeof update?.sessionUpdate !== "string") return;', `    if (typeof update?.sessionUpdate !== "string") return;
    if (sessionId === "" && target.kind === "create") {
      // Do not mix notifications from another session into this conversation.
      if (typeof target2 === "string" && earlyBytes <= 1048576) {
        earlyBytes += Buffer.byteLength(JSON.stringify(params));
        if (earlyBytes <= 1048576) earlyUpdates.push(params);
      }
      return;
    }
    if (agentKey === "qwen" && update.sessionUpdate === "agent_message_chunk" &&
        update._meta?.qwenDiscreteMessage === true && update._meta?.source === "background_notification" &&
        update.content?.type === "text" && typeof update.content.text === "string") {
      emit([{ type: "notice", level: "info", text: update.content.text }]);
      return;
    }
    if (piEcho !== void 0 && update.sessionUpdate === "agent_message_chunk") {
      const echo = piEcho;
      piEcho = void 0;
      if (update.content?.type === "text" && update.content.text === echo) return;
    }`);
  edit('  const head = [{ type: "session.ready", sessionId, cwd,', '  const head = [{ type: "session.ready", sessionId, cwd, ...piStartupInfo ? { startupInfo: piStartupInfo } : {},');
  edit('        if (connection !== agent) return;\n        authentication?.dispose();', '        if (connection !== agent) return;\n        clearCancel();\n        authentication?.dispose();');
  const swap = '          connection = candidate;';
  if (!session.includes(swap)) throw new Error('Review ACP connection handover');
  session = session.replaceAll(swap, '          clearCancel();\n' + swap);
  const finish = '      const finish = (events) => {';
  const guarded = finish + '\n        if (finished) return;';
  const anchor = session.includes(guarded) ? guarded : finish;
  edit(anchor, anchor + '\n        piEcho = void 0;\n        clearCancel();');
  edit('        connection.notify("session/cancel", { sessionId });\n        emit(settleAll());', `        connection.notify("session/cancel", { sessionId });
        const agent = connection;
        if (cancelTimer === void 0) {
          cancelTimer = setTimeout(() => {
            cancelTimer = void 0;
            if (connection !== agent || status === "disposed") return;
            host.warn?.(backendId + ": session/cancel timed out; terminating agent");
            void agent.close().catch((error) => agent.finish({
              code: null, signal: null, error: error instanceof Error ? error : new Error(String(error))
            }));
          }, 15e3);
          cancelTimer.unref?.();
        }
        emit(settleAll());`);
  edit('    async dispose() {\n      discovery.connections?.delete(connection);', '    async dispose() {\n      clearCancel();\n      discovery.connections?.delete(connection);');

  // Terminating only a .cmd wrapper leaves the CLI (and sometimes Pi RPC) alive.
  const win = source.indexOf('      this.closing = new Promise(', start);
  const winEnd = source.indexOf('      return this.closing;', win);
  if (win < 0 || winEnd < 0 || winEnd > open || !source.slice(win, winEnd).includes('child.kill();')) {
    throw new Error('Review ACP Windows teardown');
  }
  const tree = String.raw`      this.closing = new Promise((resolve, reject) => {
        let terminate;
        const onClose = () => {
          clearTimeout(terminate);
          clearTimeout(deadline);
          resolve();
        };
        const deadline = setTimeout(() => {
          clearTimeout(terminate);
          child.off("close", onClose);
          reject(new AcpClosedError("agent process did not close after termination was requested"));
        }, 4e3);
        child.once("close", onClose);
        const releasePipes = () => {
          child.stdin?.end();
          child.stdin?.destroy();
          child.stdout?.destroy();
          child.stderr?.destroy();
        };
        if (child.exitCode !== null || child.signalCode !== null) {
          child.stdin?.end();
          terminate = setTimeout(releasePipes, 500);
          return;
        }
        const systemRoot = process.env.SystemRoot || "C:\\Windows";
        const taskkill = require("node:path").win32.join(systemRoot, "System32", "taskkill.exe");
        const env = process.env.SystemRoot ? process.env : { ...process.env, SystemRoot: systemRoot };
        require("node:child_process").execFile(taskkill, ["/PID", String(child.pid), "/T", "/F"], { env, windowsHide: true, timeout: 3e3 }, (error) => {
          if (this.processClosed) return;
          if (error && child.exitCode === null && child.signalCode === null) {
            this.handlers.stderr(error.message);
            child.kill("SIGKILL");
          }
          releasePipes();
        });
      });
`;
  return source.slice(0, win) + tree + source.slice(winEnd, open) + session + source.slice(end);
}
