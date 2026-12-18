import test from 'node:test';
import assert from 'node:assert/strict';
import { adminService } from '../src/services/admin/adminService.js';
import apiClient from '../src/services/api/apiClient.js';

test('AdminService - sends the admin key only to admin calls and cleans seed URLs', async () => {
  const calls = [];
  apiClient.get = async (url, config = {}) => { calls.push({ method: 'GET', url, config }); return {}; };
  apiClient.post = async (url, body, config = {}) => { calls.push({ method: 'POST', url, body, config }); return {}; };

  adminService.setKey('test-key');
  await adminService.getCrawlStatus();
  await adminService.startCrawl([' https://a.example/ ', '', 'https://b.example/']);
  await adminService.startCrawl([]);
  await adminService.getIndexStats();

  assert.equal(calls[0].config.headers['X-API-KEY'], 'test-key');
  assert.deepEqual(calls[1].body, { seedUrls: ['https://a.example/', 'https://b.example/'] });
  assert.deepEqual(calls[2].body, {}, 'no seeds means server defaults');
  assert.equal(calls[3].config.headers, undefined, 'public stats call carries no key');

  adminService.setKey('');
  assert.equal(adminService.getKey(), '');
  await adminService.getCrawlStatus();
  assert.deepEqual(calls[4].config.headers, {});
});
