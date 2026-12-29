# Caspior AII — Backend Setup Guide (Free-Tier Friendly)

## Included Files (`backend/`)
1. `worker.js` — Cloudflare Worker AII Core API (`/api/health`, `/api/aii`, `/api/checkin`, plus backward-compatible Gemini proxy)
2. `wrangler.toml` — Cloudflare Worker config (verified Gemini models, zero hardcoded keys)
3. `psychology-engine.json` — Editable human emotion & life-phase psychology matrix
4. `aii-router.js` — Client-side mood detection, haptic feedback & local mood timeline bridge
5. `SUPABASE_SCHEMA.sql` — Optional free-tier PostgreSQL/Supabase schema for cloud memory sync

## Quick Deploy (Cloudflare Worker — Free Tier)
1. Open Cloudflare Dashboard -> **Workers & Pages** -> open your existing worker (`nyx-lyra-api`).
2. Replace worker code with `backend/worker.js` (or deploy via `wrangler deploy`).
3. Ensure secret `GEMINI_API_KEY` is saved under **Settings -> Variables & Secrets**.
4. Test health: open `https://<your-worker>.workers.dev/api/health` in browser.

## Optional Cloud Sync (Supabase Free Tier)
1. Create a free project on supabase.com.
2. Open **SQL Editor** -> paste `backend/SUPABASE_SCHEMA.sql` -> click **Run**.
3. Never expose service-role keys inside the Android app — use only public anon key + Row-Level Security.

## Honest Free-Tier Limits
- Gemini free-tier API quotas are counted per API key/project/model (adding voice names does not multiply quota).
- True background wake-word listening ("Hey Lyra") requires a native Foreground Mic Service; current proactive check-ins use Android `AlarmManager` notifications + in-app check-ins when opened.
