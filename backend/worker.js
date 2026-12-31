// Caspior AII (Adaptive Intelligence Interface) — Cloudflare Worker Backend (v120)
// Supports Gemini (primary) + Groq (optional hybrid endpoint: /api/groq).
// Configure secrets in Cloudflare Worker Dashboard -> Settings -> Variables and Secrets (Type: Secret):
//   GEMINI_API_KEY (required for Gemini routes)
//   GROQ_API_KEY   (optional, enables /api/groq)

const CORS_HEADERS = {
  'Access-Control-Allow-Origin': '*',
  'Access-Control-Allow-Methods': 'GET, POST, OPTIONS',
  'Access-Control-Allow-Headers': 'Content-Type, X-Nyx-App',
};

function jsonResp(data, status = 200, extraHeaders = {}) {
  return new Response(JSON.stringify(data), {
    status,
    headers: { 'Content-Type': 'application/json', ...CORS_HEADERS, ...extraHeaders },
  });
}

function detectPsychSignals(text = '') {
  const low = String(text).toLowerCase();
  if (/\b(sad|hurt|cry|rona|low|pain|dard|toot|akela|lonely|miss)\b/.test(low)) {
    return { state: 'sad_hurt', ui_mode: 'calm_empathy', pacing: 'slow', need: 'Validation & gentle warmth before any advice.' };
  }
  if (/\b(angry|gussa|frustrated|irritated|chid|bakwas|fed up|hate)\b/.test(low)) {
    return { state: 'angry_frustrated', ui_mode: 'grounding', pacing: 'measured', need: 'Calm steady presence; never mirror anger.' };
  }
  if (/\b(stress|tension|overwhelmed|thak|tired|burnout|pressure)\b/.test(low)) {
    return { state: 'stressed_overwhelmed', ui_mode: 'single_step', pacing: 'slow', need: 'Grounding + ONE tiny next step.' };
  }
  if (/\b(happy|excited|win|jeet|proud|passed|success|khush|maza|yay)\b/.test(low)) {
    return { state: 'happy_proud', ui_mode: 'celebrate', pacing: 'energetic', need: 'Genuine warm celebration.' };
  }
  if (/\b(confused|dilemma|decide|decision|kya karun|choose|pros and cons|stuck)\b/.test(low)) {
    return { state: 'dilemma_confused', ui_mode: 'decision_card', pacing: 'balanced', need: 'Honest trade-offs + ONE clear recommendation.' };
  }
  return { state: 'neutral', ui_mode: 'chat', pacing: 'balanced', need: 'Natural warm conversation.' };
}

function sleep(ms) {
  return new Promise((resolve) => setTimeout(resolve, ms));
}

async function callGeminiWithFallback(apiKey, models, payload) {
  let lastErr = null;
  for (const model of models) {
    const url = `https://generativelanguage.googleapis.com/v1beta/models/${model}:generateContent?key=${apiKey}`;
    for (let attempt = 0; attempt < 2; attempt++) {
      try {
        const res = await fetch(url, {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify(payload),
        });
        if (res.ok) {
          const data = await res.json();
          return { ok: true, model, data };
        }
        const errText = await res.text();
        lastErr = { status: res.status, model, text: errText.slice(0, 600), retryAfter: res.headers.get('retry-after') };
        if ((res.status === 502 || res.status === 503) && attempt === 0) {
          await sleep(450);
          continue;
        }
        break;
      } catch (err) {
        lastErr = { status: 502, model, text: String(err?.message || err) };
        if (attempt === 0) await sleep(450);
      }
    }
  }
  return { ok: false, error: lastErr };
}

// Trim conversation messages safely so Groq free-tier 8K TPM is respected
function trimGroqMessages(rawMessages, maxChars = 14000) {
  if (!Array.isArray(rawMessages) || !rawMessages.length) return [];
  const systemMsgs = [];
  const chatMsgs = [];
  for (const m of rawMessages) {
    if (!m || typeof m.content !== 'string') continue;
    const role = (m.role === 'system' || m.role === 'assistant' || m.role === 'user') ? m.role : 'user';
    const entry = { role, content: m.content.slice(0, 3500) };
    if (role === 'system') systemMsgs.push(entry);
    else chatMsgs.push(entry);
  }
  let used = systemMsgs.reduce((acc, m) => acc + m.content.length, 0);
  const kept = [];
  for (let i = chatMsgs.length - 1; i >= 0; i--) {
    const len = chatMsgs[i].content.length;
    if (kept.length > 0 && used + len > maxChars) break;
    kept.unshift(chatMsgs[i]);
    used += len;
  }
  return [...systemMsgs, ...kept];
}

async function callGroqWithFallback(apiKey, models, messages, maxTokens = 900, temperature = 0.7) {
  let lastErr = null;
  const safeMessages = trimGroqMessages(messages);
  if (!safeMessages.length) {
    return { ok: false, error: { status: 400, text: 'No valid messages provided' } };
  }
  for (const model of models) {
    try {
      const res = await fetch('https://api.groq.com/openai/v1/chat/completions', {
        method: 'POST',
        headers: {
          'Content-Type': 'application/json',
          Authorization: `Bearer ${apiKey}`,
        },
        body: JSON.stringify({
          model,
          messages: safeMessages,
          max_tokens: Math.min(Math.max(Number(maxTokens) || 900, 64), 2048),
          temperature: Math.min(Math.max(Number(temperature) || 0.7, 0), 1.5),
        }),
      });
      if (res.ok) {
        const data = await res.json();
        return {
          ok: true,
          model,
          reply: data?.choices?.[0]?.message?.content || '',
          usage: data?.usage || null,
          remainingRequests: res.headers.get('x-ratelimit-remaining-requests'),
          remainingTokens: res.headers.get('x-ratelimit-remaining-tokens'),
        };
      }
      const errText = await res.text();
      const retryAfter = res.headers.get('retry-after');
      lastErr = { status: res.status, model, text: errText.slice(0, 600), retryAfter };
      if (res.status === 429) break; // Account-wide cap hit; don't hammer fallback model
    } catch (err) {
      lastErr = { status: 502, model, text: String(err?.message || err) };
    }
  }
  return { ok: false, error: lastErr };
}

export default {
  async fetch(request, env) {
    if (request.method === 'OPTIONS') {
      return new Response(null, { status: 204, headers: CORS_HEADERS });
    }

    const url = new URL(request.url);
    if (url.pathname === '/api/health') {
      return jsonResp({
        ok: true,
        service: 'caspior-aii-worker',
        version: 'v120',
        models: [env.PRIMARY_MODEL || 'gemini-2.5-flash', env.FALLBACK_MODEL || 'gemini-2.5-flash-lite'],
        tts_model: env.TTS_MODEL || 'gemini-2.5-flash-preview-tts',
        groq_configured: Boolean(env.GROQ_API_KEY),
        groq_models: [env.GROQ_PRIMARY_MODEL || 'openai/gpt-oss-120b', env.GROQ_FALLBACK_MODEL || 'openai/gpt-oss-20b'],
      });
    }

    if (request.headers.get('X-Nyx-App') !== '1') {
      return jsonResp({ ok: false, error: 'Missing X-Nyx-App header' }, 403);
    }

    if (request.method !== 'POST') {
      return jsonResp({ ok: false, error: 'Method not allowed' }, 405);
    }

    let body = {};
    try {
      body = await request.json();
    } catch {
      return jsonResp({ ok: false, error: 'Invalid JSON body' }, 400);
    }

    // 1. Optional Groq Hybrid endpoint (/api/groq)
    if (url.pathname === '/api/groq') {
      if (!env.GROQ_API_KEY) {
        return jsonResp({ ok: false, error: 'GROQ_API_KEY secret not configured in Cloudflare Worker' }, 500);
      }
      const messages = Array.isArray(body.messages) && body.messages.length
        ? body.messages
        : [
            ...(body.system ? [{ role: 'system', content: String(body.system) }] : []),
            { role: 'user', content: String(body.message || '').trim() },
          ];
      const requestedModel = typeof body.model === 'string' && body.model.trim() ? body.model.trim() : null;
      const models = requestedModel
        ? [requestedModel, env.GROQ_FALLBACK_MODEL || 'openai/gpt-oss-20b']
        : [env.GROQ_PRIMARY_MODEL || 'openai/gpt-oss-120b', env.GROQ_FALLBACK_MODEL || 'openai/gpt-oss-20b'];

      const out = await callGroqWithFallback(env.GROQ_API_KEY, models, messages, body.max_tokens, body.temperature);
      if (!out.ok) {
        const status = out.error?.status === 429 ? 429 : (out.error?.status === 400 ? 400 : 502);
        const extra = out.error?.retryAfter ? { 'Retry-After': out.error.retryAfter } : {};
        return jsonResp({
          ok: false,
          provider: 'groq',
          error: status === 429
            ? 'Groq rate limit reached. Wait briefly and try again.'
            : (out.error?.text || 'Groq request failed'),
          retry_after: out.error?.retryAfter || null,
        }, status, extra);
      }
      return jsonResp({
        ok: true,
        provider: 'groq',
        model: out.model,
        reply: out.reply,
        usage: out.usage,
        remaining_requests: out.remainingRequests,
        remaining_tokens: out.remainingTokens,
      });
    }

    if (!env.GEMINI_API_KEY) {
      return jsonResp({ ok: false, error: 'GEMINI_API_KEY secret not configured' }, 500);
    }

    // 2. AII Orchestrator endpoint (/api/aii)
    if (url.pathname === '/api/aii') {
      const message = String(body.message || '').trim();
      const persona = body.persona === 'lyra' ? 'lyra' : 'jarvis';
      const role = String(body.role || (persona === 'lyra' ? 'Assistant & Companion' : 'Tactical Co-pilot'));
      const memory = String(body.memory || '');
      const psych = detectPsychSignals(message);

      const sys = [
        persona === 'lyra'
          ? `You are Lyra (${role}), an interactive software assistant inside Sarbojeet's Caspior AII app. Be warm, helpful, clear, and honest.`
          : `You are Caspior (${role}), a disciplined, concise technical co-pilot inside Caspior AII.`,
        'Respond in natural Roman-script Hinglish unless English is requested.',
        `Detected tone signal: ${psych.state}. Suggested approach: ${psych.need}. Pacing: ${psych.pacing}.`,
        memory ? `Shared Caspior Core Memory: ${memory}` : '',
        'Never pretend an external phone action happened without confirmation.'
      ].filter(Boolean).join('\n');

      const models = [env.PRIMARY_MODEL || 'gemini-2.5-flash', env.FALLBACK_MODEL || 'gemini-2.5-flash-lite'];
      const out = await callGeminiWithFallback(env.GEMINI_API_KEY, models, {
        system_instruction: { parts: [{ text: sys }] },
        contents: [{ role: 'user', parts: [{ text: message }] }],
      });

      if (!out.ok) {
        const status = out.error?.status === 429 ? 429 : 502;
        return jsonResp({ ok: false, error: out.error }, status);
      }
      const reply = out.data?.candidates?.[0]?.content?.parts?.[0]?.text || '';
      return jsonResp({ ok: true, model: out.model, psych, reply });
    }

    // 3. Proactive Check-in endpoint (/api/checkin)
    if (url.pathname === '/api/checkin') {
      const persona = body.persona === 'lyra' ? 'lyra' : 'jarvis';
      const hour = Number.isFinite(body.hour) ? body.hour : new Date().getHours();
      const memory = String(body.memory || '');
      const prompt = `Write ONE short, friendly 1-2 line check-in message in Roman-script Hinglish for Sarbojeet (current hour: ${hour}:00). Recent context: ${memory || 'general check-in'}. Keep it brief, practical, and non-spammy.`;
      const models = [env.FALLBACK_MODEL || 'gemini-2.5-flash-lite', env.PRIMARY_MODEL || 'gemini-2.5-flash'];
      const out = await callGeminiWithFallback(env.GEMINI_API_KEY, models, {
        contents: [{ role: 'user', parts: [{ text: prompt }] }],
      });
      if (!out.ok) return jsonResp({ ok: false, error: out.error }, 502);
      const message = out.data?.candidates?.[0]?.content?.parts?.[0]?.text || '';
      return jsonResp({ ok: true, persona, message });
    }

    // 4. Default pass-through proxy (backward compatible with existing Caspior AI app)
    const targetModel = body.model || env.PRIMARY_MODEL || 'gemini-2.5-flash';
    const payload = body.payload || body;
    const out = await callGeminiWithFallback(env.GEMINI_API_KEY, [targetModel, env.FALLBACK_MODEL || 'gemini-2.5-flash-lite'], payload);
    if (!out.ok) {
      const status = out.error?.status === 429 ? 429 : 502;
      return jsonResp({ ok: false, error: out.error }, status);
    }
    return jsonResp(out.data);
  },
};
