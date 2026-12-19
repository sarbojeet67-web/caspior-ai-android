/**
 * Caspior AI — In-App Smart Agent Module (smart-agent.js)
 * Pure Vanilla ES6+ JavaScript | Zero dependencies | Chrome & Capacitor 6 Android WebView safe
 * Exposes: window.CaspiorSmartAgent
 */
(function (global) {
  'use strict';

  const STORAGE_PREFIX = 'caspior_agent_';
  const PROXY_URL = 'https://nyx-lyra-api.sanju-ai.workers.dev';
  const MODEL_FALLBACK_ORDER = [
    'gemini-3.5-flash-lite',
    'gemini-3.6-flash',
    'gemini-3.8-flash',
    'gemini-2.5-flash',
    'gemini-2.5-flash-lite',
    'gemini-2.0-flash'
  ];

  const STORAGE_KEYS = {
    PLAN: STORAGE_PREFIX + 'plan',
    FORM: STORAGE_PREFIX + 'form',
    ACTIONS: STORAGE_PREFIX + 'actions',
    MEMORIES: STORAGE_PREFIX + 'memories',
    HISTORY: STORAGE_PREFIX + 'history',
    SETTINGS: STORAGE_PREFIX + 'settings'
  };

  const VALID_STEP_STATUSES = ['pending', 'active', 'done', 'needs_input'];

  const PERSONA_PROFILES = {
    jarvis: {
      id: 'jarvis',
      displayName: 'Caspior',
      role: 'Male Hinglish strategist — sharp, tactical, structured, respectful, action-oriented.',
      toneHint: 'Reply in crisp natural Hinglish (Hindi + English in Roman script). Think like a tactical strategist.'
    },
    lyra: {
      id: 'lyra',
      displayName: 'Lyra',
      role: 'Female Hinglish best friend — warm, empathetic, upbeat, organized, supportive.',
      toneHint: 'Reply in warm, friendly natural Hinglish (Hindi + English in Roman script). Sound like a helpful best friend.'
    }
  };

  /* -------------------------------------------------------------------------- */
  /* Utility Helpers                                                            */
  /* -------------------------------------------------------------------------- */

  function uid(prefix) {
    return (prefix || 'id') + '_' + Date.now().toString(36) + '_' + Math.random().toString(36).slice(2, 7);
  }

  function escapeHtml(str) {
    if (str === null || str === undefined) return '';
    return String(str)
      .replace(/&/g, '&amp;')
      .replace(/</g, '&lt;')
      .replace(/>/g, '&gt;')
      .replace(/"/g, '&quot;')
      .replace(/'/g, '&#39;');
  }

  function safeJsonParse(raw, fallback) {
    if (!raw || typeof raw !== 'string') return fallback;
    try {
      return JSON.parse(raw);
    } catch (_) {
      return fallback;
    }
  }

  function storageGet(key, fallback) {
    try {
      const val = global.localStorage.getItem(key);
      return val === null ? fallback : safeJsonParse(val, fallback);
    } catch (_) {
      return fallback;
    }
  }

  function storageSet(key, value) {
    try {
      global.localStorage.setItem(key, JSON.stringify(value));
      return true;
    } catch (_) {
      return false;
    }
  }

  function storageRemove(key) {
    try {
      global.localStorage.removeItem(key);
    } catch (_) {
      // Ignore storage errors in private/restricted WebViews
    }
  }

  function sanitizeExternalUrl(url) {
    if (!url || typeof url !== 'string') return '';
    const trimmed = url.trim();
    if (!trimmed || /^(none|null|n\/a|undefined)$/i.test(trimmed)) return '';
    try {
      const parsed = new URL(trimmed, 'https://example.invalid');
      if (parsed.origin === 'https://example.invalid' && !/^https?:\/\//i.test(trimmed)) {
        if (/^[a-z0-9.-]+\.[a-z]{2,}(\/.*)?$/i.test(trimmed)) {
          return 'https://' + trimmed;
        }
        return '';
      }
      if (parsed.protocol === 'http:' || parsed.protocol === 'https:') {
        return parsed.href;
      }
      return '';
    } catch (_) {
      return '';
    }
  }

  function sanitizePhoneForCall(num) {
    if (!num) return '';
    const cleaned = String(num).trim().replace(/[^\d+]/g, '');
    return cleaned.replace(/(?!^)\+/g, '');
  }

  function sanitizePhoneForWhatsApp(num) {
    if (!num) return '';
    let digits = String(num).replace(/\D/g, '');
    if (digits.length === 10 && /^[6-9]/.test(digits)) {
      digits = '91' + digits;
    }
    return digits;
  }

  function legacyCopy(text) {
    try {
      const ta = document.createElement('textarea');
      ta.value = text;
      ta.setAttribute('readonly', '');
      ta.style.position = 'fixed';
      ta.style.opacity = '0';
      ta.style.left = '-9999px';
      document.body.appendChild(ta);
      ta.select();
      const ok = document.execCommand('copy');
      document.body.removeChild(ta);
      return ok;
    } catch (_) {
      return false;
    }
  }

  function copyToClipboard(text) {
    if (global.navigator && global.navigator.clipboard && global.navigator.clipboard.writeText) {
      return global.navigator.clipboard.writeText(text).catch(function () {
        return legacyCopy(text);
      });
    }
    return Promise.resolve(legacyCopy(text));
  }

  function openUriSafely(uri, openNewTab) {
    if (!uri) return false;
    try {
      if (openNewTab) {
        const win = global.open(uri, '_blank', 'noopener,noreferrer');
        if (win) return true;
      }
      const a = document.createElement('a');
      a.href = uri;
      if (openNewTab) {
        a.target = '_blank';
        a.rel = 'noopener noreferrer';
      }
      a.style.display = 'none';
      document.body.appendChild(a);
      a.click();
      document.body.removeChild(a);
      return true;
    } catch (_) {
      return false;
    }
  }

  /* -------------------------------------------------------------------------- */
  /* State & Lifecycle Management                                               */
  /* -------------------------------------------------------------------------- */

  const DEFAULT_FORM_STATE = {
    active: false,
    questions: [],
    answers: {},
    currentIndex: 0,
    formTitle: '',
    formUrl: '',
    reason: '',
    completed: false
  };

  const state = {
    initialized: false,
    persona: 'jarvis',
    agentMode: false,
    processing: false,
    timeoutMs: 18000,
    container: null,
    boundContainers: new WeakSet(),
    activePlan: null,
    formAgent: Object.assign({}, DEFAULT_FORM_STATE),
    pendingActions: [],
    memories: {},
    recentMemoryEvents: [],
    history: [],
    toastTimer: null,
    callbacks: {
      onStart: null,
      onStep: null,
      onComplete: null,
      onError: null,
      onModeChange: null,
      onFormSync: null,
      onMemorySave: null
    }
  };

  function emit(eventName, payload) {
    const cb = state.callbacks[eventName];
    if (typeof cb === 'function') {
      try {
        cb(payload);
      } catch (err) {
        console.warn('[CaspiorSmartAgent] Callback error in ' + eventName + ':', err);
      }
    }
  }

  function setProcessing(isProcessing, meta) {
    state.processing = Boolean(isProcessing);
    if (typeof global.setBgProcessing === 'function') {
      try {
        global.setBgProcessing(state.processing);
      } catch (_) {}
    }
    if (state.processing) {
      emit('onStart', meta || {});
    }
  }

  function syncGlobalFormAgent() {
    const exported = {
      active: Boolean(state.formAgent.active),
      questions: state.formAgent.questions.slice(),
      answers: Object.assign({}, state.formAgent.answers),
      currentIndex: Number(state.formAgent.currentIndex) || 0,
      formTitle: state.formAgent.formTitle || '',
      formUrl: state.formAgent.formUrl || '',
      reason: state.formAgent.reason || ''
    };
    if (global.formAgent && typeof global.formAgent === 'object') {
      Object.assign(global.formAgent, exported);
    } else {
      global.formAgent = exported;
    }
    emit('onFormSync', exported);
  }

  function persistAll() {
    storageSet(STORAGE_KEYS.PLAN, state.activePlan);
    storageSet(STORAGE_KEYS.FORM, state.formAgent);
    storageSet(STORAGE_KEYS.ACTIONS, state.pendingActions);
    storageSet(STORAGE_KEYS.MEMORIES, state.memories);
    storageSet(STORAGE_KEYS.HISTORY, state.history.slice(-20));
    storageSet(STORAGE_KEYS.SETTINGS, {
      persona: state.persona,
      agentMode: state.agentMode
    });
  }

  function restoreFromStorage() {
    const settings = storageGet(STORAGE_KEYS.SETTINGS, null);
    if (settings && typeof settings === 'object') {
      if (settings.persona && PERSONA_PROFILES[settings.persona]) {
        state.persona = settings.persona;
      }
      if (typeof settings.agentMode === 'boolean') {
        state.agentMode = settings.agentMode;
      }
    }

    const savedPlan = storageGet(STORAGE_KEYS.PLAN, null);
    if (savedPlan && typeof savedPlan === 'object' && Array.isArray(savedPlan.steps)) {
      state.activePlan = savedPlan;
    }

    const savedForm = storageGet(STORAGE_KEYS.FORM, null);
    if (savedForm && typeof savedForm === 'object' && Array.isArray(savedForm.questions)) {
      state.formAgent = Object.assign({}, DEFAULT_FORM_STATE, savedForm);
      syncGlobalFormAgent();
    } else if (global.formAgent && global.formAgent.active && Array.isArray(global.formAgent.questions)) {
      state.formAgent = Object.assign({}, DEFAULT_FORM_STATE, global.formAgent);
    }

    const savedActions = storageGet(STORAGE_KEYS.ACTIONS, []);
    if (Array.isArray(savedActions)) {
      state.pendingActions = savedActions;
    }

    const savedMemories = storageGet(STORAGE_KEYS.MEMORIES, {});
    if (savedMemories && typeof savedMemories === 'object' && !Array.isArray(savedMemories)) {
      state.memories = savedMemories;
    }

    const savedHistory = storageGet(STORAGE_KEYS.HISTORY, []);
    if (Array.isArray(savedHistory)) {
      state.history = savedHistory;
    }
  }

  function showToast(msg) {
    if (!state.container) return;
    let slot = state.container.querySelector('[data-ca-toast-slot]');
    if (!slot) {
      renderCurrent();
      slot = state.container.querySelector('[data-ca-toast-slot]');
    }
    if (!slot) return;
    slot.innerHTML = '<div class="caspior-agent-toast text-xs px-3 py-2 rounded-xl bg-cyan-500/20 border border-cyan-400/40 text-cyan-100 mb-2">' + escapeHtml(msg) + '</div>';
    if (state.toastTimer) clearTimeout(state.toastTimer);
    state.toastTimer = setTimeout(function () {
      if (slot) slot.innerHTML = '';
    }, 2800);
  }

  /* -------------------------------------------------------------------------- */
  /* 1. Intent Router (detectIntent)                                            */
  /* -------------------------------------------------------------------------- */

  function detectIntent(text) {
    const raw = String(text || '').trim();
    const lower = raw.toLowerCase();

    if (!raw) {
      return {
        intent: 'normal_chat',
        category: 'chat',
        subType: null,
        confidence: 1,
        requiresAgentMode: false,
        entities: {}
      };
    }

    const phoneMatch = raw.match(/(?:\+?\d[\d\s\-()]{7,16}\d)/);
    const emailMatch = raw.match(/[a-zA-Z0-9._%+-]+@[a-zA-Z0-9.-]+\.[a-zA-Z]{2,}/);
    const urlMatch = raw.match(/https?:\/\/[^\s]+/i);

    const entities = {
      phone: phoneMatch ? phoneMatch[0].trim() : null,
      email: emailMatch ? emailMatch[0].trim() : null,
      url: urlMatch ? urlMatch[0].trim() : null
    };

    if (/\b(remember|save\s+memory|yaad\s+rakh(?:na|o)?|note\s+kar(?:lo|o)?|save\s+kar(?:lo|o)?)\b/i.test(lower)) {
      return {
        intent: 'memory_update',
        category: 'memory',
        subType: 'save_memory',
        confidence: 0.9,
        requiresAgentMode: false,
        entities: entities
      };
    }

    if (/\b(whatsapp|wa\.me|wp\s+kar|whatsapp\s+(?:bhej|send|message|msg|kar))\b/i.test(lower)) {
      return {
        intent: 'whatsapp_action',
        category: 'external_action',
        subType: 'whatsapp',
        confidence: 0.94,
        requiresAgentMode: true,
        entities: entities
      };
    }

    if (/\b(call\s+(?:kar|karo|lagao|to|him|her|mom|dad)|dial\s+|phone\s+laga)\b/i.test(lower) || (/^call\b/i.test(lower) && raw.length < 60)) {
      return {
        intent: 'call_action',
        category: 'external_action',
        subType: 'call',
        confidence: 0.92,
        requiresAgentMode: true,
        entities: entities
      };
    }

    if (/\b(email|e-mail|mail\s+(?:bhej|likh|draft|kar)|gmail|subject\s*:)\b/i.test(lower)) {
      return {
        intent: 'email_action',
        category: 'external_action',
        subType: 'email',
        confidence: 0.91,
        requiresAgentMode: true,
        entities: entities
      };
    }

    if (/\b(form\s+(?:fill|bhar|bharna|complete|apply)|fill\s+(?:this|the|my)?\s*form|application\s+form|step\s+by\s+step\s+form|resume\s+form)\b/i.test(lower)) {
      return {
        intent: 'form_filling',
        category: 'form',
        subType: 'guided_form',
        confidence: 0.9,
        requiresAgentMode: true,
        entities: entities
      };
    }

    if (/\b(study\s+plan|timetable|time\s+table|revision\s+plan|exam\s+prep|schedule\s+bana|reminder|yaad\s+dila|padhai\s+ka\s+plan|syllabus\s+plan)\b/i.test(lower)) {
      return {
        intent: 'reminder_study_plan',
        category: 'planner',
        subType: /study|exam|syllabus|padhai|revision/i.test(lower) ? 'study_plan' : 'reminder',
        confidence: 0.89,
        requiresAgentMode: true,
        entities: entities
      };
    }

    if (/\b(plan\s+(?:bana|kar|for)|step[\s-]by[\s-]step|roadmap|workflow|checklist|strategy|project\s+plan|action\s+plan|task\s+breakdown)\b/i.test(lower)) {
      return {
        intent: 'multi_step_plan',
        category: 'planner',
        subType: 'task_planner',
        confidence: 0.86,
        requiresAgentMode: true,
        entities: entities
      };
    }

    return {
      intent: 'normal_chat',
      category: 'chat',
      subType: null,
      confidence: 0.78,
      requiresAgentMode: false,
      entities: entities
    };
  }

  /* -------------------------------------------------------------------------- */
  /* LLM Proxy Client (with Model Fallback & Timeout)                           */
  /* -------------------------------------------------------------------------- */

  function buildSystemInstruction(intentResult) {
    const profile = PERSONA_PROFILES[state.persona] || PERSONA_PROFILES.jarvis;
    const memEntries = Object.entries(state.memories);
    const memContext = memEntries.length
      ? '\nSaved User Memories:\n' + memEntries.map(function (e) { return '- ' + e[0] + ': ' + e[1]; }).join('\n')
      : '';

    const activePlanContext = state.activePlan
      ? '\nActive Plan: "' + state.activePlan.title + '" (' +
        state.activePlan.steps.filter(function (s) { return s.status === 'done'; }).length +
        '/' + state.activePlan.steps.length + ' steps completed).'
      : '';

    return [
      'You are ' + profile.displayName + ' (' + profile.role + ') inside Caspior AI.',
      profile.toneHint,
      'Detected intent: ' + intentResult.intent + (intentResult.subType ? ' (' + intentResult.subType + ')' : '') + '.',
      memContext,
      activePlanContext,
      '',
      'SUPPORTED STRUCTURED TAGS (emit on separate lines ONLY when requested or helpful):',
      '1. [AGENT_PLAN|Title|url-or-none|Step1;;Step2;;Step3|Missing1;;Missing2]',
      '2. [WHATSAPP|number|message]',
      '3. [CALL|number]',
      '4. [EMAIL_DRAFT|to|subject|body]',
      '5. [SAVE_MEM|key|value]',
      '',
      'For step-by-step form filling requests when no form is active, include a ```form_json ... ``` block:',
      '{"formTitle":"...","formUrl":"...","reason":"...","questions":[{"id":"full_name","label":"Full Name","type":"text","required":true}]}',
      'Never pretend an external action already fired; always output the tag so the user can confirm.'
    ].join('\n');
  }

  function extractGeminiText(data) {
    if (!data) return '';
    if (typeof data === 'string') return data;
    if (data.text && typeof data.text === 'string') return data.text;
    const candidates = data.candidates || (data.response && data.response.candidates);
    if (Array.isArray(candidates) && candidates.length > 0) {
      const parts = candidates[0] && candidates[0].content && candidates[0].content.parts;
      if (Array.isArray(parts)) {
        return parts.map(function (p) { return p.text || ''; }).join('');
      }
    }
    return '';
  }

  async function callLLM(payloadOrMessages, options) {
    const opts = options || {};
    const timeoutMs = Number(opts.timeoutMs) || state.timeoutMs;
    const models = Array.isArray(opts.models) && opts.models.length ? opts.models : MODEL_FALLBACK_ORDER;

    let payload;
    if (Array.isArray(payloadOrMessages)) {
      payload = { contents: payloadOrMessages };
    } else if (payloadOrMessages && typeof payloadOrMessages === 'object' && payloadOrMessages.contents) {
      payload = payloadOrMessages;
    } else {
      payload = {
        contents: [{ role: 'user', parts: [{ text: String(payloadOrMessages || '') }] }]
      };
    }

    if (opts.systemInstruction && !payload.systemInstruction) {
      payload.systemInstruction = {
        parts: [{ text: String(opts.systemInstruction) }]
      };
    }

    const errors = [];

    for (let i = 0; i < models.length; i++) {
      const model = models[i];
      const controller = typeof AbortController !== 'undefined' ? new AbortController() : null;
      const timer = controller
        ? setTimeout(function () { controller.abort(); }, timeoutMs)
        : null;

      emit('onStep', {
        phase: 'llm_attempt',
        model: model,
        attempt: i + 1,
        totalModels: models.length
      });

      try {
        const response = await fetch(PROXY_URL, {
          method: 'POST',
          headers: {
            'Content-Type': 'application/json',
            'X-Nyx-App': '1'
          },
          body: JSON.stringify({
            model: model,
            payload: payload
          }),
          signal: controller ? controller.signal : undefined
        });

        if (timer) clearTimeout(timer);

        if (response.status === 429 || response.status >= 500 || !response.ok) {
          const errText = await response.text().catch(function () { return ''; });
          errors.push({ model: model, status: response.status, message: errText || ('HTTP ' + response.status) });
          continue;
        }

        const data = await response.json();
        const text = extractGeminiText(data);
        if (!text) {
          errors.push({ model: model, status: 200, message: 'Empty response from model' });
          continue;
        }

        return {
          ok: true,
          model: model,
          text: text,
          raw: data,
          fallbackUsed: i > 0,
          attempts: i + 1
        };
      } catch (err) {
        if (timer) clearTimeout(timer);
        errors.push({
          model: model,
          status: 0,
          message: err && err.name === 'AbortError'
            ? 'Request timed out after ' + timeoutMs + 'ms'
            : (err && err.message) || 'Network error'
        });
      }
    }

    const finalError = new Error('All fallback models failed (' + errors.map(function (e) { return e.model + ':' + e.status; }).join(', ') + ')');
    finalError.details = errors;
    throw finalError;
  }

  /* -------------------------------------------------------------------------- */
  /* Structured Tag & Form Parser                                               */
  /* -------------------------------------------------------------------------- */

  function parseAgentTags(rawText) {
    const source = String(rawText || '');
    const plans = [];
    const actions = [];
    const memories = [];
    const forms = [];

    let cleanText = source.replace(/```form_json\s*([\s\S]*?)```/gi, function (_, jsonBody) {
      const parsed = safeJsonParse(jsonBody.trim(), null);
      if (parsed && Array.isArray(parsed.questions) && parsed.questions.length > 0) {
        forms.push(parsed);
      }
      return '';
    });

    const tagRegex = /\[(AGENT_PLAN|WHATSAPP|CALL|EMAIL_DRAFT|SAVE_MEM)\s*\|([^\]]+)\]/g;
    cleanText = cleanText.replace(tagRegex, function (_, tagName, body) {
      const parts = body.split('|');

      if (tagName === 'AGENT_PLAN') {
        const title = (parts[0] || 'Action Plan').trim();
        const url = sanitizeExternalUrl(parts[1] || '');
        const rawSteps = (parts[2] || '').split(';;').map(function (s) { return s.trim(); }).filter(Boolean);
        const rawMissing = (parts[3] || '').split(';;').map(function (s) { return s.trim(); }).filter(function (s) {
          return Boolean(s) && !/^(none|null|n\/a)$/i.test(s);
        });
        plans.push({
          title: title,
          url: url,
          steps: rawSteps,
          missingInputs: rawMissing
        });
      } else if (tagName === 'WHATSAPP') {
        actions.push({
          type: 'whatsapp',
          number: (parts[0] || '').trim(),
          message: parts.slice(1).join('|').trim()
        });
      } else if (tagName === 'CALL') {
        actions.push({
          type: 'call',
          number: (parts[0] || '').trim()
        });
      } else if (tagName === 'EMAIL_DRAFT') {
        actions.push({
          type: 'email',
          to: (parts[0] || '').trim(),
          subject: (parts[1] || '').trim(),
          body: parts.slice(2).join('|').trim()
        });
      } else if (tagName === 'SAVE_MEM') {
        const key = (parts[0] || '').trim();
        const value = parts.slice(1).join('|').trim();
        if (key && value) {
          memories.push({ key: key, value: value });
        }
      }
      return '';
    });

    cleanText = cleanText.replace(/\n{3,}/g, '\n\n').trim();

    return {
      cleanText: cleanText,
      plans: plans,
      actions: actions,
      memories: memories,
      forms: forms
    };
  }

  /* -------------------------------------------------------------------------- */
  /* 2. Multi-Step Task Planner                                                 */
  /* -------------------------------------------------------------------------- */

  function createPlan(planData) {
    const input = typeof planData === 'string'
      ? { title: planData, steps: [planData] }
      : (planData || {});

    const rawSteps = Array.isArray(input.steps) ? input.steps : [];
    const normalizedSteps = rawSteps.map(function (step, idx) {
      if (typeof step === 'string') {
        return {
          id: uid('step'),
          index: idx,
          label: step.trim(),
          status: idx === 0 ? 'active' : 'pending',
          note: ''
        };
      }
      const status = VALID_STEP_STATUSES.indexOf(step.status) !== -1
        ? step.status
        : (idx === 0 ? 'active' : 'pending');
      return {
        id: step.id || uid('step'),
        index: idx,
        label: String(step.label || step.title || ('Step ' + (idx + 1))).trim(),
        status: status,
        note: step.note ? String(step.note) : ''
      };
    });

    const missingInputs = Array.isArray(input.missingInputs)
      ? input.missingInputs.map(function (m) {
          if (typeof m === 'string') {
            return { id: uid('miss'), label: m.trim(), value: '', resolved: false };
          }
          return {
            id: m.id || uid('miss'),
            label: String(m.label || 'Input needed').trim(),
            value: m.value ? String(m.value) : '',
            resolved: Boolean(m.resolved)
          };
        })
      : [];

    if (missingInputs.some(function (m) { return !m.resolved; }) && normalizedSteps.length > 0 && normalizedSteps[0].status === 'active') {
      normalizedSteps[0].status = 'needs_input';
    }

    state.activePlan = {
      id: input.id || uid('plan'),
      title: String(input.title || 'Smart Action Plan').trim(),
      url: sanitizeExternalUrl(input.url || ''),
      steps: normalizedSteps,
      missingInputs: missingInputs,
      createdAt: new Date().toISOString(),
      updatedAt: new Date().toISOString()
    };

    persistAll();
    emit('onStep', { phase: 'plan_created', plan: state.activePlan });
    renderCurrent();
    return state.activePlan;
  }

  function updatePlanStep(stepIdOrIndex, status, note) {
    if (!state.activePlan || !Array.isArray(state.activePlan.steps)) return null;
    if (VALID_STEP_STATUSES.indexOf(status) === -1) return null;

    let targetIndex = -1;
    if (typeof stepIdOrIndex === 'number') {
      targetIndex = stepIdOrIndex;
    } else {
      targetIndex = state.activePlan.steps.findIndex(function (s) {
        return s.id === stepIdOrIndex || String(s.index) === String(stepIdOrIndex);
      });
    }
    if (targetIndex < 0 || targetIndex >= state.activePlan.steps.length) return null;

    const step = state.activePlan.steps[targetIndex];
    step.status = status;
    if (typeof note === 'string') step.note = note;

    if (status === 'done') {
      const nextPending = state.activePlan.steps.find(function (s, idx) {
        return idx > targetIndex && s.status === 'pending';
      });
      if (nextPending) nextPending.status = 'active';
    }

    state.activePlan.updatedAt = new Date().toISOString();
    persistAll();
    emit('onStep', { phase: 'plan_step_updated', step: step, plan: state.activePlan });

    const allDone = state.activePlan.steps.length > 0 && state.activePlan.steps.every(function (s) {
      return s.status === 'done';
    });
    if (allDone) {
      emit('onComplete', { type: 'plan', plan: state.activePlan });
    }

    renderCurrent();
    return state.activePlan;
  }

  function provideMissingInput(missingIdOrIndex, value) {
    if (!state.activePlan || !Array.isArray(state.activePlan.missingInputs)) return null;
    const trimmed = String(value || '').trim();
    if (!trimmed) return null;

    let target = null;
    if (typeof missingIdOrIndex === 'number') {
      target = state.activePlan.missingInputs[missingIdOrIndex];
    } else {
      target = state.activePlan.missingInputs.find(function (m) { return m.id === missingIdOrIndex; });
    }
    if (!target) return null;

    target.value = trimmed;
    target.resolved = true;
    saveMemory('plan_' + target.label.toLowerCase().replace(/[^a-z0-9]+/g, '_'), trimmed);

    const remaining = state.activePlan.missingInputs.some(function (m) { return !m.resolved; });
    if (!remaining) {
      state.activePlan.steps.forEach(function (s) {
        if (s.status === 'needs_input') s.status = 'active';
      });
    }

    state.activePlan.updatedAt = new Date().toISOString();
    persistAll();
    renderCurrent();
    return state.activePlan;
  }

  function addPlanStep(label) {
    if (!state.activePlan) return null;
    const trimmed = String(label || '').trim();
    if (!trimmed) return null;
    const idx = state.activePlan.steps.length;
    const hasActive = state.activePlan.steps.some(function (s) { return s.status === 'active'; });
    state.activePlan.steps.push({
      id: uid('step'),
      index: idx,
      label: trimmed,
      status: hasActive ? 'pending' : 'active',
      note: ''
    });
    state.activePlan.updatedAt = new Date().toISOString();
    persistAll();
    renderCurrent();
    return state.activePlan;
  }

  /* -------------------------------------------------------------------------- */
  /* 3. Resumable Step-by-Step Form Filler                                      */
  /* -------------------------------------------------------------------------- */

  function normalizeQuestion(q, idx) {
    if (typeof q === 'string') {
      const lower = q.toLowerCase();
      let type = 'text';
      if (lower.indexOf('email') !== -1) type = 'email';
      else if (lower.indexOf('phone') !== -1 || lower.indexOf('mobile') !== -1 || lower.indexOf('number') !== -1) type = 'tel';
      else if (lower.indexOf('date') !== -1 || lower.indexOf('dob') !== -1) type = 'date';
      else if (lower.indexOf('url') !== -1 || lower.indexOf('link') !== -1) type = 'url';
      return {
        id: 'q_' + idx,
        label: q.trim(),
        type: type,
        required: true,
        placeholder: '',
        hint: '',
        options: null,
        pattern: null
      };
    }
    return {
      id: q.id || ('q_' + idx),
      label: String(q.label || q.question || ('Field ' + (idx + 1))).trim(),
      type: q.type || 'text',
      required: q.required !== false,
      placeholder: q.placeholder || '',
      hint: q.hint || '',
      options: Array.isArray(q.options) ? q.options : null,
      pattern: q.pattern || null
    };
  }

  function validateFormAnswer(question, value) {
    const val = String(value === undefined || value === null ? '' : value).trim();

    if (question.required && !val) {
      return { valid: false, error: 'Yeh field zaroori hai (required).' };
    }
    if (!val) return { valid: true, value: '' };

    if (question.type === 'email' && !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(val)) {
      return { valid: false, error: 'Valid email address enter karein (e.g. name@example.com).' };
    }
    if (question.type === 'tel') {
      const digits = val.replace(/\D/g, '');
      if (digits.length < 7 || digits.length > 15) {
        return { valid: false, error: 'Valid phone number enter karein (7–15 digits).' };
      }
    }
    if (question.type === 'url' && !sanitizeExternalUrl(val)) {
      return { valid: false, error: 'Valid URL enter karein (https://...).' };
    }
    if (question.type === 'number' && isNaN(Number(val))) {
      return { valid: false, error: 'Sirf valid number enter karein.' };
    }
    if (question.pattern) {
      try {
        const rx = new RegExp(question.pattern);
        if (!rx.test(val)) {
          return { valid: false, error: question.hint || 'Format match nahi hua.' };
        }
      } catch (_) {}
    }

    return { valid: true, value: val };
  }

  function startForm(formConfig) {
    const cfg = formConfig || {};
    const questions = Array.isArray(cfg.questions)
      ? cfg.questions.map(normalizeQuestion)
      : [];

    state.formAgent = {
      active: questions.length > 0,
      questions: questions,
      answers: Object.assign({}, cfg.answers || {}),
      currentIndex: Number(cfg.currentIndex) || 0,
      formTitle: String(cfg.formTitle || 'Guided Form Assistant').trim(),
      formUrl: sanitizeExternalUrl(cfg.formUrl || ''),
      reason: String(cfg.reason || '').trim(),
      completed: false
    };

    if (state.formAgent.currentIndex >= questions.length) {
      state.formAgent.currentIndex = Math.max(0, questions.length - 1);
    }

    syncGlobalFormAgent();
    persistAll();
    emit('onStep', { phase: 'form_started', form: state.formAgent });
    renderCurrent();
    return state.formAgent;
  }

  function submitFormAnswer(value) {
    const f = state.formAgent;
    if (!f.active || !f.questions.length) return { ok: false, error: 'No active form.' };

    const q = f.questions[f.currentIndex];
    if (!q) return { ok: false, error: 'Invalid question index.' };

    const check = validateFormAnswer(q, value);
    if (!check.valid) {
      return { ok: false, error: check.error };
    }

    f.answers[q.id] = check.value;

    if (f.currentIndex + 1 < f.questions.length) {
      f.currentIndex += 1;
      f.completed = false;
    } else {
      f.completed = true;
      emit('onComplete', { type: 'form', summary: getFormSummary() });
    }

    syncGlobalFormAgent();
    persistAll();
    renderCurrent();
    return { ok: true, form: f };
  }

  function navigateForm(directionOrIndex) {
    const f = state.formAgent;
    if (!f.active || !f.questions.length) return f;

    if (directionOrIndex === 'back') {
      if (f.completed) {
        f.completed = false;
        f.currentIndex = Math.max(0, f.questions.length - 1);
      } else {
        f.currentIndex = Math.max(0, f.currentIndex - 1);
      }
    } else if (directionOrIndex === 'skip') {
      const q = f.questions[f.currentIndex];
      if (q && !(q.id in f.answers)) {
        f.answers[q.id] = '(Skipped)';
      }
      if (f.currentIndex + 1 < f.questions.length) {
        f.currentIndex += 1;
      } else {
        f.completed = true;
        emit('onComplete', { type: 'form', summary: getFormSummary() });
      }
    } else if (typeof directionOrIndex === 'number' && directionOrIndex >= 0 && directionOrIndex < f.questions.length) {
      f.completed = false;
      f.currentIndex = directionOrIndex;
    }

    syncGlobalFormAgent();
    persistAll();
    renderCurrent();
    return f;
  }

  function getFormSummary() {
    const f = state.formAgent;
    const items = f.questions.map(function (q, idx) {
      return {
        index: idx + 1,
        id: q.id,
        label: q.label,
        answer: f.answers[q.id] !== undefined && f.answers[q.id] !== '' ? f.answers[q.id] : '(Not provided)'
      };
    });

    const lines = [
      f.formTitle || 'Form Summary',
      f.formUrl ? ('URL: ' + f.formUrl) : '',
      '---'
    ].concat(items.map(function (it) {
      return it.index + '. ' + it.label + ': ' + it.answer;
    })).filter(Boolean);

    return {
      formTitle: f.formTitle,
      formUrl: f.formUrl,
      items: items,
      text: lines.join('\n')
    };
  }

  /* -------------------------------------------------------------------------- */
  /* 4. Permission-Gated Action Executor                                        */
  /* -------------------------------------------------------------------------- */

  function queueAction(actionObj) {
    if (!actionObj || !actionObj.type) return null;
    const type = String(actionObj.type).toLowerCase();

    let normalized = null;
    if (type === 'whatsapp') {
      normalized = {
        id: uid('act'),
        type: 'whatsapp',
        label: 'WhatsApp Message',
        number: String(actionObj.number || '').trim(),
        message: String(actionObj.message || '').trim(),
        createdAt: new Date().toISOString()
      };
    } else if (type === 'call') {
      normalized = {
        id: uid('act'),
        type: 'call',
        label: 'Phone Call',
        number: String(actionObj.number || '').trim(),
        createdAt: new Date().toISOString()
      };
    } else if (type === 'email') {
      normalized = {
        id: uid('act'),
        type: 'email',
        label: 'Email Draft',
        to: String(actionObj.to || '').trim(),
        subject: String(actionObj.subject || '').trim(),
        body: String(actionObj.body || '').trim(),
        createdAt: new Date().toISOString()
      };
    } else if (type === 'url') {
      const safeUrl = sanitizeExternalUrl(actionObj.url || '');
      if (!safeUrl) return null;
      normalized = {
        id: uid('act'),
        type: 'url',
        label: String(actionObj.label || 'Open External Link'),
        url: safeUrl,
        createdAt: new Date().toISOString()
      };
    }

    if (!normalized) return null;
    state.pendingActions.push(normalized);
    persistAll();
    emit('onStep', { phase: 'action_queued', action: normalized });
    renderCurrent();
    return normalized;
  }

  function confirmAction(actionId, overrides) {
    const idx = state.pendingActions.findIndex(function (a) { return a.id === actionId; });
    if (idx === -1) return { ok: false, error: 'Action not found or already dismissed.' };

    const action = Object.assign({}, state.pendingActions[idx], overrides || {});
    let targetUri = '';
    let openNewTab = false;

    if (action.type === 'whatsapp') {
      const waDigits = sanitizePhoneForWhatsApp(action.number);
      if (!waDigits) return { ok: false, error: 'Valid phone number required for WhatsApp.' };
      const msgParam = action.message ? ('?text=' + encodeURIComponent(action.message)) : '';
      targetUri = 'https://wa.me/' + waDigits + msgParam;
      openNewTab = true;
    } else if (action.type === 'call') {
      const telNum = sanitizePhoneForCall(action.number);
      if (!telNum) return { ok: false, error: 'Valid phone number required for Call.' };
      targetUri = 'tel:' + telNum;
      openNewTab = false;
    } else if (action.type === 'email') {
      const to = encodeURIComponent(action.to || '').replace(/%40/g, '@');
      const params = [];
      if (action.subject) params.push('subject=' + encodeURIComponent(action.subject));
      if (action.body) params.push('body=' + encodeURIComponent(action.body));
      targetUri = 'mailto:' + to + (params.length ? '?' + params.join('&') : '');
      openNewTab = false;
    } else if (action.type === 'url') {
      targetUri = sanitizeExternalUrl(action.url);
      if (!targetUri) return { ok: false, error: 'Invalid external URL.' };
      openNewTab = true;
    }

    const launched = openUriSafely(targetUri, openNewTab);
    state.pendingActions.splice(idx, 1);
    persistAll();
    emit('onComplete', { type: 'action_executed', action: action, uri: targetUri, launched: launched });
    renderCurrent();

    return { ok: launched, uri: targetUri, action: action };
  }

  function dismissAction(actionId) {
    state.pendingActions = state.pendingActions.filter(function (a) { return a.id !== actionId; });
    persistAll();
    renderCurrent();
    return true;
  }

  /* -------------------------------------------------------------------------- */
  /* Memory Management                                                          */
  /* -------------------------------------------------------------------------- */

  function saveMemory(key, value) {
    const k = String(key || '').trim();
    const v = String(value || '').trim();
    if (!k || !v) return false;
    state.memories[k] = v;
    state.recentMemoryEvents.unshift({ key: k, value: v, ts: Date.now() });
    state.recentMemoryEvents = state.recentMemoryEvents.slice(0, 4);
    persistAll();
    emit('onMemorySave', { key: k, value: v });
    renderCurrent();
    return true;
  }

  function getMemories() {
    return Object.assign({}, state.memories);
  }

  function deleteMemory(key) {
    delete state.memories[key];
    state.recentMemoryEvents = state.recentMemoryEvents.filter(function (m) { return m.key !== key; });
    persistAll();
    renderCurrent();
    return true;
  }

  /* -------------------------------------------------------------------------- */
  /* End-to-End Message Pipeline                                                */
  /* -------------------------------------------------------------------------- */

  async function processMessage(text, options) {
    const opts = options || {};
    const userText = String(text || '').trim();
    if (!userText) {
      return { ok: false, error: 'Empty message' };
    }

    const intentInfo = detectIntent(userText);
    if (intentInfo.requiresAgentMode && !state.agentMode) {
      setAgentMode(true, intentInfo.intent);
    }

    setProcessing(true, { text: userText, intent: intentInfo });

    try {
      const historyContents = state.history.slice(-8).map(function (h) {
        return { role: h.role, parts: [{ text: h.text }] };
      });
      historyContents.push({ role: 'user', parts: [{ text: userText }] });

      const llmRes = await callLLM(
        { contents: historyContents },
        {
          systemInstruction: opts.systemInstruction || buildSystemInstruction(intentInfo),
          timeoutMs: opts.timeoutMs || state.timeoutMs,
          models: opts.models
        }
      );

      const parsed = parseAgentTags(llmRes.text);

      parsed.memories.forEach(function (m) {
        saveMemory(m.key, m.value);
      });

      if (parsed.plans.length > 0) {
        createPlan(parsed.plans[0]);
      }

      if (parsed.forms.length > 0) {
        startForm(parsed.forms[0]);
      }

      parsed.actions.forEach(function (act) {
        queueAction(act);
      });

      state.history.push({ role: 'user', text: userText });
      state.history.push({ role: 'model', text: parsed.cleanText || llmRes.text });
      state.history = state.history.slice(-20);
      persistAll();

      setProcessing(false);

      const result = {
        ok: true,
        intent: intentInfo,
        model: llmRes.model,
        fallbackUsed: llmRes.fallbackUsed,
        replyText: parsed.cleanText || 'Done! Neeche action card check karein.',
        rawText: llmRes.text,
        parsed: parsed,
        state: getState()
      };

      emit('onComplete', result);
      renderCurrent();
      return result;
    } catch (err) {
      setProcessing(false);
      const errPayload = {
        message: err && err.message ? err.message : 'Smart Agent request failed',
        details: err && err.details ? err.details : null,
        intent: intentInfo
      };
      emit('onError', errPayload);
      showToast('Network/API issue: ' + errPayload.message);
      return { ok: false, error: errPayload.message, details: errPayload.details, intent: intentInfo };
    }
  }

  /* -------------------------------------------------------------------------- */
  /* Mode & State Controls                                                      */
  /* -------------------------------------------------------------------------- */

  function setPersona(persona) {
    if (!PERSONA_PROFILES[persona]) return false;
    state.persona = persona;
    persistAll();
    renderCurrent();
    return true;
  }

  function setAgentMode(isActive, reason) {
    const next = Boolean(isActive);
    const changed = state.agentMode !== next;
    state.agentMode = next;
    persistAll();

    if (typeof global.setAutoAgentMode === 'function') {
      try {
        global.setAutoAgentMode(next);
      } catch (_) {}
    }

    if (changed) {
      emit('onModeChange', { active: next, reason: reason || 'manual' });
    }
    renderCurrent();
    return next;
  }

  function getState() {
    return {
      initialized: state.initialized,
      persona: state.persona,
      agentMode: state.agentMode,
      processing: state.processing,
      activePlan: state.activePlan,
      formAgent: Object.assign({}, state.formAgent),
      pendingActions: state.pendingActions.slice(),
      memories: Object.assign({}, state.memories)
    };
  }

  function resetState(scope) {
    const target = scope || 'all';
    if (target === 'all' || target === 'plan') {
      state.activePlan = null;
      storageRemove(STORAGE_KEYS.PLAN);
    }
    if (target === 'all' || target === 'form') {
      state.formAgent = Object.assign({}, DEFAULT_FORM_STATE);
      syncGlobalFormAgent();
      storageRemove(STORAGE_KEYS.FORM);
    }
    if (target === 'all' || target === 'actions') {
      state.pendingActions = [];
      storageRemove(STORAGE_KEYS.ACTIONS);
    }
    if (target === 'all' || target === 'memories') {
      state.memories = {};
      state.recentMemoryEvents = [];
      storageRemove(STORAGE_KEYS.MEMORIES);
    }
    if (target === 'all' || target === 'history') {
      state.history = [];
      storageRemove(STORAGE_KEYS.HISTORY);
    }
    renderCurrent();
    return getState();
  }

  /* -------------------------------------------------------------------------- */
  /* Dark-Mode Interactive UI Renderer (Tailwind + .caspior-agent-* classes)    */
  /* -------------------------------------------------------------------------- */

  function renderPlanCardHtml(plan) {
    if (!plan) return '';
    const doneCount = plan.steps.filter(function (s) { return s.status === 'done'; }).length;
    const total = plan.steps.length;
    const pct = total ? Math.round((doneCount / total) * 100) : 0;

    const stepsHtml = plan.steps.map(function (step, idx) {
      const statusBadge = {
        pending: 'Pending',
        active: 'Active',
        done: 'Done',
        needs_input: 'Needs Input'
      }[step.status] || 'Pending';

      return (
        '<div class="caspior-agent-step caspior-agent-step--' + escapeHtml(step.status) + ' flex items-center justify-between gap-2 p-2.5 rounded-xl border border-white/10 bg-slate-800/60" data-step-id="' + escapeHtml(step.id) + '">' +
          '<button type="button" class="caspior-agent-step-toggle flex items-center gap-2.5 text-left flex-1 min-w-0" data-ca-action="cycle-step" data-step-id="' + escapeHtml(step.id) + '" title="Tap to toggle status">' +
            '<span class="caspior-agent-step-index shrink-0 w-6 h-6 rounded-full flex items-center justify-center text-xs font-semibold">' +
              (step.status === 'done' ? '&#10003;' : (idx + 1)) +
            '</span>' +
            '<span class="caspior-agent-step-label text-sm truncate ' + (step.status === 'done' ? 'line-through opacity-60' : '') + '">' + escapeHtml(step.label) + '</span>' +
          '</button>' +
          '<span class="caspior-agent-pill caspior-agent-pill--' + escapeHtml(step.status) + ' shrink-0 text-[11px] px-2 py-0.5 rounded-full font-medium">' + statusBadge + '</span>' +
        '</div>'
      );
    }).join('');

    const unresolvedMissing = (plan.missingInputs || []).filter(function (m) { return !m.resolved; });
    const missingHtml = unresolvedMissing.length
      ? '<div class="caspior-agent-missing mt-3 p-3 rounded-xl bg-amber-500/10 border border-amber-400/30">' +
          '<div class="text-xs font-semibold text-amber-300 mb-2">Info Needed to Proceed</div>' +
          unresolvedMissing.map(function (m) {
            return (
              '<div class="flex items-center gap-2 mb-2 last:mb-0">' +
                '<input type="text" class="caspior-agent-input flex-1 bg-slate-950/70 border border-white/15 rounded-lg px-2.5 py-1.5 text-xs text-white" placeholder="' + escapeHtml(m.label) + '" data-missing-input="' + escapeHtml(m.id) + '" />' +
                '<button type="button" class="caspior-agent-btn caspior-agent-btn--primary text-xs px-3 py-1.5 rounded-lg" data-ca-action="save-missing" data-missing-id="' + escapeHtml(m.id) + '">Save</button>' +
              '</div>'
            );
          }).join('') +
        '</div>'
      : '';

    const urlBtnHtml = plan.url
      ? '<button type="button" class="caspior-agent-btn caspior-agent-btn--ghost text-xs px-2.5 py-1 rounded-lg" data-ca-action="queue-plan-url">Open Link</button>'
      : '';

    return (
      '<section class="caspior-agent-card bg-slate-900/90 backdrop-blur-md border border-white/10 rounded-2xl p-4 text-slate-100 shadow-xl mb-3" data-ca-card="plan">' +
        '<div class="flex items-start justify-between gap-2 mb-2">' +
          '<div>' +
            '<div class="text-[11px] uppercase tracking-wider text-cyan-400 font-semibold">Smart Task Planner</div>' +
            '<h3 class="text-base font-semibold text-white mt-0.5">' + escapeHtml(plan.title) + '</h3>' +
          '</div>' +
          '<div class="flex items-center gap-1.5">' +
            urlBtnHtml +
            '<span class="caspior-agent-badge text-xs px-2 py-0.5 rounded-full bg-cyan-500/20 text-cyan-300 font-medium">' + doneCount + '/' + total + ' (' + pct + '%)</span>' +
            '<button type="button" class="caspior-agent-icon-btn text-xs px-2 py-1 rounded-lg text-slate-400 hover:text-white" data-ca-action="clear-plan" title="Dismiss plan">&times;</button>' +
          '</div>' +
        '</div>' +
        '<div class="caspior-agent-progress w-full h-1.5 rounded-full bg-slate-800 overflow-hidden mb-3">' +
          '<div class="caspior-agent-progress-bar h-full bg-cyan-400 transition-all" style="width:' + pct + '%"></div>' +
        '</div>' +
        '<div class="flex flex-col gap-2">' + stepsHtml + '</div>' +
        missingHtml +
        '<div class="flex items-center gap-2 mt-3 pt-2.5 border-t border-white/10">' +
          '<input type="text" class="caspior-agent-input flex-1 bg-slate-950/70 border border-white/15 rounded-lg px-2.5 py-1.5 text-xs text-white" placeholder="Add another step..." data-ca-add-step-input />' +
          '<button type="button" class="caspior-agent-btn caspior-agent-btn--secondary text-xs px-3 py-1.5 rounded-lg" data-ca-action="add-step">+ Add</button>' +
        '</div>' +
      '</section>'
    );
  }

  function renderFormCardHtml(f) {
    if (!f || !f.active || !f.questions.length) return '';

    const total = f.questions.length;
    const answeredCount = f.questions.filter(function (q) {
      return f.answers[q.id] !== undefined && f.answers[q.id] !== '';
    }).length;
    const pct = Math.round(((f.completed ? total : f.currentIndex) / total) * 100);

    const chipsHtml = f.questions.map(function (q, idx) {
      const hasAns = f.answers[q.id] !== undefined && f.answers[q.id] !== '';
      const isCurrent = !f.completed && idx === f.currentIndex;
      return (
        '<button type="button" class="caspior-agent-chip text-[11px] px-2 py-0.5 rounded-full border ' +
        (isCurrent ? 'border-cyan-400 bg-cyan-500/20 text-cyan-200' : hasAns ? 'border-emerald-500/40 bg-emerald-500/15 text-emerald-300' : 'border-white/10 bg-slate-800/70 text-slate-400') +
        '" data-ca-action="jump-form" data-q-index="' + idx + '">' + (idx + 1) + '</button>'
      );
    }).join('');

    let bodyHtml = '';
    if (f.completed) {
      const summary = getFormSummary();
      const rowsHtml = summary.items.map(function (item) {
        return (
          '<div class="flex items-start justify-between gap-3 py-1.5 border-b border-white/5 last:border-0 text-xs">' +
            '<span class="text-slate-400">' + escapeHtml(item.label) + '</span>' +
            '<span class="text-white font-medium text-right">' + escapeHtml(item.answer) + '</span>' +
          '</div>'
        );
      }).join('');

      bodyHtml =
        '<div class="caspior-agent-form-summary bg-slate-950/60 border border-white/10 rounded-xl p-3 mb-3">' +
          '<div class="text-xs font-semibold text-emerald-400 mb-2">Form Ready &bull; ' + answeredCount + '/' + total + ' Answered</div>' +
          rowsHtml +
        '</div>' +
        '<div class="flex flex-wrap items-center gap-2">' +
          '<button type="button" class="caspior-agent-btn caspior-agent-btn--primary text-xs px-3 py-2 rounded-xl" data-ca-action="copy-form-summary">Copy Summary</button>' +
          '<button type="button" class="caspior-agent-btn caspior-agent-btn--secondary text-xs px-3 py-2 rounded-xl" data-ca-action="form-back">Edit Answers</button>' +
          (f.formUrl
            ? '<button type="button" class="caspior-agent-btn caspior-agent-btn--accent text-xs px-3 py-2 rounded-xl" data-ca-action="queue-form-url">Launch Form Link</button>'
            : '') +
        '</div>';
    } else {
      const q = f.questions[f.currentIndex];
      const existingVal = f.answers[q.id] && f.answers[q.id] !== '(Skipped)' ? f.answers[q.id] : '';

      let inputControl = '';
      if (Array.isArray(q.options) && q.options.length > 0) {
        inputControl =
          '<select class="caspior-agent-input w-full bg-slate-950/80 border border-white/15 rounded-xl px-3 py-2 text-sm text-white" data-ca-form-input>' +
            '<option value="">Select an option...</option>' +
            q.options.map(function (opt) {
              const sel = String(existingVal) === String(opt) ? ' selected' : '';
              return '<option value="' + escapeHtml(opt) + '"' + sel + '>' + escapeHtml(opt) + '</option>';
            }).join('') +
          '</select>';
      } else if (q.type === 'textarea') {
        inputControl = '<textarea rows="3" class="caspior-agent-input w-full bg-slate-950/80 border border-white/15 rounded-xl px-3 py-2 text-sm text-white" placeholder="' + escapeHtml(q.placeholder || 'Type your answer...') + '" data-ca-form-input>' + escapeHtml(existingVal) + '</textarea>';
      } else {
        inputControl = '<input type="' + escapeHtml(q.type || 'text') + '" class="caspior-agent-input w-full bg-slate-950/80 border border-white/15 rounded-xl px-3 py-2 text-sm text-white" value="' + escapeHtml(existingVal) + '" placeholder="' + escapeHtml(q.placeholder || 'Type your answer...') + '" data-ca-form-input />';
      }

      bodyHtml =
        '<div class="mb-3">' +
          '<label class="block text-sm font-medium text-white mb-1">' +
            escapeHtml(q.label) + (q.required ? ' <span class="text-rose-400">*</span>' : '') +
          '</label>' +
          (q.hint ? '<div class="text-xs text-slate-400 mb-1.5">' + escapeHtml(q.hint) + '</div>' : '') +
          inputControl +
          '<div class="caspior-agent-form-error text-xs text-rose-400 mt-1 hidden" data-ca-form-error></div>' +
        '</div>' +
        '<div class="flex items-center justify-between gap-2">' +
          '<div class="flex items-center gap-2">' +
            '<button type="button" class="caspior-agent-btn caspior-agent-btn--secondary text-xs px-3 py-1.5 rounded-xl" data-ca-action="form-back" ' + (f.currentIndex === 0 ? 'disabled' : '') + '>Back</button>' +
            '<button type="button" class="caspior-agent-btn caspior-agent-btn--ghost text-xs px-3 py-1.5 rounded-xl" data-ca-action="form-skip">Skip</button>' +
          '</div>' +
          '<button type="button" class="caspior-agent-btn caspior-agent-btn--primary text-xs px-4 py-1.5 rounded-xl" data-ca-action="form-next">' +
            (f.currentIndex + 1 === total ? 'Review Summary' : 'Next &rarr;') +
          '</button>' +
        '</div>';
    }

    return (
      '<section class="caspior-agent-card bg-slate-900/90 backdrop-blur-md border border-white/10 rounded-2xl p-4 text-slate-100 shadow-xl mb-3" data-ca-card="form">' +
        '<div class="flex items-start justify-between gap-2 mb-2">' +
          '<div>' +
            '<div class="text-[11px] uppercase tracking-wider text-indigo-400 font-semibold">Guided Form Assistant</div>' +
            '<h3 class="text-base font-semibold text-white mt-0.5">' + escapeHtml(f.formTitle) + '</h3>' +
            (f.reason ? '<p class="text-xs text-slate-400 mt-0.5">' + escapeHtml(f.reason) + '</p>' : '') +
          '</div>' +
          '<div class="flex items-center gap-1.5">' +
            '<span class="text-xs text-slate-300 font-medium">' + (f.completed ? 'Done' : 'Step ' + (f.currentIndex + 1) + '/' + total) + '</span>' +
            '<button type="button" class="caspior-agent-icon-btn text-xs px-2 py-1 rounded-lg text-slate-400 hover:text-white" data-ca-action="clear-form" title="Close form">&times;</button>' +
          '</div>' +
        '</div>' +
        '<div class="caspior-agent-progress w-full h-1.5 rounded-full bg-slate-800 overflow-hidden mb-2">' +
          '<div class="caspior-agent-progress-bar h-full bg-indigo-400 transition-all" style="width:' + pct + '%"></div>' +
        '</div>' +
        '<div class="flex flex-wrap gap-1.5 mb-3">' + chipsHtml + '</div>' +
        bodyHtml +
      '</section>'
    );
  }

  function renderActionCardHtml(action) {
    let fieldsHtml = '';
    let confirmLabel = 'Confirm & Open';
    let accentClass = 'text-emerald-400';

    if (action.type === 'whatsapp') {
      confirmLabel = 'Confirm & Open WhatsApp';
      accentClass = 'text-emerald-400';
      fieldsHtml =
        '<div class="space-y-2 mb-3">' +
          '<div>' +
            '<label class="block text-[11px] text-slate-400 mb-1">Phone Number</label>' +
            '<input type="tel" class="caspior-agent-input w-full bg-slate-950/70 border border-white/15 rounded-lg px-2.5 py-1.5 text-xs text-white" value="' + escapeHtml(action.number) + '" data-act-field="number" />' +
          '</div>' +
          '<div>' +
            '<label class="block text-[11px] text-slate-400 mb-1">Message</label>' +
            '<textarea rows="2" class="caspior-agent-input w-full bg-slate-950/70 border border-white/15 rounded-lg px-2.5 py-1.5 text-xs text-white" data-act-field="message">' + escapeHtml(action.message) + '</textarea>' +
          '</div>' +
        '</div>';
    } else if (action.type === 'call') {
      confirmLabel = 'Confirm & Dial Call';
      accentClass = 'text-cyan-400';
      fieldsHtml =
        '<div class="mb-3">' +
          '<label class="block text-[11px] text-slate-400 mb-1">Number to Call</label>' +
          '<input type="tel" class="caspior-agent-input w-full bg-slate-950/70 border border-white/15 rounded-lg px-2.5 py-1.5 text-xs text-white" value="' + escapeHtml(action.number) + '" data-act-field="number" />' +
        '</div>';
    } else if (action.type === 'email') {
      confirmLabel = 'Confirm & Open Email Draft';
      accentClass = 'text-indigo-400';
      fieldsHtml =
        '<div class="space-y-2 mb-3">' +
          '<div>' +
            '<label class="block text-[11px] text-slate-400 mb-1">To</label>' +
            '<input type="email" class="caspior-agent-input w-full bg-slate-950/70 border border-white/15 rounded-lg px-2.5 py-1.5 text-xs text-white" value="' + escapeHtml(action.to) + '" data-act-field="to" />' +
          '</div>' +
          '<div>' +
            '<label class="block text-[11px] text-slate-400 mb-1">Subject</label>' +
            '<input type="text" class="caspior-agent-input w-full bg-slate-950/70 border border-white/15 rounded-lg px-2.5 py-1.5 text-xs text-white" value="' + escapeHtml(action.subject) + '" data-act-field="subject" />' +
          '</div>' +
          '<div>' +
            '<label class="block text-[11px] text-slate-400 mb-1">Body</label>' +
            '<textarea rows="3" class="caspior-agent-input w-full bg-slate-950/70 border border-white/15 rounded-lg px-2.5 py-1.5 text-xs text-white" data-act-field="body">' + escapeHtml(action.body) + '</textarea>' +
          '</div>' +
        '</div>';
    } else if (action.type === 'url') {
      confirmLabel = 'Confirm & Open URL';
      accentClass = 'text-amber-400';
      fieldsHtml =
        '<div class="mb-3 text-xs text-slate-300 break-all bg-slate-950/60 border border-white/10 rounded-lg p-2.5">' +
          escapeHtml(action.url) +
        '</div>';
    }

    return (
      '<section class="caspior-agent-card bg-slate-900/90 backdrop-blur-md border border-white/10 rounded-2xl p-4 text-slate-100 shadow-xl mb-3" data-ca-action-card="' + escapeHtml(action.id) + '">' +
        '<div class="flex items-center justify-between gap-2 mb-2.5">' +
          '<div>' +
            '<div class="text-[11px] uppercase tracking-wider font-semibold ' + accentClass + '">Permission Required</div>' +
            '<h4 class="text-sm font-semibold text-white">' + escapeHtml(action.label) + '</h4>' +
          '</div>' +
          '<button type="button" class="caspior-agent-icon-btn text-xs px-2 py-1 rounded-lg text-slate-400 hover:text-white" data-ca-action="dismiss-action" data-action-id="' + escapeHtml(action.id) + '" title="Cancel">&times;</button>' +
        '</div>' +
        fieldsHtml +
        '<div class="flex items-center justify-end gap-2">' +
          '<button type="button" class="caspior-agent-btn caspior-agent-btn--secondary text-xs px-3 py-1.5 rounded-xl" data-ca-action="dismiss-action" data-action-id="' + escapeHtml(action.id) + '">Cancel</button>' +
          '<button type="button" class="caspior-agent-btn caspior-agent-btn--primary text-xs px-3.5 py-1.5 rounded-xl" data-ca-action="confirm-action" data-action-id="' + escapeHtml(action.id) + '">' + confirmLabel + '</button>' +
        '</div>' +
      '</section>'
    );
  }

  function renderMemoriesBannerHtml() {
    if (!state.recentMemoryEvents.length) return '';
    return (
      '<div class="caspior-agent-memories flex flex-wrap gap-1.5 mb-2">' +
        state.recentMemoryEvents.map(function (m) {
          return (
            '<div class="caspior-agent-mem-pill inline-flex items-center gap-1.5 text-[11px] px-2.5 py-1 rounded-full bg-emerald-500/15 border border-emerald-400/30 text-emerald-200">' +
              '<span>Saved: <strong>' + escapeHtml(m.key) + '</strong> = ' + escapeHtml(m.value) + '</span>' +
              '<button type="button" class="hover:text-white font-bold" data-ca-action="delete-memory" data-mem-key="' + escapeHtml(m.key) + '">&times;</button>' +
            '</div>'
          );
        }).join('') +
      '</div>'
    );
  }

  function bindContainerEvents(container) {
    if (!container || state.boundContainers.has(container)) return;
    state.boundContainers.add(container);

    // Keep inline edits inside confirmation cards persisted across re-renders
    container.addEventListener('input', function (ev) {
      const fieldEl = ev.target.closest('[data-act-field]');
      if (!fieldEl) return;
      const card = fieldEl.closest('[data-ca-action-card]');
      if (!card) return;
      const actId = card.getAttribute('data-ca-action-card');
      const act = state.pendingActions.find(function (a) { return a.id === actId; });
      if (act) {
        act[fieldEl.getAttribute('data-act-field')] = fieldEl.value;
        persistAll();
      }
    });

    container.addEventListener('click', function (ev) {
      const btn = ev.target.closest('[data-ca-action]');
      if (!btn) return;
      const actionType = btn.getAttribute('data-ca-action');

      if (actionType === 'cycle-step') {
        const stepId = btn.getAttribute('data-step-id');
        if (!state.activePlan) return;
        const step = state.activePlan.steps.find(function (s) { return s.id === stepId; });
        if (!step) return;
        const nextMap = { pending: 'active', active: 'done', done: 'pending', needs_input: 'active' };
        updatePlanStep(stepId, nextMap[step.status] || 'done');
      } else if (actionType === 'save-missing') {
        const missId = btn.getAttribute('data-missing-id');
        const input = container.querySelector('[data-missing-input="' + missId + '"]');
        if (input) provideMissingInput(missId, input.value);
      } else if (actionType === 'add-step') {
        const input = container.querySelector('[data-ca-add-step-input]');
        if (input && input.value.trim()) {
          addPlanStep(input.value);
        }
      } else if (actionType === 'clear-plan') {
        resetState('plan');
      } else if (actionType === 'queue-plan-url') {
        if (state.activePlan && state.activePlan.url) {
          queueAction({ type: 'url', label: state.activePlan.title + ' Link', url: state.activePlan.url });
        }
      } else if (actionType === 'form-next') {
        const input = container.querySelector('[data-ca-form-input]');
        const errBox = container.querySelector('[data-ca-form-error]');
        const res = submitFormAnswer(input ? input.value : '');
        if (!res.ok && errBox) {
          errBox.textContent = res.error || 'Invalid input';
          errBox.classList.remove('hidden');
        }
      } else if (actionType === 'form-back') {
        navigateForm('back');
      } else if (actionType === 'form-skip') {
        navigateForm('skip');
      } else if (actionType === 'jump-form') {
        const idx = Number(btn.getAttribute('data-q-index'));
        if (!isNaN(idx)) navigateForm(idx);
      } else if (actionType === 'clear-form') {
        resetState('form');
      } else if (actionType === 'copy-form-summary') {
        const summary = getFormSummary();
        copyToClipboard(summary.text).then(function () {
          showToast('Form summary copied!');
        });
      } else if (actionType === 'queue-form-url') {
        if (state.formAgent && state.formAgent.formUrl) {
          queueAction({ type: 'url', label: state.formAgent.formTitle + ' Link', url: state.formAgent.formUrl });
        }
      } else if (actionType === 'confirm-action') {
        const actId = btn.getAttribute('data-action-id');
        const card = container.querySelector('[data-ca-action-card="' + actId + '"]');
        const overrides = {};
        if (card) {
          card.querySelectorAll('[data-act-field]').forEach(function (el) {
            overrides[el.getAttribute('data-act-field')] = el.value;
          });
        }
        const res = confirmAction(actId, overrides);
        if (!res.ok && res.error) {
          showToast(res.error);
        }
      } else if (actionType === 'dismiss-action') {
        dismissAction(btn.getAttribute('data-action-id'));
      } else if (actionType === 'delete-memory') {
        deleteMemory(btn.getAttribute('data-mem-key'));
      }
    });

    container.addEventListener('keydown', function (ev) {
      if (ev.key === 'Enter' && ev.target.hasAttribute('data-ca-form-input') && ev.target.tagName !== 'TEXTAREA') {
        ev.preventDefault();
        const nextBtn = container.querySelector('[data-ca-action="form-next"]');
        if (nextBtn) nextBtn.click();
      } else if (ev.key === 'Enter' && ev.target.hasAttribute('data-ca-add-step-input')) {
        ev.preventDefault();
        const addBtn = container.querySelector('[data-ca-action="add-step"]');
        if (addBtn) addBtn.click();
      }
    });
  }

  function resolveContainer(target) {
    if (!target) return state.container;
    if (typeof target === 'string') return document.querySelector(target);
    return target;
  }

  function render(targetContainer) {
    const container = resolveContainer(targetContainer);
    if (!container) return null;
    bindContainerEvents(container);

    const parts = [];
    parts.push('<div data-ca-toast-slot></div>');
    parts.push(renderMemoriesBannerHtml());
    if (state.activePlan) parts.push(renderPlanCardHtml(state.activePlan));
    if (state.formAgent && state.formAgent.active) parts.push(renderFormCardHtml(state.formAgent));
    state.pendingActions.forEach(function (act) {
      parts.push(renderActionCardHtml(act));
    });

    const hasCards = Boolean(
      state.recentMemoryEvents.length ||
      state.activePlan ||
      (state.formAgent && state.formAgent.active) ||
      state.pendingActions.length
    );

    container.innerHTML = hasCards
      ? '<div class="caspior-agent-root">' + parts.join('') + '</div>'
      : '<div class="caspior-agent-root"><div data-ca-toast-slot></div></div>';
    return container;
  }

  function renderCurrent() {
    if (state.container) {
      render(state.container);
    }
  }

  /* -------------------------------------------------------------------------- */
  /* Initialization & Public Export                                             */
  /* -------------------------------------------------------------------------- */

  function configure(options) {
    const opts = options || {};
    if (opts.persona && PERSONA_PROFILES[opts.persona]) {
      state.persona = opts.persona;
    }
    if (typeof opts.timeoutMs === 'number' && opts.timeoutMs > 1000) {
      state.timeoutMs = opts.timeoutMs;
    }
    if (opts.container) {
      state.container = resolveContainer(opts.container);
    }
    ['onStart', 'onStep', 'onComplete', 'onError', 'onModeChange', 'onFormSync', 'onMemorySave'].forEach(function (cbName) {
      if (typeof opts[cbName] === 'function') {
        state.callbacks[cbName] = opts[cbName];
      }
    });
  }

  function init(options) {
    restoreFromStorage();
    configure(options);
    state.initialized = true;
    if (state.agentMode && typeof global.setAutoAgentMode === 'function') {
      try {
        global.setAutoAgentMode(true);
      } catch (_) {}
    }
    renderCurrent();
    return getState();
  }

  function mount(targetContainer) {
    state.container = resolveContainer(targetContainer);
    return render(state.container);
  }

  function destroy() {
    setProcessing(false);
    if (state.toastTimer) clearTimeout(state.toastTimer);
    if (state.container) {
      state.container.innerHTML = '';
    }
    state.container = null;
    state.initialized = false;
  }

  global.CaspiorSmartAgent = {
    version: '1.0.0',
    MODELS: MODEL_FALLBACK_ORDER.slice(),
    init: init,
    configure: configure,
    mount: mount,
    render: render,
    destroy: destroy,
    setPersona: setPersona,
    setAgentMode: setAgentMode,
    detectIntent: detectIntent,
    processMessage: processMessage,
    callLLM: callLLM,
    parseAgentTags: parseAgentTags,
    createPlan: createPlan,
    updatePlanStep: updatePlanStep,
    provideMissingInput: provideMissingInput,
    addPlanStep: addPlanStep,
    startForm: startForm,
    submitFormAnswer: submitFormAnswer,
    navigateForm: navigateForm,
    getFormSummary: getFormSummary,
    queueAction: queueAction,
    confirmAction: confirmAction,
    dismissAction: dismissAction,
    saveMemory: saveMemory,
    getMemories: getMemories,
    deleteMemory: deleteMemory,
    getState: getState,
    resetState: resetState
  };
})(window);