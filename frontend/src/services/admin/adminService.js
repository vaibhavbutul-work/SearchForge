import apiClient from '../api/apiClient.js';

const KEY_STORAGE = 'searchforge.adminKey';
let memoryKey = '';

function storage() {
  try {
    return typeof sessionStorage !== 'undefined' ? sessionStorage : null;
  } catch {
    return null;
  }
}

/**
 * Admin operations (crawler control, index rebuild). Crawler and rebuild endpoints need the admin API key,
 * sent as X-API-KEY. The key is kept only in this browser tab's sessionStorage and cleared when the tab closes.
 */
class AdminService {
  getKey() {
    return storage()?.getItem(KEY_STORAGE) || memoryKey;
  }

  setKey(key) {
    memoryKey = key || '';
    const s = storage();
    if (s) {
      if (key) s.setItem(KEY_STORAGE, key);
      else s.removeItem(KEY_STORAGE);
    }
  }

  authHeaders() {
    const key = this.getKey();
    return key ? { 'X-API-KEY': key } : {};
  }

  getCrawlStatus() {
    return apiClient.get('/api/v1/crawler/status', { headers: this.authHeaders() });
  }

  /** @param {string[]} seedUrls - empty to use the configured default seeds */
  startCrawl(seedUrls = []) {
    const seeds = seedUrls.map((u) => u.trim()).filter(Boolean);
    return apiClient.post('/api/v1/crawler/start', seeds.length ? { seedUrls: seeds } : {}, { headers: this.authHeaders() });
  }

  stopCrawl() {
    return apiClient.post('/api/v1/crawler/stop', null, { headers: this.authHeaders() });
  }

  resetCrawl() {
    return apiClient.post('/api/v1/crawler/reset', null, { headers: this.authHeaders() });
  }

  listDocuments(page = 0, size = 10) {
    return apiClient.get('/api/v1/crawler/documents', {
      params: { page, size, sort: 'crawledAt,desc' },
      headers: this.authHeaders(),
    });
  }

  rebuildIndex() {
    return apiClient.post('/api/v1/index/rebuild', null, { headers: this.authHeaders(), timeoutMs: 120000 });
  }

  getIndexStats() {
    return apiClient.get('/api/v1/index/stats');
  }

  getFeedbackStats() {
    return apiClient.get('/api/v1/feedback/stats');
  }
}

export const adminService = new AdminService();
export default adminService;
