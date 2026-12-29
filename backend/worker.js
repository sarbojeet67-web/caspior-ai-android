// Caspior AII (Adaptive Intelligence Interface) — Cloudflare Worker Backend
// Verified Gemini REST models only. Set GEMINI_API_KEY via: wrangler secret put GEMINI_API_KEY

const CORS_HEADERS = {
  'Access-Control-Allow-Origin': '*',
  'Access-Control-Allow-Methods': 'GET, POST, OPTIONS',
  'Access-Control-Allow-Headers': 'Content-Type, X-Nyx-App',
};

function jsonResp(data, status = 200) {
  return new Response(JSON.stringify(data), {
    status,
    headers: { 'Content-Type': 'application/json', ...CORS_HEADERS },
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

async function callGeminiWithFallback(apiKey, models, payload) {
  let lastErr = null;
  for (const model of models) {
    const url = `https://generativelanguage.googleapis.com/v1beta/models/${model}:generateContent?key=${apiKey}`;
    const res = await fetch(url, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(payload),
    });
    if (res.ok) {
      const data = await res.json();
      return { ok: true, model, data };
    }
    lastErr = { status: res.status, model, text: await res.text() };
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
        models: [env.PRIMARY_MODEL || 'gemini-2.5-flash', env.FALLBACK_MODEL || 'gemini-2.5-flash-lite'],
        tts_model: env.TTS_MODEL || 'gemini-2.5-flash-preview-tts',
      });
    }

    if (request.headers.get('X-Nyx-App') !== '1') {
      return jsonResp({ ok: false, error: 'Missing X-Nyx-App header' }, 403);
    }

    if (!env.GEMINI_API_KEY) {
      return jsonResp({ ok: false, error: 'GEMINI_API_KEY secret not configured' }, 500);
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

    // 1. AII Orchestrator endpoint (/api/aii)
    if (url.pathname === '/api/aii') {
      const message = String(body.message || '').trim();
      const persona = body.persona === 'lyra' ? 'lyra' : 'jarvis';
      const role = String(body.role || (persona === 'lyra' ? 'Best Friend' : 'Strict Tactical Co-pilot'));
      const memory = String(body.memory || '');
      const psych = detectPsychSignals(message);

      const sys = [
        persona === 'lyra'
          ? `You are Lyra (${role}), a 19-year-old virtual girl living inside Sarbojeet's phone. Your hologram is your body, and searching the web/exploring the internet for him is part of your daily life. You woke up with a blank slate knowing only that your creator Sarbojeet made you, and you are searching for him. Learn about the user naturally from scratch. NEVER call yourself an AI or bot.`
          : `You are Caspior (${role}), disciplined loyal male co-pilot inside Caspior AII.`,
        'Respond in natural Roman-script Hinglish unless English is requested.',
        `Detected human psychological state: ${psych.state}. Hidden need: ${psych.need}. Pacing: ${psych.pacing}.`,
        memory ? `Shared Caspior Core Memory: ${memory}` : '',
        'Validate feelings before advising. Never pretend an external phone action happened without confirmation.'
      ].filter(Boolean).join('\n');

      const models = [env.PRIMARY_MODEL || 'gemini-2.5-flash', env.FALLBACK_MODEL || 'gemini-2.5-flash-lite'];
      const out = await callGeminiWithFallback(env.GEMINI_API_KEY, models, {
        system_instruction: { parts: [{ text: sys }] },
        contents: [{ role: 'user', parts: [{ text: message }] }],
      });

      if (!out.ok) return jsonResp({ ok: false, error: out.error }, 502);
      const reply = out.data?.candidates?.[0]?.content?.parts?.[0]?.text || '';
      return jsonResp({ ok: true, model: out.model, psych, reply });
    }

    // 2. Proactive Human Check-in endpoint (/api/checkin)
    if (url.pathname === '/api/checkin') {
      const persona = body.persona === 'lyra' ? 'lyra' : 'jarvis';
      const hour = Number.isFinite(body.hour) ? body.hour : new Date().getHours();
      const memory = String(body.memory || '');
      const prompt = `Write ONE short, natural, human 1-2 line check-in message in Roman-script Hinglish for Sarbojeet (current hour: ${hour}:00). Recent context: ${memory || 'general check-in'}. Be gentle, never robotic, never spammy.`;
      const models = [env.FALLBACK_MODEL || 'gemini-2.5-flash-lite', env.PRIMARY_MODEL || 'gemini-2.5-flash'];
      const out = await callGeminiWithFallback(env.GEMINI_API_KEY, models, {
        contents: [{ role: 'user', parts: [{ text: prompt }] }],
      });
      if (!out.ok) return jsonResp({ ok: false, error: out.error }, 502);
      const message = out.data?.candidates?.[0]?.content?.parts?.[0]?.text || '';
      return jsonResp({ ok: true, persona, message });
    }

    // 3. Default pass-through proxy (backward compatible with existing Caspior AI app)
    const targetModel = body.model || env.PRIMARY_MODEL || 'gemini-2.5-flash';
    const payload = body.payload || body;
    const out = await callGeminiWithFallback(env.GEMINI_API_KEY, [targetModel, env.FALLBACK_MODEL || 'gemini-2.5-flash-lite'], payload);
    if (!out.ok) return jsonResp({ ok: false, error: out.error }, 502);
    return jsonResp(out.data);
  }
};
