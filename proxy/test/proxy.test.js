import { test } from 'node:test';
import assert from 'node:assert/strict';
import { createServer, validate } from '../src/server.js';
import { loadConfig } from '../src/config.js';
import { Budget, costCents } from '../src/router.js';
import { ProviderError, openrouterProvider } from '../src/providers.js';

const DEV = 'device-abc123';

function fake(name, script) {
  return {
    name,
    enabled: true,
    calls: 0,
    async *stream(req, model) {
      this.calls++;
      yield* script(req, model);
    },
  };
}
const ok = (text) => async function* (req, model) {
  for (const t of text.split(' ')) yield { type: 'text', text: t + ' ' };
  yield { type: 'done', model, stop: 'end_turn', usage: { input: 1000, output: 200, cacheRead: 0, cacheWrite: 0 } };
};

async function start(cfgOver = {}, deps = {}) {
  const cfg = { ...loadConfig({}), ...cfgOver };
  const server = createServer(cfg, { log: () => {}, ...deps });
  await new Promise((r) => server.listen(0, r));
  const base = `http://127.0.0.1:${server.address().port}`;
  return { base, close: () => new Promise((r) => { server.closeAllConnections(); server.close(r); }) };
}

async function post(base, body, headers = {}) {
  const res = await fetch(`${base}/v1/generate`, {
    method: 'POST',
    headers: { 'content-type': 'application/json', 'x-senfo-device': DEV, ...headers },
    body: typeof body === 'string' ? body : JSON.stringify(body),
  });
  const text = await res.text();
  return { status: res.status, text, events: parseSse(text) };
}
function parseSse(text) {
  return text.split('\n\n').filter(Boolean).map((b) => {
    const ev = /event: (\w+)/.exec(b);
    const data = /data: (.*)/.exec(b);
    return ev ? { event: ev[1], data: JSON.parse(data[1]) } : null;
  }).filter(Boolean);
}
const msg = { messages: [{ role: 'user', content: 'make a calculator' }] };

test('streams deltas then done with usage and cost', async () => {
  const a = fake('anthropic', ok('app "Calc" icon=🧮'));
  const s = await start({}, { providers: [a] });
  const r = await post(s.base, { ...msg, tier: 'fast' });
  await s.close();
  assert.equal(r.status, 200);
  const text = r.events.filter((e) => e.event === 'delta').map((e) => e.data.t).join('');
  assert.equal(text.trim(), 'app "Calc" icon=🧮');
  const done = r.events.at(-1);
  assert.equal(done.event, 'done');
  assert.equal(done.data.tier, 'fast');
  assert.equal(done.data.model, 'claude-haiku-5-5');
  assert.ok(done.data.costCents > 0);
});

test('falls back to openrouter on retryable error before any text', async () => {
  const a = fake('anthropic', async function* () { throw new ProviderError('overloaded', { status: 529, retryable: true, code: 'upstream' }); });
  const o = fake('openrouter', ok('hello'));
  const s = await start({}, { providers: [a, o] });
  const r = await post(s.base, msg);
  await s.close();
  assert.deepEqual(r.events.map((e) => e.event), ['fallback', 'delta', 'done']);
  assert.equal(r.events.at(-1).data.provider, 'openrouter');
  assert.equal(r.events.at(-1).data.model, 'anthropic/claude-sonnet-5.5');
});

test('does not fall back after text was streamed', async () => {
  const a = fake('anthropic', async function* () { yield { type: 'text', text: 'app' }; throw new ProviderError('reset', { retryable: true }); });
  const o = fake('openrouter', ok('x'));
  const s = await start({}, { providers: [a, o] });
  const r = await post(s.base, msg);
  await s.close();
  assert.deepEqual(r.events.map((e) => e.event), ['delta', 'error']);
  assert.equal(o.calls, 0);
});

test('non-retryable error (bad request) is not retried', async () => {
  const a = fake('anthropic', async function* () { throw new ProviderError('bad', { status: 400, retryable: false, code: 'bad_request' }); });
  const o = fake('openrouter', ok('x'));
  const s = await start({}, { providers: [a, o] });
  const r = await post(s.base, msg);
  await s.close();
  assert.equal(r.events[0].event, 'error');
  assert.equal(r.events[0].data.code, 'bad_request');
  assert.equal(o.calls, 0);
});

test('no provider configured gives a clear error', async () => {
  const s = await start({}, { providers: [{ name: 'anthropic', enabled: false }] });
  const r = await post(s.base, msg);
  await s.close();
  assert.equal(r.events[0].data.code, 'not_configured');
});

test('auth key errors do not leak upstream message', async () => {
  const a = fake('anthropic', async function* () { throw new ProviderError('invalid x-api-key sk-ant-secret', { status: 401, code: 'auth' }); });
  const s = await start({}, { providers: [a] });
  const r = await post(s.base, msg);
  await s.close();
  assert.ok(!r.text.includes('sk-ant'));
});

test('rejects bad input', async () => {
  const s = await start({}, { providers: [fake('anthropic', ok('x'))] });
  assert.equal((await post(s.base, '{nope')).status, 400);
  assert.equal((await post(s.base, { messages: [] })).status, 400);
  assert.equal((await post(s.base, { messages: [{ role: 'system', content: 'x' }] })).status, 400);
  assert.equal((await post(s.base, { ...msg, tier: 'ultra' })).status, 400);
  assert.equal((await post(s.base, msg, { 'x-senfo-device': '' })).status, 400);
  assert.equal((await post(s.base, 'x'.repeat(500_000))).status, 413);
  await s.close();
});

test('requires app token when configured', async () => {
  const s = await start({ appTokens: ['secret-app-token'] }, { providers: [fake('anthropic', ok('x'))] });
  assert.equal((await post(s.base, msg)).status, 401);
  assert.equal((await post(s.base, msg, { authorization: 'Bearer secret-app-token' })).status, 200);
  await s.close();
});

test('daily budget cap blocks further calls and resets next day', async () => {
  let now = Date.parse('2026-12-01T10:00:00Z');
  const budget = new Budget(0.05, () => now);
  const s = await start({}, { providers: [fake('anthropic', ok('x'))], budget });
  assert.equal((await post(s.base, msg)).status, 200); // costs ~0.6c at standard rates
  const blocked = await post(s.base, msg);
  assert.equal(blocked.status, 429);
  now += 24 * 3600 * 1000;
  assert.equal((await post(s.base, msg)).status, 200);
  await s.close();
});

test('health lists enabled providers', async () => {
  const s = await start({}, { providers: [fake('anthropic', ok('x')), { name: 'openrouter', enabled: false }] });
  const r = await (await fetch(`${s.base}/health`)).json();
  await s.close();
  assert.deepEqual(r.providers, ['anthropic']);
});

test('cache reads are cheaper than fresh input', () => {
  const cfg = loadConfig({});
  const fresh = costCents(cfg, 'standard', { input: 10000, output: 0, cacheRead: 0, cacheWrite: 0 });
  const cached = costCents(cfg, 'standard', { input: 0, output: 0, cacheRead: 10000, cacheWrite: 0 });
  assert.ok(cached < fresh / 5);
});

test('validate forbids assistant prefill', () => {
  assert.match(validate({ messages: [{ role: 'user', content: 'a' }, { role: 'assistant', content: 'b' }] }), /prefill/);
});

test('openrouter provider parses SSE stream and usage', async () => {
  const lines = [
    'data: {"choices":[{"delta":{"content":"he"}}]}',
    ': keepalive',
    'data: {"choices":[{"delta":{"content":"llo"},"finish_reason":"stop"}]}',
    'data: {"choices":[],"usage":{"prompt_tokens":12,"completion_tokens":3}}',
    'data: [DONE]',
  ].join('\n') + '\n';
  const enc = new TextEncoder().encode(lines);
  const fetchImpl = async () => ({ ok: true, body: (async function* () { yield enc.slice(0, 20); yield enc.slice(20); })() });
  const p = openrouterProvider({ ...loadConfig({}), openrouterKey: 'k' }, fetchImpl);
  const out = [];
  for await (const ev of p.stream({ messages: [{ role: 'user', content: 'hi' }], system: [{ text: 's' }] }, 'm')) out.push(ev);
  assert.equal(out.filter((e) => e.type === 'text').map((e) => e.text).join(''), 'hello');
  assert.deepEqual(out.at(-1).usage, { input: 12, output: 3, cacheRead: 0, cacheWrite: 0 });
});
