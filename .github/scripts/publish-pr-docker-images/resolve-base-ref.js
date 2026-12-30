'use strict';

const MAX_HOPS = 10;

/**
 * Resolves the allowlisted branch a PR (or the stack it belongs to) is built on.
 *
 * A stacked PR targets another PR's branch. This follows the open PR whose head is
 * that branch, hop by hop, until a base ref is an allowlist key. The result is
 * always a key of `contextsByBaseRef`, so callers never check out a PR-controlled ref.
 *
 * Returns the base ref, or throws an Error that explains why the stack has no root.
 */
async function resolveBaseRef({ github, owner, repo, baseRef, contextsByBaseRef }) {
  let current = baseRef;
  for (let hop = 0; !Object.hasOwn(contextsByBaseRef, current); hop++) {
    if (hop === MAX_HOPS) {
      throw new Error(`no allowed base branch within ${MAX_HOPS} hops of ${baseRef}`);
    }
    const { data: parents } = await github.rest.pulls.list({
      owner,
      repo,
      state: 'open',
      head: `${owner}:${current}`,
    });
    if (parents.length !== 1) {
      throw new Error(`expected one open PR with head ${current}, found ${parents.length}`);
    }
    current = parents[0].base.ref;
  }
  return current;
}

module.exports = { resolveBaseRef, MAX_HOPS };
