// pi-acp 0.0.36 interprets an omitted cwd as its most recent session cwd.
// Keep the original list capability check and the scoped connection reuse.
export function patchPiCatalog(source) {
  const before = '      return withAcpAgent({ ...launch, env }, host, async (connection, init, signal) => {';
  if (source.split(before).length !== 2) throw new Error('Review Pi session discovery against the new bundle');
  return source.replace(before, `      // Only a fresh Pi reader can query all projects without inheriting a
      // previous cwd. withAcpAgent initializes, lists and closes it without a session.
      if (backendId === "acp:pi" && scope.allProjects === true) borrowed = void 0;
` + before);
}
