// Match the DSH loader: engines.dsh takes precedence over legacy DSH peers.
function compatible(semver, dsh, node, pkg) {
  const engines = pkg.engines ?? {};
  const matches = (v, range, prerelease) => typeof range === 'string' && range.trim() !== '' &&
    semver.satisfies(v, range, { includePrerelease: prerelease });
  if ('node' in engines && !matches(node, engines.node, false)) return false;
  if ('dsh' in engines) return matches(dsh, engines.dsh, true);
  return Object.entries(pkg.peerDependencies ?? {}).every(([name, range]) =>
    !/^@deepseek-ai\/dsh(?:-|$)/.test(name) || matches(dsh, range, true));
}

const [, , modulePath, dsh, node, json] = process.argv;
console.log(compatible(require(modulePath), dsh, node, JSON.parse(json)));
