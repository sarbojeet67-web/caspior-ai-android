/**
 * Caspior AI — Native Android Bridge v2.0 (native-agent-bridge.js)
 * Connects Caspior AI to Capacitor 6 CaspiorAgent plugin.
 * - Direct user commands run immediately without popup permission spam.
 * - Agent-initiated (autonomous) suggestions ask the user via voice Yes/No first.
 * - Supports multi-step task chaining, smart music app picker, in-app search,
 *   exact floating hologram overlay with particle intro, and background TTS.
 */
(function (global) {
  'use strict';

  function getPlugin() {
    try {
      return global.Capacitor && global.Capacitor.Plugins && global.Capacitor.Plugins.CaspiorAgent
        ? global.Capacitor.Plugins.CaspiorAgent
        : null;
    } catch (_) {
      return null;
    }
  }

  function isNativeAvailable() {
    return Boolean(getPlugin());
  }

  function sleep(ms) {
    return new Promise((resolve) => setTimeout(resolve, ms));
  }

  async function speak(text, persona, voiceName) {
    const clean = String(text || '').trim();
    if (!clean) return { spoken: false };
    const pKey = (persona === 'lyra') ? 'lyra' : 'jarvis';
    let savedVoice = voiceName || '';
    if (!savedVoice) {
      try { savedVoice = global.localStorage.getItem('caspior_fb_voice_' + pKey) || ''; } catch (_) {}
    }
    const plugin = getPlugin();
    if (plugin && typeof plugin.speakNative === 'function') {
      try {
        return await plugin.speakNative({ text: clean, persona: pKey, voiceName: savedVoice });
      } catch (_) {}
    }
    try {
      if (global.speechSynthesis) {
        const u = new SpeechSynthesisUtterance(clean);
        u.lang = 'en-IN';
        u.rate = 1.02;
        u.pitch = persona === 'lyra' ? 1.12 : 0.92;
        global.speechSynthesis.speak(u);
        return { spoken: true, via: 'web_tts' };
      }
    } catch (_) {}
    return { spoken: false };
  }

  async function executeDirect(action) {
    const plugin = getPlugin();
    if (!plugin) {
      return { ok: false, native: false, error: 'Native bridge sirf Caspior Android APK mein chalta hai (browser preview mode).' };
    }
    const type = String((action && action.type) || '').toLowerCase();
    try {
      if (type === 'start_overlay') {
        const persona = action.persona || 'lyra';
        return await plugin.startOverlay({
          persona: persona,
          title: action.title || (persona === 'lyra' ? 'LYRA' : 'CASPIOR'),
          status: action.status || 'Background Active',
          speak: action.speak || '',
          goHome: !!action.goHome
        });
      }
      if (type === 'update_overlay') {
        return await plugin.updateOverlay({
          persona: action.persona,
          title: action.title,
          status: action.status,
          speak: action.speak
        });
      }
      if (type === 'stop_overlay') return await plugin.stopOverlay();
      if (type === 'speak') return await speak(action.text, action.persona);
      if (type === 'open_app') {
        return await plugin.openApp({
          packageName: action.packageName || '',
          appName: action.appName || action.name || ''
        });
      }
      if (type === 'search_in_app') {
        const res = await plugin.searchInApp({
          appName: action.appName || 'chrome',
          query: action.query || '',
          autoPlay: !!action.autoPlay
        });
        // If generic app needs Accessibility UI search, try tapping Search + typing
        if (res && res.needsUiSearch && action.query) {
          await sleep(1600);
          try { await plugin.performUiAction({ action: 'click_text', targetText: 'Search' }); } catch (_) {}
          await sleep(550);
          try { await plugin.performUiAction({ action: 'input_text', inputText: action.query }); } catch (_) {}
        } else if (action.autoPlay && res && res.mode === 'music') {
          // Give music app time to open results; gently tap Play/first result if needed
          await sleep(2200);
          try { await plugin.performUiAction({ action: 'click_text', targetText: 'Play' }); } catch (_) {}
        }
        return res;
      }
      if (type === 'system_setting') {
        return await plugin.openSystemSetting({ setting: action.setting || 'general' });
      }
      if (type === 'call') {
        return await plugin.placeCall({
          number: action.number,
          directCall: action.directCall !== false,
          confirmed: true
        });
      }
      if (type === 'whatsapp') {
        return await plugin.sendWhatsApp({
          number: action.number,
          message: action.message || '',
          confirmed: true
        });
      }
      if (type === 'ui_action' || type === 'ui_click' || type === 'ui_input') {
        return await plugin.performUiAction({
          action: action.action || (type === 'ui_input' ? 'input_text' : 'click_text'),
          targetText: action.targetText || '',
          inputText: action.inputText || '',
          direction: action.direction || 'down',
          viewId: action.viewId || ''
        });
      }
      if (type === 'list_apps' && typeof plugin.listInstalledApps === 'function') {
        return await plugin.listInstalledApps();
      }
      return { ok: false, error: 'Unsupported native action: ' + type };
    } catch (err) {
      return { ok: false, error: (err && err.message) || String(err) };
    }
  }

  /**
   * Execute multiple chained tasks sequentially in the background while speaking status updates.
   */
  async function runTaskChain(steps, opts) {
    const o = opts || {};
    const persona = o.persona || 'lyra';
    const results = [];
    if (isNativeAvailable() && o.showOverlay !== false) {
      await executeDirect({
        type: 'start_overlay',
        persona: persona,
        status: o.startStatus || 'Running tasks...',
        goHome: false
      });
    }
    for (let i = 0; i < steps.length; i++) {
      const step = steps[i];
      if (step.status) {
        await executeDirect({ type: 'update_overlay', persona: persona, status: step.status });
      }
      if (step.say) {
        await speak(step.say, persona);
      }
      const res = await executeDirect(step);
      results.push({ step: step.label || step.type, result: res });
      if (typeof o.onStep === 'function') o.onStep(i, step, res);
      if (step.waitAfterMs) {
        await sleep(step.waitAfterMs);
      } else if (i < steps.length - 1) {
        await sleep(1800);
      }
    }
    if (o.doneStatus) {
      await executeDirect({ type: 'update_overlay', persona: persona, status: o.doneStatus });
    }
    if (o.doneSay) {
      await speak(o.doneSay, persona);
    }
    return results;
  }

  // Legacy autonomous approval storage (ONLY for proactive agent-initiated suggestions)
  const pendingApprovals = new Map();
  let seq = 0;

  function evaluateRisk(action) {
    const type = String((action && action.type) || '').toLowerCase();
    if (type === 'call' || type === 'whatsapp' || type === 'ui_input') {
      return { risk: 'high_risk', reason: 'Agent wants to perform this action on its own.' };
    }
    return { risk: 'moderate', reason: 'Autonomous suggestion awaiting your Yes/No.' };
  }

  function proposeAction(action) {
    const id = 'nat_' + Date.now().toString(36) + '_' + (++seq);
    const assessment = evaluateRisk(action);
    const entry = {
      id: id,
      action: action,
      risk: assessment.risk,
      reason: assessment.reason,
      status: 'pending',
      createdAt: Date.now()
    };
    pendingApprovals.set(id, entry);
    return entry;
  }

  async function approve(id) {
    const entry = pendingApprovals.get(id);
    if (!entry) return { ok: false, error: 'Approval request not found.' };
    pendingApprovals.delete(id);
    const res = await executeDirect(entry.action);
    return { ok: true, id: id, result: res };
  }

  function deny(id) {
    const existed = pendingApprovals.delete(id);
    return { ok: true, denied: existed, id: id };
  }

  /**
   * Ask user via VOICE (Yes/No) before executing an autonomous agent-initiated action.
   */
  function askVoiceConfirmation(questionText, persona, onDecision) {
    const cb = typeof onDecision === 'function' ? onDecision : function () {};
    speak(questionText + ' Please say yes or no.', persona || 'lyra');

    const SR = global.SpeechRecognition || global.webkitSpeechRecognition;
    if (!SR) return false;
    try {
      const rec = new SR();
      rec.lang = 'en-IN';
      rec.interimResults = false;
      rec.maxAlternatives = 2;
      let handled = false;
      rec.onresult = (ev) => {
        if (handled) return;
        const transcript = (ev.results[0] && ev.results[0][0] ? ev.results[0][0].transcript : '').toLowerCase();
        if (/\b(yes|haan|ha|han|ok|okay|kar do|kardo|sure|yep|yeah|do it|go ahead)\b/i.test(transcript)) {
          handled = true;
          cb(true, transcript);
        } else if (/\b(no|nahi|nah|nope|cancel|stop|mat|ruko|don't|dont)\b/i.test(transcript)) {
          handled = true;
          cb(false, transcript);
        }
      };
      rec.onerror = () => {};
      setTimeout(() => { try { rec.start(); } catch (_) {} }, 900);
      return true;
    } catch (_) {
      return false;
    }
  }

  async function checkPermissions() {
    const plugin = getPlugin();
    if (!plugin) return { available: false, allReady: false, reason: 'Running in browser preview.' };
    return Object.assign({ available: true }, await plugin.checkPermissions());
  }

  async function openAccessibilitySettings() {
    const plugin = getPlugin();
    if (!plugin) return { ok: false, error: 'Android APK required.' };
    return plugin.openAccessibilitySettings();
  }

  async function stopAll() {
    pendingApprovals.clear();
    const plugin = getPlugin();
    if (!plugin) return { stopped: true, native: false };
    return plugin.stopAll();
  }

  function bindEvents(handlers) {
    const plugin = getPlugin();
    if (!plugin || typeof plugin.addListener !== 'function') return [];
    const h = handlers || {};
    const subs = [];
    if (typeof h.onStepResult === 'function') subs.push(plugin.addListener('onStepResult', h.onStepResult));
    if (typeof h.onBlocked === 'function') subs.push(plugin.addListener('onBlocked', h.onBlocked));
    if (typeof h.onStopped === 'function') subs.push(plugin.addListener('onStopped', h.onStopped));
    return subs;
  }


  /**
   * Real Autonomous AI Screen-Control Loop (read screen -> AI decides 1 action -> execute -> repeat).
   * Safety: Stops immediately on sensitive payment/buy/delete/transfer prompts and asks user.
   */
  let _screenLoopAbort = false;
  async function runAutonomousScreenLoop(goal, opts) {
    const plugin = getPlugin();
    if (!plugin) {
      return { ok: false, error: 'Screen control sirf Caspior Android APK mein chalta hai.' };
    }
    const o = opts || {};
    const persona = o.persona || 'lyra';
    const maxSteps = Math.min(8, Math.max(2, o.maxSteps || 6));
    const proxyUrl = o.proxyUrl || 'https://nyx-lyra-api.sanju-ai.workers.dev';
    const model = o.model || 'gemini-2.5-flash';
    const onStatus = typeof o.onStatus === 'function' ? o.onStatus : function () {};

    _screenLoopAbort = false;
    const perms = await checkPermissions().catch(() => ({}));
    if (perms && perms.accessibilityEnabled === false) {
      return { ok: false, needsAccessibility: true, error: 'Pehle Settings -> Accessibility -> Caspior AI ON karo.' };
    }

    try {
      await executeDirect({ type: 'start_overlay', persona: persona, status: 'Reading screen...', goHome: false });
    } catch (_) {}

    const history = [];
    const SENSITIVE_RE = /\b(pay|payment|buy|purchase|order now|transfer|send money|upi|delete account|erase|factory reset|uninstall)\b/i;

    for (let step = 1; step <= maxSteps; step++) {
      if (_screenLoopAbort) return { ok: false, stopped: true, error: 'Stopped by user.' };
      let snap = { ok: false, packageName: '', nodes: [] };
      try {
        snap = await plugin.getScreenSnapshot();
      } catch (e) {
        return { ok: false, error: 'Screen read error: ' + ((e && e.message) || e) };
      }
      if (!snap || !snap.ok) {
        return { ok: false, error: (snap && snap.error) || 'Accessibility service ready nahi hai.' };
      }

      const nodesText = JSON.stringify((snap.nodes || []).slice(0, 50));
      const prompt = [
        'You are an Android UI automation planner.',
        'User Goal: ' + goal,
        'Step: ' + step + '/' + maxSteps,
        'Current App Package: ' + (snap.packageName || 'unknown'),
        'Recent Actions: ' + JSON.stringify(history.slice(-4)),
        'Visible UI Nodes: ' + nodesText,
        'Return ONLY valid JSON (no markdown):',
        '{"action":"open_app"|"click_text"|"input_text"|"scroll"|"back"|"home"|"done"|"ask_user","appName":"","targetText":"","inputText":"","direction":"down","reason":"short hinglish status"}',
        'SAFETY: If the next step involves paying, buying, deleting, sending messages, or transferring money, return action="ask_user" with reason.'
      ].join('\n');

      let plan = null;
      try {
        const res = await fetch(proxyUrl, {
          method: 'POST',
          headers: { 'Content-Type': 'application/json', 'X-Nyx-App': '1' },
          body: JSON.stringify({
            model: model,
            payload: {
              contents: [{ role: 'user', parts: [{ text: prompt }] }],
              generationConfig: { temperature: 0.1 }
            }
          })
        });
        const data = await res.json().catch(() => ({}));
        const raw = (data && data.candidates && data.candidates[0] && data.candidates[0].content && data.candidates[0].content.parts || [])
          .map(p => p.text || '').join('').trim();
        const jm = raw.match(/\{[\s\S]*\}/);
        if (jm) plan = JSON.parse(jm[0]);
      } catch (e) {
        return { ok: false, error: 'AI planner unreachable: ' + ((e && e.message) || 'network error') };
      }

      if (!plan || !plan.action) {
        return { ok: false, error: 'AI planner se valid next step nahi mila.' };
      }

      const act = String(plan.action).toLowerCase();
      const reason = String(plan.reason || act).slice(0, 60);
      onStatus('Step ' + step + '/' + maxSteps + ': ' + reason);
      try { await executeDirect({ type: 'update_overlay', persona: persona, status: reason }); } catch (_) {}

      if (act === 'done') {
        return { ok: true, done: true, steps: history, message: reason || 'Task complete!' };
      }
      if (act === 'ask_user' || SENSITIVE_RE.test(String(plan.targetText || '') + ' ' + String(plan.reason || ''))) {
        return { ok: false, needsApproval: true, reason: reason, pendingAction: plan };
      }

      let execRes = null;
      if (act === 'open_app') {
        execRes = await executeDirect({ type: 'open_app', appName: plan.appName || plan.targetText || '' });
      } else if (act === 'click_text') {
        execRes = await plugin.performUiAction({ action: 'click_text', targetText: plan.targetText || '' });
      } else if (act === 'input_text') {
        execRes = await plugin.performUiAction({ action: 'input_text', targetText: plan.targetText || '', inputText: plan.inputText || '' });
      } else if (act === 'scroll') {
        execRes = await plugin.performUiAction({ action: 'scroll', direction: plan.direction || 'down' });
      } else if (act === 'back' || act === 'home') {
        execRes = await plugin.performUiAction({ action: act });
      }
      history.push({ step: step, action: act, target: plan.targetText || plan.appName || '', ok: !(execRes && execRes.ok === false) });
      await sleep(1400);
    }
    return { ok: true, done: false, steps: history, message: 'Max steps complete — screen check kar lo.' };
  }

  function stopScreenLoop() {
    _screenLoopAbort = true;
    return stopAll();
  }

  global.CaspiorNativeBridge = {
    version: '2.0.0',
    isNativeAvailable: isNativeAvailable,
    executeDirect: executeDirect,
    runTaskChain: runTaskChain,
    speak: speak,
    scheduleTask: function (opts) { const p = getPlugin(); return (p && typeof p.scheduleTask === 'function') ? p.scheduleTask(opts || {}) : Promise.resolve({ ok: false, error: 'Android APK required.' }); },
    listScheduledTasks: function () { const p = getPlugin(); return (p && typeof p.listScheduledTasks === 'function') ? p.listScheduledTasks() : Promise.resolve({ ok: false, tasks: [] }); },
    cancelScheduledTask: function (id) { const p = getPlugin(); return (p && typeof p.cancelScheduledTask === 'function') ? p.cancelScheduledTask({ id: id }) : Promise.resolve({ ok: false }); },
    stopSpeech: function () { const p = getPlugin(); try { if (global.speechSynthesis) global.speechSynthesis.cancel(); } catch (_) {} return (p && typeof p.stopSpeech === 'function') ? p.stopSpeech() : Promise.resolve({ stopped: true }); },
    listVoices: function () { const p = getPlugin(); return (p && typeof p.listVoices === 'function') ? p.listVoices() : Promise.resolve({ voices: [] }); },
    askVoiceConfirmation: askVoiceConfirmation,
    evaluateRisk: evaluateRisk,
    proposeAction: proposeAction,
    approve: approve,
    deny: deny,
    listPending: function () { return Array.from(pendingApprovals.values()); },
    checkPermissions: checkPermissions,
    openAccessibilitySettings: openAccessibilitySettings,
    stopAll: stopAll,
    runAutonomousScreenLoop: runAutonomousScreenLoop,
    stopScreenLoop: stopScreenLoop,
    getScreenSnapshot: function () { const p = getPlugin(); return p ? p.getScreenSnapshot() : Promise.resolve({ ok: false, error: 'Android APK required.' }); },
    startOverlay: function (opts) { return executeDirect(Object.assign({ type: 'start_overlay' }, opts || {})); },
    updateOverlay: function (opts) { return executeDirect(Object.assign({ type: 'update_overlay' }, opts || {})); },
    stopOverlay: function () { return executeDirect({ type: 'stop_overlay' }); },
    bindEvents: bindEvents
  };
})(window);
