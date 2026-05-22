import http from 'http';
import { readFile, stat } from 'fs/promises';
import { createReadStream } from 'fs';
import { extname, join, normalize } from 'path';
import { randomUUID, createHash } from 'crypto';
import { URL } from 'url';

const PORT = process.env.PORT || 3000;
const BASE_URL = process.env.BASE_URL || `http://localhost:${PORT}`;
const SESSION_SECRET = process.env.SESSION_SECRET || 'change-me';

const OSU_CLIENT_ID = process.env.OSU_CLIENT_ID || '';
const OSU_CLIENT_SECRET = process.env.OSU_CLIENT_SECRET || '';
const OSU_REDIRECT = process.env.OSU_REDIRECT || `${BASE_URL}/auth/osu/callback`;

const DISCORD_CLIENT_ID = process.env.DISCORD_CLIENT_ID || '';
const DISCORD_CLIENT_SECRET = process.env.DISCORD_CLIENT_SECRET || '';
const DISCORD_REDIRECT = process.env.DISCORD_REDIRECT || `${BASE_URL}/auth/discord/callback`;

const sessions = new Map();
const profiles = new Map();

function parseCookies(req) {
  const cookies = {};
  const raw = req.headers.cookie || '';
  for (const pair of raw.split(';')) {
    const idx = pair.indexOf('=');
    if (idx > -1) cookies[pair.slice(0, idx).trim()] = decodeURIComponent(pair.slice(idx + 1));
  }
  return cookies;
}

function sign(value) {
  return createHash('sha256').update(`${value}:${SESSION_SECRET}`).digest('hex');
}

function getSession(req, res) {
  const cookies = parseCookies(req);
  const sidRaw = cookies.sid;
  if (sidRaw) {
    const [sid, sig] = sidRaw.split('.');
    if (sig === sign(sid) && sessions.has(sid)) return sessions.get(sid);
  }
  const sid = randomUUID();
  const session = { id: sid, createdAt: Date.now(), oauthState: {} };
  sessions.set(sid, session);
  res.setHeader('Set-Cookie', `sid=${sid}.${sign(sid)}; HttpOnly; Path=/; SameSite=Lax`);
  return session;
}

function json(res, code, data) {
  res.writeHead(code, { 'Content-Type': 'application/json; charset=utf-8' });
  res.end(JSON.stringify(data));
}

function redirect(res, to) {
  res.writeHead(302, { Location: to });
  res.end();
}

function authCompleted(session) {
  return Boolean(session.osuUser && session.discordUser);
}

async function fetchJson(url, options) {
  const r = await fetch(url, options);
  if (!r.ok) throw new Error(`${r.status} ${await r.text()}`);
  return r.json();
}

function ensureProfile(session) {
  if (!authCompleted(session)) return null;
  const key = `${session.osuUser.id}:${session.discordUser.id}`;
  if (!profiles.has(key)) profiles.set(key, { avatarSource: 'osu', createdAt: new Date().toISOString() });
  return { key, data: profiles.get(key) };
}

async function handleApi(req, res, url, session) {
  if (url.pathname === '/api/me') {
    const profile = ensureProfile(session);
    if (!profile) return json(res, 200, { authorized: false, hasOsu: !!session.osuUser, hasDiscord: !!session.discordUser });

    const avatar = profile.data.avatarSource === 'discord' ? session.discordUser.avatarUrl : session.osuUser.avatar_url;
    return json(res, 200, {
      authorized: true,
      user: {
        username: session.osuUser.username,
        country: session.osuUser.country_code,
        pp: session.osuUser.statistics.pp,
        playTimeHours: Math.round(session.osuUser.statistics.play_time / 3600),
        playCount: session.osuUser.statistics.play_count,
        globalRank: session.osuUser.statistics.global_rank,
        avatar,
        avatarSource: profile.data.avatarSource
      },
      topPlays: (session.osuBest || []).slice(0, 10).map((x) => ({
        pp: x.pp,
        acc: x.accuracy,
        combo: x.max_combo,
        beatmap: `${x.beatmapset?.artist || ''} - ${x.beatmapset?.title || ''}`,
        difficulty: x.beatmap?.version || ''
      }))
    });
  }

  if (url.pathname === '/api/avatar-source' && req.method === 'POST') {
    const bodyChunks = [];
    for await (const chunk of req) bodyChunks.push(chunk);
    const body = JSON.parse(Buffer.concat(bodyChunks).toString('utf8') || '{}');
    const profile = ensureProfile(session);
    if (!profile) return json(res, 403, { error: 'Finish osu + Discord auth first.' });
    if (!['osu', 'discord'].includes(body.source)) return json(res, 400, { error: 'Invalid source' });
    profile.data.avatarSource = body.source;
    return json(res, 200, { ok: true });
  }

  return false;
}

function serveFile(res, p) {
  const map = { '.html': 'text/html', '.css': 'text/css', '.js': 'application/javascript' };
  res.writeHead(200, { 'Content-Type': `${map[extname(p)] || 'text/plain'}; charset=utf-8` });
  createReadStream(p).pipe(res);
}

const server = http.createServer(async (req, res) => {
  try {
    const url = new URL(req.url, BASE_URL);
    const session = getSession(req, res);

    if (url.pathname.startsWith('/api/')) {
      const handled = await handleApi(req, res, url, session);
      if (handled === false) return json(res, 404, { error: 'Not found' });
      return;
    }

    if (url.pathname === '/auth/osu') {
      if (!OSU_CLIENT_ID || !OSU_CLIENT_SECRET) return json(res, 500, { error: 'OSU credentials missing in env' });
      const state = randomUUID();
      session.oauthState.osu = state;
      const authUrl = new URL('https://osu.ppy.sh/oauth/authorize');
      authUrl.searchParams.set('client_id', OSU_CLIENT_ID);
      authUrl.searchParams.set('redirect_uri', OSU_REDIRECT);
      authUrl.searchParams.set('response_type', 'code');
      authUrl.searchParams.set('scope', 'identify public');
      authUrl.searchParams.set('state', state);
      return redirect(res, authUrl.toString());
    }

    if (url.pathname === '/auth/osu/callback') {
      if (url.searchParams.get('state') !== session.oauthState.osu) return json(res, 400, { error: 'osu state mismatch' });
      const token = await fetchJson('https://osu.ppy.sh/oauth/token', {
        method: 'POST', headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ client_id: OSU_CLIENT_ID, client_secret: OSU_CLIENT_SECRET, code: url.searchParams.get('code'), grant_type: 'authorization_code', redirect_uri: OSU_REDIRECT })
      });
      const me = await fetchJson('https://osu.ppy.sh/api/v2/me', { headers: { Authorization: `Bearer ${token.access_token}` } });
      const best = await fetchJson('https://osu.ppy.sh/api/v2/me/scores/best?limit=10', { headers: { Authorization: `Bearer ${token.access_token}` } });
      session.osuUser = me;
      session.osuBest = best;
      return redirect(res, '/');
    }

    if (url.pathname === '/auth/discord') {
      if (!DISCORD_CLIENT_ID || !DISCORD_CLIENT_SECRET) return json(res, 500, { error: 'Discord credentials missing in env' });
      const state = randomUUID();
      session.oauthState.discord = state;
      const authUrl = new URL('https://discord.com/oauth2/authorize');
      authUrl.searchParams.set('client_id', DISCORD_CLIENT_ID);
      authUrl.searchParams.set('redirect_uri', DISCORD_REDIRECT);
      authUrl.searchParams.set('response_type', 'code');
      authUrl.searchParams.set('scope', 'identify');
      authUrl.searchParams.set('state', state);
      return redirect(res, authUrl.toString());
    }

    if (url.pathname === '/auth/discord/callback') {
      if (url.searchParams.get('state') !== session.oauthState.discord) return json(res, 400, { error: 'discord state mismatch' });
      const form = new URLSearchParams({
        client_id: DISCORD_CLIENT_ID,
        client_secret: DISCORD_CLIENT_SECRET,
        grant_type: 'authorization_code',
        code: url.searchParams.get('code'),
        redirect_uri: DISCORD_REDIRECT
      });
      const token = await fetchJson('https://discord.com/api/oauth2/token', { method: 'POST', headers: { 'Content-Type': 'application/x-www-form-urlencoded' }, body: form });
      const me = await fetchJson('https://discord.com/api/users/@me', { headers: { Authorization: `Bearer ${token.access_token}` } });
      session.discordUser = { ...me, avatarUrl: `https://cdn.discordapp.com/avatars/${me.id}/${me.avatar}.png` };
      return redirect(res, '/');
    }

    const publicRoot = join(process.cwd(), 'public');
    const target = url.pathname === '/' ? '/index.html' : url.pathname;
    const full = normalize(join(publicRoot, target));
    if (!full.startsWith(publicRoot)) return json(res, 403, { error: 'Forbidden' });
    await stat(full);
    serveFile(res, full);
  } catch (e) {
    json(res, 500, { error: e.message });
  }
});

server.listen(PORT, () => console.log(`Listening on ${BASE_URL}`));
