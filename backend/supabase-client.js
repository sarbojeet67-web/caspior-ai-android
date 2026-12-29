// Caspior AII — Supabase Auth & Per-User Cloud Sync (Zero-Dependency REST Client)
// Uses ONLY the public publishable key + Row-Level Security (auth.uid() = user_id).
(function (global) {
  const SB_URL = "https://fzfajiasxeszpldpgqaa.supabase.co";
  const SB_KEY = "sb_publishable_srwZYIRJcnO42uT76a-KmQ_6L9SOOvb";
  const SESS_KEY = "caspior_sb_session_v1";

  function getSession() {
    try { return JSON.parse(localStorage.getItem(SESS_KEY) || "null"); } catch (_) { return null; }
  }
  function setSession(s) {
    try {
      if (s) localStorage.setItem(SESS_KEY, JSON.stringify(s));
      else localStorage.removeItem(SESS_KEY);
    } catch (_) {}
  }

  function authHeaders(extra) {
    const sess = getSession();
    const h = {
      "Content-Type": "application/json",
      "apikey": SB_KEY
    };
    if (sess && sess.access_token) {
      h["Authorization"] = "Bearer " + sess.access_token;
    }
    return Object.assign(h, extra || {});
  }

  async function signUp(email, password) {
    const res = await fetch(SB_URL + "/auth/v1/signup", {
      method: "POST",
      headers: { "Content-Type": "application/json", "apikey": SB_KEY },
      body: JSON.stringify({ email, password })
    });
    const data = await res.json();
    if (!res.ok) throw new Error(data.msg || data.error_description || data.error || "Signup failed");
    if (data.access_token) setSession(data);
    return data;
  }

  async function signIn(email, password) {
    const res = await fetch(SB_URL + "/auth/v1/token?grant_type=password", {
      method: "POST",
      headers: { "Content-Type": "application/json", "apikey": SB_KEY },
      body: JSON.stringify({ email, password })
    });
    const data = await res.json();
    if (!res.ok) throw new Error(data.msg || data.error_description || data.error || "Login failed");
    setSession(data);
    return data;
  }

  async function refreshSession() {
    const sess = getSession();
    if (!sess || !sess.refresh_token) return null;
    try {
      const res = await fetch(SB_URL + "/auth/v1/token?grant_type=refresh_token", {
        method: "POST",
        headers: { "Content-Type": "application/json", "apikey": SB_KEY },
        body: JSON.stringify({ refresh_token: sess.refresh_token })
      });
      if (!res.ok) return null;
      const data = await res.json();
      if (data.access_token) setSession(data);
      return data;
    } catch (_) { return null; }
  }

  async function signOut() {
    const sess = getSession();
    try {
      if (sess && sess.access_token) {
        await fetch(SB_URL + "/auth/v1/logout", {
          method: "POST",
          headers: authHeaders()
        });
      }
    } catch (_) {}
    setSession(null);
  }

  function getUser() {
    const s = getSession();
    return s && s.user ? s.user : null;
  }

  async function saveChatMessage(persona, role, message) {
    const user = getUser();
    if (!user || !user.id || !message) return false;
    try {
      const res = await fetch(SB_URL + "/rest/v1/caspior_chats", {
        method: "POST",
        headers: authHeaders({ "Prefer": "return=minimal" }),
        body: JSON.stringify({
          user_id: user.id,
          persona: persona === "lyra" ? "lyra" : "jarvis",
          role: role === "user" ? "user" : "model",
          message: String(message).slice(0, 6000)
        })
      });
      return res.ok;
    } catch (_) { return false; }
  }

  async function loadUserChats() {
    const user = getUser();
    if (!user || !user.id) return null;
    try {
      const url = SB_URL + "/rest/v1/caspior_chats?select=persona,role,message,created_at&order=created_at.asc&limit=200";
      const res = await fetch(url, { headers: authHeaders() });
      if (!res.ok) return null;
      const rows = await res.json();
      const grouped = { lyra: [], jarvis: [] };
      for (const r of rows) {
        const p = r.persona === "lyra" ? "lyra" : "jarvis";
        grouped[p].push({ role: r.role, text: r.message });
      }
      return grouped;
    } catch (_) { return null; }
  }

  async function saveMemory(fact, category, sourcePersona) {
    const user = getUser();
    if (!user || !user.id || !fact) return false;
    try {
      const res = await fetch(SB_URL + "/rest/v1/caspior_memories", {
        method: "POST",
        headers: authHeaders({ "Prefer": "return=minimal" }),
        body: JSON.stringify({
          user_id: user.id,
          category: category || "general",
          fact: String(fact).slice(0, 1000),
          source_persona: sourcePersona || "shared"
        })
      });
      return res.ok;
    } catch (_) { return false; }
  }

  async function saveMoodEvent(emotionalState, lifePhase, uiMode) {
    const user = getUser();
    if (!user || !user.id) return false;
    try {
      const res = await fetch(SB_URL + "/rest/v1/caspior_mood_timeline", {
        method: "POST",
        headers: authHeaders({ "Prefer": "return=minimal" }),
        body: JSON.stringify({
          user_id: user.id,
          emotional_state: emotionalState || "neutral",
          life_phase: lifePhase || "general",
          ui_mode: uiMode || "chat"
        })
      });
      return res.ok;
    } catch (_) { return false; }
  }

  async function loadUserMemories() {
    const user = getUser();
    if (!user || !user.id) return [];
    try {
      const url = SB_URL + "/rest/v1/caspior_memories?select=category,fact,source_persona,created_at&order=created_at.asc&limit=100";
      const res = await fetch(url, { headers: authHeaders() });
      if (!res.ok) return [];
      return await res.json();
    } catch (_) { return []; }
  }

  global.CaspiorSupabase = {
    url: SB_URL,
    signUp,
    signIn,
    signOut,
    refreshSession,
    getSession,
    getUser,
    saveChatMessage,
    loadUserChats,
    saveMemory,
    loadUserMemories,
    saveMoodEvent
  };
})(window);
