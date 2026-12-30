'use strict';

/**
 * Velocity X Cloud Bridge (Option A — Direct Bridge, NO Google Drive / NO Gmail required)
 *
 * Keeps TELEGRAM_BOT_TOKEN strictly secret on the server.
 * Each user pairs their own Telegram account in one tap via deep link:
 *   POST /pair/start  -> returns { pairingCode, deviceToken, deepLink }
 *   GET  /pair/status -> returns { linked, telegramUsername, telegramFirstName }
 *   POST /telegram/webhook -> receives /start <code> and any forwarded links/files
 *   GET  /inbox       -> returns ONLY that user's items (with signed /file/:id URLs)
 *   DELETE /inbox/:id -> removes an item from that user's inbox
 *   GET  /file/:id    -> proxies the Telegram file with HTTP Range (206) support
 *                        so Velocity X downloads at full 32-stream TURBO speed
 *                        and supports Watch While Downloading without exposing the bot token.
 */

const http = require('node:http');
const https = require('node:https');
const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');
const { URL } = require('node:url');

const PORT = Number(process.env.PORT || 8080);
const BOT_TOKEN = (process.env.TELEGRAM_BOT_TOKEN || '').trim();
const BOT_USERNAME = (process.env.TELEGRAM_BOT_USERNAME || '').replace(/^@/, '').trim();
const WEBHOOK_SECRET = (process.env.TELEGRAM_WEBHOOK_SECRET || '').trim();
const TG_API_BASE = (process.env.TELEGRAM_API_BASE_URL || 'https://api.telegram.org').replace(/\/+$/, '');
const PUBLIC_BASE_URL = (process.env.PUBLIC_BASE_URL || '').replace(/\/+$/, '');
const DATA_DIR = path.resolve(process.env.DATA_DIR || path.join(__dirname, 'data'));
const DB_FILE = path.join(DATA_DIR, 'store.json');
const SIGNING_SECRET = process.env.FILE_SIGNING_SECRET || crypto.createHash('sha256').update(BOT_TOKEN || 'dev-secret').digest('hex');

const IS_STANDARD_TG_API = TG_API_BASE.toLowerCase() === 'https://api.telegram.org';
const STANDARD_MAX_BYTES = 20 * 1024 * 1024; // 20 MB on hosted api.telegram.org
const PAIR_TTL_MS = 10 * 60 * 1000;          // 10 minutes
const FILE_URL_TTL_SEC = 6 * 60 * 60;        // 6 hours signed URL validity

fs.mkdirSync(DATA_DIR, { recursive: true });

/**
 * Simple atomic JSON store (zero native deps, safe on free tiers & Docker).
 * Schema:
 *   devices: { [deviceToken]: { deviceToken, pairingCode, pairingExpiresAt, telegramUserId, telegramUsername, telegramFirstName, createdAt } }
 *   pairCodes: { [pairingCode]: deviceToken }
 *   inboxByUser: { [telegramUserId]: [ { id, kind, title, fileName, fileSizeBytes, mimeType, directUrl, fileId, timestampSec, exceedsStandardLimit } ] }
 */
function loadDb() {
  try {
    if (fs.existsSync(DB_FILE)) {
      const parsed = JSON.parse(fs.readFileSync(DB_FILE, 'utf8'));
      return {
        devices: parsed.devices || {},
        pairCodes: parsed.pairCodes || {},
        inboxByUser: parsed.inboxByUser || {}
      };
    }
  } catch (_) {
    // Fall back to empty store
  }
  return { devices: {}, pairCodes: {}, inboxByUser: {} };
}

const db = loadDb();

function saveDb() {
  const tmp = DB_FILE + '.tmp';
  fs.writeFileSync(tmp, JSON.stringify(db, null, 2));
  fs.renameSync(tmp, DB_FILE);
}

function sendJson(res, status, payload) {
  const body = JSON.stringify(payload);
  res.writeHead(status, {
    'Content-Type': 'application/json; charset=utf-8',
    'Content-Length': Buffer.byteLength(body),
    'Cache-Control': 'no-store'
  });
  res.end(body);
}

function readBody(req, maxBytes = 2 * 1024 * 1024) {
  return new Promise((resolve, reject) => {
    const chunks = [];
    let total = 0;
    req.on('data', (chunk) => {
      total += chunk.length;
      if (total > maxBytes) {
        req.destroy();
        reject(new Error('Request body too large'));
        return;
      }
      chunks.push(chunk);
    });
    req.on('end', () => resolve(Buffer.concat(chunks).toString('utf8')));
    req.on('error', reject);
  });
}

function getBearerToken(req) {
  const auth = req.headers.authorization || '';
  if (auth.toLowerCase().startsWith('bearer ')) {
    return auth.slice(7).trim();
  }
  return '';
}

function getPublicBase(req) {
  if (PUBLIC_BASE_URL) return PUBLIC_BASE_URL;
  const proto = req.headers['x-forwarded-proto'] || 'http';
  const host = req.headers['x-forwarded-host'] || req.headers.host || `localhost:${PORT}`;
  return `${proto}://${host}`;
}

function signFileAccess(itemId, tgUserId, expSec) {
  const data = `${itemId}:${tgUserId}:${expSec}`;
  return crypto.createHmac('sha256', SIGNING_SECRET).update(data).digest('hex');
}

function verifyFileAccess(itemId, tgUserId, expSec, sig) {
  if (!sig || !expSec || Number(expSec) < Math.floor(Date.now() / 1000)) return false;
  const expected = signFileAccess(itemId, tgUserId, expSec);
  const a = Buffer.from(sig, 'utf8');
  const b = Buffer.from(expected, 'utf8');
  return a.length === b.length && crypto.timingSafeEqual(a, b);
}

function sanitizeFileName(raw, fallback = 'download.bin') {
  const base = String(raw || '')
    .replace(/\\/g, '/')
    .split('/')
    .pop()
    .split('?')[0]
    .replace(/[\\/:*?"<>|\x00-\x1f\x7f]/g, '_')
    .replace(/\.\./g, '_')
    .trim();
  return base || fallback;
}

function extractFirstUrl(text) {
  if (!text) return null;
  const m = String(text).match(/https?:\/\/[^\s<>"{}|\\^`]+/i);
  return m ? m[0].replace(/[.,;)]+$/, '') : null;
}

function guessExtFromMime(mime) {
  const clean = String(mime || '').split(';')[0].trim().toLowerCase();
  const map = {
    'video/mp4': '.mp4',
    'video/x-matroska': '.mkv',
    'video/webm': '.webm',
    'audio/mpeg': '.mp3',
    'audio/mp4': '.m4a',
    'application/pdf': '.pdf',
    'application/zip': '.zip',
    'application/vnd.android.package-archive': '.apk'
  };
  return map[clean] || '.bin';
}

function tgApiRequest(method, payload) {
  if (!BOT_TOKEN) return Promise.reject(new Error('TELEGRAM_BOT_TOKEN is not configured'));
  return new Promise((resolve, reject) => {
    const endpoint = new URL(`${TG_API_BASE}/bot${BOT_TOKEN}/${method}`);
    const body = payload ? JSON.stringify(payload) : null;
    const lib = endpoint.protocol === 'https:' ? https : http;
    const req = lib.request(endpoint, {
      method: body ? 'POST' : 'GET',
      headers: body ? {
        'Content-Type': 'application/json',
        'Content-Length': Buffer.byteLength(body)
      } : {}
    }, (resp) => {
      const chunks = [];
      resp.on('data', (c) => chunks.push(c));
      resp.on('end', () => {
        try {
          const json = JSON.parse(Buffer.concat(chunks).toString('utf8'));
          resolve(json);
        } catch (e) {
          reject(new Error('Invalid JSON from Telegram API'));
        }
      });
    });
    req.on('error', reject);
    if (body) req.write(body);
    req.end();
  });
}

async function sendTelegramReply(chatId, text) {
  try {
    await tgApiRequest('sendMessage', { chat_id: chatId, text });
  } catch (_) {
    // Non-fatal
  }
}

function addInboxItem(tgUserId, item) {
  const key = String(tgUserId);
  if (!db.inboxByUser[key]) db.inboxByUser[key] = [];
  db.inboxByUser[key].unshift(item);
  if (db.inboxByUser[key].length > 150) {
    db.inboxByUser[key] = db.inboxByUser[key].slice(0, 150);
  }
  saveDb();
}

function formatInboxForClient(tgUserId, baseUrl) {
  const items = db.inboxByUser[String(tgUserId)] || [];
  const exp = Math.floor(Date.now() / 1000) + FILE_URL_TTL_SEC;
  return items.map((item) => {
    let downloadUrl = item.directUrl || null;
    if (!downloadUrl && item.fileId) {
      const sig = signFileAccess(item.id, tgUserId, exp);
      downloadUrl = `${baseUrl}/file/${encodeURIComponent(item.id)}?u=${encodeURIComponent(tgUserId)}&exp=${exp}&sig=${sig}`;
    }
    return {
      id: item.id,
      kind: item.kind,
      title: item.title,
      fileName: item.fileName,
      fileSizeBytes: item.fileSizeBytes,
      mimeType: item.mimeType,
      downloadUrl,
      timestampSec: item.timestampSec,
      exceedsStandardLimit: Boolean(item.exceedsStandardLimit)
    };
  });
}

function findInboxItem(tgUserId, itemId) {
  const items = db.inboxByUser[String(tgUserId)] || [];
  return items.find((i) => i.id === itemId) || null;
}

async function proxyTelegramFile(req, res, item) {
  const getFileResp = await tgApiRequest('getFile', { file_id: item.fileId });
  if (!getFileResp || !getFileResp.ok || !getFileResp.result || !getFileResp.result.file_path) {
    const msg = (getFileResp && getFileResp.description) || 'Unable to resolve file from Telegram';
    sendJson(res, 502, { ok: false, error: msg });
    return;
  }

  const filePath = String(getFileResp.result.file_path).replace(/^\/+/, '');
  const upstreamUrl = new URL(`${TG_API_BASE}/file/bot${BOT_TOKEN}/${filePath}`);
  const lib = upstreamUrl.protocol === 'https:' ? https : http;

  const upstreamHeaders = {};
  if (req.headers.range) {
    upstreamHeaders.Range = req.headers.range;
  }

  const upstreamReq = lib.request(upstreamUrl, {
    method: req.method === 'HEAD' ? 'HEAD' : 'GET',
    headers: upstreamHeaders
  }, (upstreamRes) => {
    const headers = {
      'Content-Type': item.mimeType || upstreamRes.headers['content-type'] || 'application/octet-stream',
      'Content-Disposition': `attachment; filename="${item.fileName.replace(/"/g, '_')}"`,
      'Accept-Ranges': upstreamRes.headers['accept-ranges'] || 'bytes'
    };
    if (upstreamRes.headers['content-length']) {
      headers['Content-Length'] = upstreamRes.headers['content-length'];
    }
    if (upstreamRes.headers['content-range']) {
      headers['Content-Range'] = upstreamRes.headers['content-range'];
    }
    res.writeHead(upstreamRes.statusCode || 200, headers);
    if (req.method === 'HEAD') {
      res.end();
      upstreamRes.resume();
      return;
    }
    upstreamRes.pipe(res);
  });

  upstreamReq.on('error', () => {
    if (!res.headersSent) {
      sendJson(res, 502, { ok: false, error: 'Upstream Telegram file stream error' });
    } else {
      res.end();
    }
  });
  req.on('close', () => upstreamReq.destroy());
  upstreamReq.end();
}

async function handleTelegramUpdate(update) {
  const msg = update.message || update.channel_post;
  if (!msg) return;

  const chatId = msg.chat && msg.chat.id;
  const from = msg.from || msg.chat || {};
  const tgUserId = from.id;
  if (!tgUserId) return;

  const text = String(msg.text || msg.caption || '').trim();

  // Handle one-tap deep-link pairing: /start <pairingCode>
  if (text.startsWith('/start')) {
    const parts = text.split(/\s+/);
    const code = (parts[1] || '').trim().toUpperCase();
    if (code && db.pairCodes[code]) {
      const deviceToken = db.pairCodes[code];
      const device = db.devices[deviceToken];
      if (device && device.pairingExpiresAt >= Date.now()) {
        device.telegramUserId = tgUserId;
        device.telegramUsername = from.username || '';
        device.telegramFirstName = from.first_name || 'User';
        device.linkedAt = Date.now();
        delete db.pairCodes[code];
        saveDb();
        await sendTelegramReply(
          chatId,
          `Connected to Velocity X!\n\nForward or send any video, file, or download link here and it will appear in your Velocity X Inbox for 32-stream TURBO download.`
        );
        return;
      }
    }
    await sendTelegramReply(
      chatId,
      'Welcome to Velocity X Cloud Bridge!\n\nTo connect your phone: open Velocity X → Bot → Connect Telegram, then tap Start.'
    );
    return;
  }

  const nowSec = Math.floor(Date.now() / 1000);
  const messageId = msg.message_id || Date.now();
  const itemId = `vx_${Date.now()}_${crypto.randomBytes(4).toString('hex')}`;
  const replyBaseUrl = PUBLIC_BASE_URL || 'https://velocityx-ymxi.onrender.com';

  const makeDirectLink = () => {
    const exp = nowSec + FILE_URL_TTL_SEC;
    const sig = signFileAccess(itemId, tgUserId, exp);
    return `${replyBaseUrl}/file/${encodeURIComponent(itemId)}?u=${encodeURIComponent(tgUserId)}&exp=${exp}&sig=${sig}`;
  };

  if (msg.video && msg.video.file_id) {
    const size = Number(msg.video.file_size || -1);
    const mime = msg.video.mime_type || 'video/mp4';
    const rawName = msg.video.file_name || `velocity_video_${messageId}.mp4`;
    const overLimit = IS_STANDARD_TG_API && size > STANDARD_MAX_BYTES;
    addInboxItem(tgUserId, {
      id: itemId,
      kind: 'VIDEO',
      title: text || rawName,
      fileName: sanitizeFileName(rawName),
      fileSizeBytes: size,
      mimeType: mime,
      fileId: msg.video.file_id,
      timestampSec: nowSec,
      exceedsStandardLimit: overLimit
    });
    if (overLimit) {
      await sendTelegramReply(
        chatId,
        'Added to your Velocity X Inbox.\nNote: This video is over Telegram\'s 20 MB free Bot API limit. For big files (up to 2 GB), self-host Local Bot API Server or send a direct HTTP/HTTPS link.'
      );
    } else {
      await sendTelegramReply(
        chatId,
        `Ready for Velocity X!\n\nDirect Download Link (paste in Velocity X):\n${makeDirectLink()}\n\nAlso added to your Velocity X Bot Inbox.`
      );
    }
    return;
  }

  if (msg.document && msg.document.file_id) {
    const size = Number(msg.document.file_size || -1);
    const mime = msg.document.mime_type || 'application/octet-stream';
    const rawName = msg.document.file_name || `velocity_file_${messageId}${guessExtFromMime(mime)}`;
    const overLimit = IS_STANDARD_TG_API && size > STANDARD_MAX_BYTES;
    addInboxItem(tgUserId, {
      id: itemId,
      kind: 'DOCUMENT',
      title: text || rawName,
      fileName: sanitizeFileName(rawName),
      fileSizeBytes: size,
      mimeType: mime,
      fileId: msg.document.file_id,
      timestampSec: nowSec,
      exceedsStandardLimit: overLimit
    });
    if (overLimit) {
      await sendTelegramReply(
        chatId,
        'Added to your Velocity X Inbox.\nNote: This file is over Telegram\'s 20 MB free Bot API limit.'
      );
    } else {
      await sendTelegramReply(
        chatId,
        `Ready for Velocity X!\n\nDirect Download Link (paste in Velocity X):\n${makeDirectLink()}\n\nAlso added to your Velocity X Bot Inbox.`
      );
    }
    return;
  }

  if (msg.audio && msg.audio.file_id) {
    const size = Number(msg.audio.file_size || -1);
    const mime = msg.audio.mime_type || 'audio/mpeg';
    const rawName = msg.audio.file_name || `${msg.audio.title || `velocity_audio_${messageId}`}.mp3`;
    const overLimit = IS_STANDARD_TG_API && size > STANDARD_MAX_BYTES;
    addInboxItem(tgUserId, {
      id: itemId,
      kind: 'AUDIO',
      title: msg.audio.title || rawName,
      fileName: sanitizeFileName(rawName),
      fileSizeBytes: size,
      mimeType: mime,
      fileId: msg.audio.file_id,
      timestampSec: nowSec,
      exceedsStandardLimit: overLimit
    });
    if (overLimit) {
      await sendTelegramReply(chatId, 'Audio added to your Velocity X Inbox. (Over Telegram\'s 20 MB free Bot API limit.)');
    } else {
      await sendTelegramReply(
        chatId,
        `Ready for Velocity X!\n\nDirect Download Link:\n${makeDirectLink()}`
      );
    }
    return;
  }

  const extractedUrl = extractFirstUrl(text);
  if (extractedUrl) {
    const guessedName = sanitizeFileName(extractedUrl.split('/').pop() || `download_${messageId}.bin`);
    addInboxItem(tgUserId, {
      id: itemId,
      kind: 'LINK',
      title: guessedName,
      fileName: guessedName,
      fileSizeBytes: -1,
      mimeType: 'application/octet-stream',
      directUrl: extractedUrl,
      timestampSec: nowSec,
      exceedsStandardLimit: false
    });
    await sendTelegramReply(chatId, 'Link added to your Velocity X Inbox! Open the app to download at TURBO speed.');
  }
}

const server = http.createServer(async (req, res) => {
  try {
    const parsedUrl = new URL(req.url || '/', `http://${req.headers.host || 'localhost'}`);
    const pathname = parsedUrl.pathname;

    if (pathname === '/health' && req.method === 'GET') {
      sendJson(res, 200, {
        ok: true,
        service: 'velocityx-cloud-bridge',
        mode: 'direct-bridge',
        botConfigured: Boolean(BOT_TOKEN && BOT_USERNAME),
        standardApiLimitMb: IS_STANDARD_TG_API ? 20 : 2048
      });
      return;
    }

    if (pathname === '/pair/start' && req.method === 'POST') {
      if (!BOT_USERNAME) {
        sendJson(res, 503, { ok: false, error: 'TELEGRAM_BOT_USERNAME is not configured on the server' });
        return;
      }
      const pairingCode = crypto.randomBytes(4).toString('hex').toUpperCase();
      const deviceToken = crypto.randomBytes(24).toString('hex');
      db.devices[deviceToken] = {
        deviceToken,
        pairingCode,
        pairingExpiresAt: Date.now() + PAIR_TTL_MS,
        telegramUserId: null,
        telegramUsername: '',
        telegramFirstName: '',
        createdAt: Date.now()
      };
      db.pairCodes[pairingCode] = deviceToken;
      saveDb();

      sendJson(res, 200, {
        ok: true,
        pairingCode,
        deviceToken,
        botUsername: BOT_USERNAME,
        deepLink: `https://t.me/${BOT_USERNAME}?start=${pairingCode}`
      });
      return;
    }

    if (pathname === '/pair/status' && req.method === 'GET') {
      const token = getBearerToken(req);
      const device = token ? db.devices[token] : null;
      if (!device) {
        sendJson(res, 401, { ok: false, error: 'Invalid device token' });
        return;
      }
      sendJson(res, 200, {
        ok: true,
        linked: Boolean(device.telegramUserId),
        telegramUsername: device.telegramUsername || '',
        telegramFirstName: device.telegramFirstName || '',
        botUsername: BOT_USERNAME
      });
      return;
    }

    if (pathname === '/inbox' && req.method === 'GET') {
      const token = getBearerToken(req);
      const device = token ? db.devices[token] : null;
      if (!device || !device.telegramUserId) {
        sendJson(res, 401, { ok: false, error: 'Telegram account is not linked yet' });
        return;
      }
      const items = formatInboxForClient(device.telegramUserId, getPublicBase(req));
      sendJson(res, 200, { ok: true, items });
      return;
    }

    if (pathname.startsWith('/inbox/') && req.method === 'DELETE') {
      const token = getBearerToken(req);
      const device = token ? db.devices[token] : null;
      if (!device || !device.telegramUserId) {
        sendJson(res, 401, { ok: false, error: 'Unauthorized' });
        return;
      }
      const itemId = decodeURIComponent(pathname.slice('/inbox/'.length));
      const key = String(device.telegramUserId);
      const before = (db.inboxByUser[key] || []).length;
      db.inboxByUser[key] = (db.inboxByUser[key] || []).filter((i) => i.id !== itemId);
      if (db.inboxByUser[key].length !== before) saveDb();
      sendJson(res, 200, { ok: true });
      return;
    }

    if (pathname.startsWith('/file/') && (req.method === 'GET' || req.method === 'HEAD')) {
      const itemId = decodeURIComponent(pathname.slice('/file/'.length));
      const token = getBearerToken(req);
      let tgUserId = null;

      if (token && db.devices[token] && db.devices[token].telegramUserId) {
        tgUserId = db.devices[token].telegramUserId;
      } else {
        const u = parsedUrl.searchParams.get('u');
        const exp = parsedUrl.searchParams.get('exp');
        const sig = parsedUrl.searchParams.get('sig');
        if (u && verifyFileAccess(itemId, u, exp, sig)) {
          tgUserId = u;
        }
      }

      if (!tgUserId) {
        sendJson(res, 401, { ok: false, error: 'Unauthorized file request' });
        return;
      }
      const item = findInboxItem(tgUserId, itemId);
      if (!item || !item.fileId) {
        sendJson(res, 404, { ok: false, error: 'File not found' });
        return;
      }
      await proxyTelegramFile(req, res, item);
      return;
    }

    if (pathname === '/telegram/webhook' && req.method === 'POST') {
      if (WEBHOOK_SECRET) {
        const headerSecret = req.headers['x-telegram-bot-api-secret-token'] || '';
        if (headerSecret !== WEBHOOK_SECRET) {
          sendJson(res, 403, { ok: false, error: 'Invalid webhook secret' });
          return;
        }
      }
      const raw = await readBody(req);
      const update = JSON.parse(raw || '{}');
      await handleTelegramUpdate(update);
      sendJson(res, 200, { ok: true });
      return;
    }

    sendJson(res, 404, { ok: false, error: 'Not found' });
  } catch (err) {
    sendJson(res, 500, { ok: false, error: err && err.message ? err.message : 'Internal server error' });
  }
});

if (require.main === module) {
  server.listen(PORT, () => {
    console.log(`Velocity X Cloud Bridge listening on :${PORT} (bot=${BOT_USERNAME || 'UNSET'}, api=${IS_STANDARD_TG_API ? 'standard' : 'local'})`);
  });
}

module.exports = { server, handleTelegramUpdate, db };
