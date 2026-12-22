'use strict';

const { describe, test } = require('node:test');
const assert = require('node:assert/strict');
const { resolveBaseRef, MAX_HOPS } = require('./resolve-base-ref.js');

const contextsByBaseRef = { 'main': {}, 'stable/8.10': {}, 'stable/8.8': {} };
const owner = 'camunda';
const repo = 'connectors';

// openPrs maps a head branch to the list of open PRs returned for it, as { base: { ref } }.
function fakeGithub(openPrs) {
  const calls = [];
  return {
    calls,
    rest: {
      pulls: {
        list: async (params) => {
          calls.push(params);
          const prefix = `${owner}:`;
          assert.ok(params.head.startsWith(prefix), 'head filter must be owner-qualified');
          const head = params.head.slice(prefix.length);
          return { data: Object.hasOwn(openPrs, head) ? openPrs[head] : [] };
        },
      },
    },
  };
}

const resolve = (github, baseRef) =>
  resolveBaseRef({ github, owner, repo, baseRef, contextsByBaseRef });

describe('resolveBaseRef', () => {
  test('allowlisted base returns without any lookup', async () => {
    for (const ref of Object.keys(contextsByBaseRef)) {
      const github = fakeGithub({});
      assert.equal(await resolve(github, ref), ref);
      assert.equal(github.calls.length, 0);
    }
  });

  test('stack on main resolves to main', async () => {
    const github = fakeGithub({ 'feat/a': [{ base: { ref: 'main' } }] });
    assert.equal(await resolve(github, 'feat/a'), 'main');
  });

  test('stack on a stable branch resolves to that stable branch', async () => {
    const github = fakeGithub({
      'feat/a': [{ base: { ref: 'stable/8.8' } }],
      'feat/b': [{ base: { ref: 'feat/a' } }],
    });
    assert.equal(await resolve(github, 'feat/b'), 'stable/8.8');
  });

  test('walks a multi-hop stack', async () => {
    const github = fakeGithub({
      'feat/a': [{ base: { ref: 'stable/8.10' } }],
      'feat/b': [{ base: { ref: 'feat/a' } }],
      'feat/c': [{ base: { ref: 'feat/b' } }],
    });
    assert.equal(await resolve(github, 'feat/c'), 'stable/8.10');
    assert.equal(github.calls.length, 3);
  });

  test('fails when no open PR has the base branch as head', async () => {
    await assert.rejects(resolve(fakeGithub({}), 'feat/gone'), /found 0/);
  });

  test('fails when several open PRs have the base branch as head', async () => {
    const github = fakeGithub({
      'feat/a': [{ base: { ref: 'main' } }, { base: { ref: 'stable/8.8' } }],
    });
    await assert.rejects(resolve(github, 'feat/a'), /found 2/);
  });

  test('fails on a cycle', async () => {
    const github = fakeGithub({
      'feat/a': [{ base: { ref: 'feat/b' } }],
      'feat/b': [{ base: { ref: 'feat/a' } }],
    });
    await assert.rejects(resolve(github, 'feat/a'), new RegExp(`${MAX_HOPS} hops`));
  });

  test('inherited object keys are not treated as allowed bases', async () => {
    await assert.rejects(resolve(fakeGithub({}), 'constructor'), /found 0/);
  });
});
