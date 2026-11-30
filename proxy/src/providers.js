import Anthropic from '@anthropic-ai/sdk';

// A provider turns a normalized request into an async stream of events:
//   { type: 'text', text }  ...  { type: 'done', usage: {input, output, cacheRead, cacheWrite}, model, stop }
// Errors are thrown as ProviderError with a `retryable` flag so the router can fall back.

export class ProviderError extends Error {
  constructor(message, { status = 0, retryable = false, code = 'provider_error' } = {}) {
    super(message);
    this.status = status;
    this.retryable = retryable;
    this.code = code;
  }
}

export function anthropicProvider(cfg, client) {
  const sdk = client || new Anthropic({ apiKey: cfg.anthropicKey, baseURL: cfg.anthropicBaseUrl, maxRetries: 1 });
  return {
    name: 'anthropic',
    enabled: Boolean(cfg.anthropicKey) || Boolean(client),
    async *stream(req, model) {
      const system = (req.system || []).map((b) => ({
        type: 'text',
        text: b.text,
        ...(b.cache ? { cache_control: { type: 'ephemeral' } } : {}),
      }));
      const params = {
        model,
        max_tokens: Math.min(req.maxTokens || cfg.maxOutputTokens, cfg.maxOutputTokens),
        system,
        messages: req.messages,
        output_config: { effort: req.effort || cfg.effort },
      };
      let stream;
      try {
        if (cfg.serverFallbacks) {
          stream = sdk.beta.messages.stream({ ...params, fallbacks: cfg.serverFallbacks, betas: ['server-side-fallback-2026-07-01'] });
        } else {
          stream = sdk.messages.stream(params);
        }
        for await (const ev of stream) {
          if (ev.type === 'content_block_delta' && ev.delta.type === 'text_delta') {
            yield { type: 'text', text: ev.delta.text };
          }
        }
        const msg = await stream.finalMessage();
        const u = msg.usage || {};
        yield {
          type: 'done',
          model: msg.model || model,
          stop: msg.stop_reason,
          usage: {
            input: u.input_tokens || 0,
            output: u.output_tokens || 0,
            cacheRead: u.cache_read_input_tokens || 0,
            cacheWrite: u.cache_creation_input_tokens || 0,
          },
        };
      } catch (e) {
        throw toProviderError(e);
      }
    },
  };
}

function toProviderError(e) {
  if (e instanceof ProviderError) return e;
  if (e instanceof Anthropic.APIError) {
    const status = e.status || 0;
    const retryable = status === 0 || status === 408 || status === 429 || status >= 500 || status === 529;
    const code = status === 401 || status === 403 ? 'auth' : status === 429 ? 'rate_limited' : status === 400 ? 'bad_request' : 'upstream';
    return new ProviderError(e.message, { status, retryable, code });
  }
  return new ProviderError(String(e && e.message || e), { retryable: true, code: 'network' });
}

// OpenRouter speaks the OpenAI-style chat completions wire format, so it is called over plain fetch.
export function openrouterProvider(cfg, fetchImpl = globalThis.fetch) {
  return {
    name: 'openrouter',
    enabled: Boolean(cfg.openrouterKey),
    async *stream(req, model) {
      const sys = (req.system || []).map((b) => b.text).join('\n\n');
      const messages = [
        ...(sys ? [{ role: 'system', content: sys }] : []),
        ...req.messages.map((m) => ({ role: m.role, content: typeof m.content === 'string' ? m.content : m.content.map((c) => c.text || '').join('') })),
      ];
      let res;
      try {
        res = await fetchImpl(`${cfg.openrouterBaseUrl}/chat/completions`, {
          method: 'POST',
          headers: { 'content-type': 'application/json', authorization: `Bearer ${cfg.openrouterKey}`, 'x-title': 'Senfo Imagine' },
          body: JSON.stringify({ model, messages, stream: true, max_tokens: Math.min(req.maxTokens || cfg.maxOutputTokens, cfg.maxOutputTokens), usage: { include: true } }),
        });
      } catch (e) {
        throw new ProviderError(String(e.message || e), { retryable: true, code: 'network' });
      }
      if (!res.ok) {
        const status = res.status;
        const text = await res.text().catch(() => '');
        throw new ProviderError(`openrouter ${status}: ${text.slice(0, 200)}`, { status, retryable: status === 429 || status >= 500, code: status === 401 ? 'auth' : 'upstream' });
      }
      let usage = { input: 0, output: 0, cacheRead: 0, cacheWrite: 0 };
      let stop = 'end_turn';
      let buf = '';
      const decoder = new TextDecoder();
      for await (const chunk of res.body) {
        buf += decoder.decode(chunk, { stream: true });
        let nl;
        while ((nl = buf.indexOf('\n')) >= 0) {
          const line = buf.slice(0, nl).trim();
          buf = buf.slice(nl + 1);
          if (!line.startsWith('data:')) continue;
          const data = line.slice(5).trim();
          if (data === '[DONE]') continue;
          let j;
          try { j = JSON.parse(data); } catch { continue; }
          if (j.error) throw new ProviderError(j.error.message || 'openrouter error', { retryable: false, code: 'upstream' });
          const c = j.choices && j.choices[0];
          const t = c && c.delta && c.delta.content;
          if (t) yield { type: 'text', text: t };
          if (c && c.finish_reason) stop = c.finish_reason === 'length' ? 'max_tokens' : c.finish_reason === 'content_filter' ? 'refusal' : 'end_turn';
          if (j.usage) usage = { input: j.usage.prompt_tokens || 0, output: j.usage.completion_tokens || 0, cacheRead: (j.usage.prompt_tokens_details && j.usage.prompt_tokens_details.cached_tokens) || 0, cacheWrite: 0 };
        }
      }
      yield { type: 'done', model, stop, usage };
    },
  };
}
