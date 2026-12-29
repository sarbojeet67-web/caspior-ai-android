// Caspior AII Router (Client-Side Bridge v1.0)
// Zero extra API calls needed: runs locally with optional Cloudflare Worker /api/aii upgrade.
(function (global) {
  const MOOD_KEY = 'caspior_mood_timeline_v1';

  function triggerSoftHaptic(pattern) {
    try {
      if (navigator && typeof navigator.vibrate === 'function' && Array.isArray(pattern)) {
        navigator.vibrate(pattern);
      }
    } catch (_) {}
  }

  function analyzeHumanState(text) {
    const low = String(text || '').toLowerCase();
    let state = 'neutral', uiMode = 'chat', haptic = [10], lifePhase = 'general';

    if (/\b(sad|hurt|cry|rona|low|pain|dard|toot|akela|lonely|miss)\b/.test(low)) {
      state = 'sad_hurt'; uiMode = 'calm_empathy'; haptic = [18];
    } else if (/\b(angry|gussa|frustrated|irritated|chid|bakwas|fed up|hate)\b/.test(low)) {
      state = 'angry_frustrated'; uiMode = 'grounding'; haptic = [10];
    } else if (/\b(stress|tension|overwhelmed|thak|tired|burnout|pressure)\b/.test(low)) {
      state = 'stressed_overwhelmed'; uiMode = 'single_step'; haptic = [12, 40, 12];
    } else if (/\b(happy|excited|win|jeet|proud|passed|success|khush|maza|yay)\b/.test(low)) {
      state = 'happy_proud'; uiMode = 'celebrate'; haptic = [15, 30, 15];
    } else if (/\b(confused|dilemma|decide|decision|kya karun|choose|pros and cons|stuck)\b/.test(low)) {
      state = 'dilemma_confused'; uiMode = 'decision_card'; haptic = [12];
    }

    if (/\b(exam|study|padhai|result|college|marks)\b/.test(low)) lifePhase = 'student_exam_pressure';
    else if (/\b(startup|client|money|job|future|coding|agency|income)\b/.test(low)) lifePhase = 'career_startup_uncertainty';
    else if (/\b(family|ghar|papa|mummy|shaadi|expectation)\b/.test(low)) lifePhase = 'family_social_expectations';
    else if (/\b(pyar|love|breakup|heart|dil|ignore|fight)\b/.test(low)) lifePhase = 'relationship_emotional_weight';

    return { state, uiMode, lifePhase, haptic, ts: Date.now() };
  }

  function recordMoodEvent(text) {
    const entry = analyzeHumanState(text);
    if (entry.state === 'neutral' && entry.lifePhase === 'general') return entry;
    try {
      const list = JSON.parse(localStorage.getItem(MOOD_KEY) || '[]');
      list.push(entry);
      localStorage.setItem(MOOD_KEY, JSON.stringify(list.slice(-60)));
    } catch (_) {}
    triggerSoftHaptic(entry.haptic);
    return entry;
  }

  function getRecentMoodSummary() {
    try {
      const list = JSON.parse(localStorage.getItem(MOOD_KEY) || '[]');
      return list.slice(-5);
    } catch (_) {
      return [];
    }
  }

  global.CaspiorAII = {
    analyzeHumanState,
    recordMoodEvent,
    getRecentMoodSummary,
    triggerSoftHaptic,
  };
})(window);
