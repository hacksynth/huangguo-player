// HPP 1.0 精简宿主：在 WebView 里实现插件看到的 hg.*，网络与图片交给原生。
// 只实现单文件数据源插件需要的部分；未实现的模块调用时抛 UNSUPPORTED。

export const HOST_VERSION = '0.1.0';

export class PluginError extends Error {
  constructor(code, message, opts) {
    super(message || code);
    const o = opts || {};
    this.name = 'PluginError';
    this.code = code || 'INTERNAL';
    this.retryable = !!o.retryable;
    if (o.retryAfterSec != null) this.retryAfterSec = o.retryAfterSec;
    if (o.details !== undefined) this.details = o.details;
    if (o.cause !== undefined) this.cause = o.cause;
  }
}

// ---- 编码 -------------------------------------------------------------------

const enc = new TextEncoder();

export function bytesToB64(bytes) {
  let s = '';
  for (let i = 0; i < bytes.length; i += 0x8000) {
    s += String.fromCharCode.apply(null, bytes.subarray(i, i + 0x8000));
  }
  return btoa(s);
}

export function b64ToBytes(b64) {
  if (!b64) return new Uint8Array(0);
  let t = String(b64).replace(/-/g, '+').replace(/_/g, '/').replace(/\s+/g, '');
  while (t.length % 4) t += '=';
  let bin;
  try {
    bin = atob(t);
  } catch (e) {
    throw new PluginError('INVALID_ARGUMENT', 'Base64 不合法');
  }
  const out = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
  return out;
}

function toBytes(data) {
  if (data instanceof Uint8Array) return data;
  if (typeof data === 'string') return enc.encode(data);
  throw new PluginError('INVALID_ARGUMENT', '需要字符串或 Uint8Array');
}

function decodeText(bytes, charset) {
  const cs = (charset || 'utf-8').toLowerCase();
  try {
    return new TextDecoder(cs).decode(bytes);
  } catch (e) {
    return new TextDecoder('utf-8').decode(bytes);
  }
}

function charsetOf(contentType) {
  const m = /charset=([^;]+)/i.exec(contentType || '');
  return m ? m[1].trim().replace(/"/g, '') : undefined;
}

const codec = {
  base64Encode(data, options) {
    const o = options || {};
    let s = bytesToB64(toBytes(data));
    if (o.urlSafe) s = s.replace(/\+/g, '-').replace(/\//g, '_');
    if (o.pad === false) s = s.replace(/=+$/, '');
    return s;
  },
  base64Decode: b64ToBytes,
  hexEncode(data) {
    const b = toBytes(data);
    let s = '';
    for (let i = 0; i < b.length; i++) s += b[i].toString(16).padStart(2, '0');
    return s;
  },
  hexDecode(text) {
    const t = String(text);
    if (t.length % 2 || /[^0-9a-f]/i.test(t)) throw new PluginError('INVALID_ARGUMENT', 'hex 不合法');
    const out = new Uint8Array(t.length / 2);
    for (let i = 0; i < out.length; i++) out[i] = parseInt(t.substr(i * 2, 2), 16);
    return out;
  },
  utf8Encode: (text) => enc.encode(String(text)),
  utf8Decode: (data) => new TextDecoder('utf-8').decode(data),
  decodeText,
};

// ---- 原生桥 -----------------------------------------------------------------

const pending = new Map();
let seq = 0;

window.__hgResolve = function (id, json) {
  const cb = pending.get(id);
  if (!cb) return;
  pending.delete(id);
  let r;
  try {
    r = JSON.parse(json);
  } catch (e) {
    r = { ok: false, code: 'INTERNAL', message: '宿主响应损坏' };
  }
  cb(r);
};

function hasNative() {
  return typeof window.HGNative === 'object' && window.HGNative && typeof window.HGNative.request === 'function';
}

function nativeRequest(req, signal) {
  return new Promise((resolve, reject) => {
    if (signal && signal.aborted) return reject(new PluginError('CANCELLED', '已取消'));
    if (!hasNative()) return reject(new PluginError('UNSUPPORTED', '需要在 App 内运行'));
    const id = 'r' + ++seq;
    const onAbort = () => {
      pending.delete(id);
      try {
        window.HGNative.cancel(id);
      } catch (e) {}
      reject(new PluginError('CANCELLED', '已取消'));
    };
    if (signal) signal.addEventListener('abort', onAbort, { once: true });
    pending.set(id, (r) => {
      if (signal) signal.removeEventListener('abort', onAbort);
      resolve(r);
    });
    window.HGNative.request(id, JSON.stringify(req));
  });
}

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

/** 宿主自己用的简单 GET（导入插件、读 manifest）。 */
export async function hostGetText(url) {
  const r = await nativeRequest({ url, method: 'GET', headers: {}, timeoutMs: 20000, followRedirects: true, maxBytes: 4 * 1024 * 1024 });
  if (!r.ok) throw new PluginError(r.code, r.message);
  if (r.status < 200 || r.status >= 300) throw new PluginError('UPSTREAM_ERROR', 'HTTP ' + r.status);
  return decodeText(b64ToBytes(r.bodyB64), charsetOf(r.headers['content-type']));
}

// ---- hg ---------------------------------------------------------------------

function hasHeader(h, name) {
  const n = name.toLowerCase();
  return Object.keys(h).some((k) => k.toLowerCase() === n);
}

function makeHttp(meta) {
  return {
    async fetch(r) {
      if (!r || typeof r.url !== 'string') throw new PluginError('INVALID_ARGUMENT', '缺少 url');
      let url;
      try {
        url = new URL(r.url);
      } catch (e) {
        throw new PluginError('INVALID_ARGUMENT', '地址不合法');
      }
      if (url.protocol !== 'https:' && url.protocol !== 'http:') throw new PluginError('INVALID_ARGUMENT', '只支持 HTTP(S)');
      if (r.query) {
        for (const k of Object.keys(r.query)) {
          const v = r.query[k];
          if (v !== undefined && v !== null) url.searchParams.append(k, String(v));
        }
      }
      const method = String(r.method || 'GET').toUpperCase();
      const headers = Object.assign({}, r.headers || {});
      if (!hasHeader(headers, 'user-agent')) {
        const ua = meta.defaultHeaders && (meta.defaultHeaders['User-Agent'] || meta.defaultHeaders['user-agent']);
        headers['User-Agent'] = ua || 'HGhub/' + HOST_VERSION + ' (Android)';
      }

      let bodyB64 = null;
      let ct = null;
      if (r.body != null) {
        if (method === 'GET' || method === 'HEAD') throw new PluginError('INVALID_ARGUMENT', 'GET 不能带请求体');
        const b = r.body;
        if (typeof b === 'string') {
          bodyB64 = bytesToB64(enc.encode(b));
          ct = 'text/plain;charset=utf-8';
        } else if (b instanceof Uint8Array) {
          bodyB64 = bytesToB64(b);
          ct = 'application/octet-stream';
        } else if (typeof b === 'object' && 'json' in b) {
          bodyB64 = bytesToB64(enc.encode(JSON.stringify(b.json)));
          ct = 'application/json';
        } else if (typeof b === 'object' && 'form' in b) {
          bodyB64 = bytesToB64(enc.encode(new URLSearchParams(b.form).toString()));
          ct = 'application/x-www-form-urlencoded';
        } else {
          throw new PluginError('INVALID_ARGUMENT', '请求体格式不支持');
        }
        if (ct && !hasHeader(headers, 'content-type')) headers['Content-Type'] = ct;
      }

      const retries = method === 'GET' || method === 'HEAD' ? Math.min(Math.max(r.retry | 0, 0), 2) : 0;
      const delays = [400, 1200];
      const req = {
        url: url.toString(),
        method,
        headers,
        bodyB64,
        timeoutMs: Math.min(r.timeoutMs || 15000, 30000),
        followRedirects: r.redirect !== 'manual' && bodyB64 == null,
        maxBytes: Math.min(r.maxBytes || 2 * 1024 * 1024, 8 * 1024 * 1024),
      };

      for (let attempt = 0; ; attempt++) {
        const res = await nativeRequest(req, r.signal);
        const retryable = !res.ok ? res.code === 'NETWORK' || res.code === 'TIMEOUT' : res.status >= 500;
        if (retryable && attempt < retries) {
          await sleep(delays[attempt]);
          continue;
        }
        if (!res.ok) throw new PluginError(res.code, res.message);
        const bytes = b64ToBytes(res.bodyB64);
        const rt = r.responseType || 'text';
        let data;
        if (rt === 'bytes') data = bytes;
        else {
          const text = decodeText(bytes, r.charset || charsetOf(res.headers['content-type']));
          if (rt === 'json') {
            try {
              data = JSON.parse(text);
            } catch (e) {
              throw new PluginError('UPSTREAM_CHANGED', '响应不是合法 JSON');
            }
          } else data = text;
        }
        return {
          status: res.status,
          ok: res.status >= 200 && res.status < 300,
          url: res.url,
          headers: res.headers || {},
          setCookies: res.setCookies || [],
          data,
          fromCache: false,
        };
      }
    },
  };
}

function unsupported(name) {
  return new Proxy(
    {},
    {
      get(_, prop) {
        if (prop === 'then') return undefined;
        return () => {
          throw new PluginError('UNSUPPORTED', '宿主未实现 hg.' + name + '.' + String(prop));
        };
      },
    }
  );
}

function makeStorage(pluginId) {
  const prefix = 'hgs:' + pluginId + ':';
  return {
    async get(key) {
      const v = localStorage.getItem(prefix + key);
      return v == null ? undefined : JSON.parse(v);
    },
    async set(key, value) {
      if (value === undefined) localStorage.removeItem(prefix + key);
      else localStorage.setItem(prefix + key, JSON.stringify(value));
    },
    async delete(key) {
      localStorage.removeItem(prefix + key);
    },
    async keys() {
      const out = [];
      for (let i = 0; i < localStorage.length; i++) {
        const k = localStorage.key(i);
        if (k && k.indexOf(prefix) === 0) out.push(k.slice(prefix.length));
      }
      return out;
    },
    async clear() {
      for (const k of await this.keys()) localStorage.removeItem(prefix + k);
    },
  };
}

function makeSettings(meta) {
  const defs = Array.isArray(meta.settings) ? meta.settings : [];
  const saved = JSON.parse(localStorage.getItem('hgset:' + meta.id) || '{}');
  return {
    get(key) {
      if (key in saved) return saved[key];
      const d = defs.find((s) => s && s.key === key);
      return d ? d.default : undefined;
    },
    all() {
      const out = {};
      for (const d of defs) if (d && d.key) out[d.key] = this.get(d.key);
      return Object.assign(out, saved);
    },
  };
}

export function createHg(meta, endpointCurrent) {
  const current = endpointCurrent || null;
  return {
    env: {
      platform: 'android',
      hostVersion: HOST_VERSION,
      protocol: 1,
      locale: navigator.language || 'zh-CN',
      features: [],
      has: () => false,
    },
    endpoint: {
      current,
      url(path) {
        if (!current) throw new PluginError('UNSUPPORTED', '没有站点线路');
        if (typeof path !== 'string' || path[0] !== '/' || path[1] === '/') throw new PluginError('INVALID_ARGUMENT', '路径不合法');
        return current.url.replace(/\/$/, '') + path;
      },
    },
    http: makeHttp(meta),
    storage: makeStorage(meta.id),
    settings: makeSettings(meta),
    codec,
    log: {
      debug: (...a) => console.debug('[' + meta.id + ']', ...a),
      info: (...a) => console.info('[' + meta.id + ']', ...a),
      warn: (...a) => console.warn('[' + meta.id + ']', ...a),
      error: (...a) => console.error('[' + meta.id + ']', ...a),
    },
    crypto: unsupported('crypto'),
    html: unsupported('html'),
    cookies: unsupported('cookies'),
    webview: unsupported('webview'),
    PluginError,
  };
}

// ---- 插件装载 ---------------------------------------------------------------

export async function evaluateModule(source) {
  const blob = new Blob([source], { type: 'text/javascript' });
  const u = URL.createObjectURL(blob);
  let mod;
  try {
    mod = await import(u);
  } finally {
    URL.revokeObjectURL(u);
  }
  if (!mod || !mod.meta || typeof mod.meta.id !== 'string' || typeof mod.default !== 'function') {
    throw new PluginError('INVALID_ARGUMENT', '不是有效的 HPP 插件（缺少 meta 或工厂函数）');
  }
  return mod;
}

function endpointKey(id) {
  return 'hgep:' + id;
}

export async function instantiate(mod) {
  const meta = mod.meta;
  let current = null;
  try {
    current = JSON.parse(localStorage.getItem(endpointKey(meta.id)) || 'null');
  } catch (e) {}
  let api = await mod.default(createHg(meta, current));
  if (!current && api && api.endpoints && typeof api.endpoints.list === 'function') {
    try {
      const list = await api.endpoints.list({}, { signal: new AbortController().signal });
      const first = Array.isArray(list) ? list.find((e) => e && e.url) : null;
      if (first) {
        current = { id: String(first.id), label: first.label, url: String(first.url).replace(/\/$/, '') };
        localStorage.setItem(endpointKey(meta.id), JSON.stringify(current));
        api = await mod.default(createHg(meta, current));
      }
    } catch (e) {
      console.warn('endpoints.list 失败', e);
    }
  }
  return { meta, api, endpoint: current };
}

/** 调用插件方法，统一错误形状。 */
export async function callPlugin(plugin, cap, method, params, signal) {
  const mod = plugin.api && plugin.api[cap];
  if (!mod || typeof mod[method] !== 'function') throw new PluginError('UNSUPPORTED', '插件未实现 ' + cap + '.' + method);
  const ctx = { signal: signal || new AbortController().signal };
  try {
    return await mod[method](params || {}, ctx);
  } catch (e) {
    if (e instanceof PluginError) throw e;
    if (e && typeof e.code === 'string') throw new PluginError(e.code, e.message);
    throw new PluginError('INTERNAL', (e && e.message) || String(e));
  }
}
