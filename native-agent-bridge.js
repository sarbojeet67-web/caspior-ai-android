/**
 * Caspior AI — Native Android Bridge (native-agent-bridge.js)
 * Connects window.CaspiorSmartAgent to Capacitor 6 CaspiorAgent plugin.
 * Gracefully falls back when running in Chrome / browser preview.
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

  function evaluateRisk(action) {
    const type = String((action && action.type) || '').toLowerCase();
    if (type === 'call' || type === 'whatsapp' || type === 'ui_input') {
      return { risk: 'high_risk', reason: 'External contact or typing inside another app requires your approval.' };
    }
    if (type === 'open_app' || type === 'system_setting' || type === 'ui_click' || type === 'start_overlay' || type === 'stop_overlay') {
      return { risk: 'moderate', reason: 'Switching apps or tapping UI elements should be confirmed first.' };
    }
    return { risk: 'safe', reason: 'Read-only or non-destructive check.' };
  }

  const pendingApprovals = new Map();
  let seq = 0;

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

  async function executeConfirmed(action) {
    const plugin = getPlugin();
    if (!plugin) {
      return { ok: false, native: false, error: 'Native bridge only runs inside the Caspior Android APK (Chrome preview mode).' };
    }
    const type = String((action && action.type) || '').toLowerCase();
    if (type === 'start_overlay') return plugin.startOverlay({ title: action.title || 'CASPIOR AGENT', status: action.status || 'Background Active' });
    if (type === 'stop_overlay') return plugin.stopOverlay();
    if (type === 'open_app') return plugin.openApp({ packageName: action.packageName });
    if (type === 'system_setting') return plugin.openSystemSetting({ setting: action.setting || 'general' });
    if (type === 'call') return plugin.placeCall({ number: action.number, directCall: !!action.directCall, confirmed: true });
    if (type === 'whatsapp') return plugin.sendWhatsApp({ number: action.number, message: action.message || '', confirmed: true });
    if (type === 'ui_action' || type === 'ui_click' || type === 'ui_input') {
      return plugin.performUiAction({
        action: action.action || (type === 'ui_input' ? 'input_text' : 'click_text'),
        targetText: action.targetText || '',
        inputText: action.inputText || '',
        direction: action.direction || 'down',
        viewId: action.viewId || ''
      });
    }
    return { ok: false, error: 'Unsupported native action type: ' + type };
  }

  async function approve(id) {
    const entry = pendingApprovals.get(id);
    if (!entry) return { ok: false, error: 'Approval request not found.' };
    pendingApprovals.delete(id);
    try {
      const res = await executeConfirmed(entry.action);
      return { ok: true, id: id, result: res };
    } catch (err) {
      return { ok: false, id: id, error: (err && err.message) || String(err) };
    }
  }

  function deny(id) {
    const existed = pendingApprovals.delete(id);
    return { ok: true, denied: existed, id: id };
  }

  async function checkPermissions() {
    const plugin = getPlugin();
    if (!plugin) {
      return { available: false, allReady: false, reason: 'Running in browser preview.' };
    }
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

  global.CaspiorNativeBridge = {
    version: '1.0.0',
    isNativeAvailable: isNativeAvailable,
    evaluateRisk: evaluateRisk,
    proposeAction: proposeAction,
    approve: approve,
    deny: deny,
    listPending: function () { return Array.from(pendingApprovals.values()); },
    checkPermissions: checkPermissions,
    openAccessibilitySettings: openAccessibilitySettings,
    stopAll: stopAll,
    startOverlay: function (opts) { return executeConfirmed(Object.assign({ type: 'start_overlay' }, opts || {})); },
    stopOverlay: function () { return executeConfirmed({ type: 'stop_overlay' }); },
    bindEvents: bindEvents
  };
})(window);
