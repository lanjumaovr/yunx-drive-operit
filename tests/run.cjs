// Offline regression checks; never contact a cloud provider or touch a real account.
const assert = require('node:assert/strict');
const fs = require('node:fs');
const S = require('../dist/share.js');
const D = require('../dist/service.js');
const examples = {
  quark: 'pan.quark.cn/s/demo01',
  uc: 'drive.uc.cn/s/demo02',
  xunlei: 'pan.xunlei.com/s/demo03',
  baidu: 'pan.baidu.com/s/1demo04',
  mobile: 'yun.139.com/shareweb/#/w/i/demo05',
  pan123: 'www.123pan.com/s/demo-06',
  pan115: '115.com/s/swdemo07',
  guangya: 'www.guangyapan.com/s/demo08',
  lanzou: 'test.lanzouj.com/demo09',
  ilanzou: 'www.ilanzou.com/s/demo10',
};
const text = Object.values(examples)
  .map((x, i) => `分享：https://${x} 提取码：tt0${i}`)
  .join('\n');
async function tests() {
  const items = S.parse(text);
  assert.deepEqual(
    items.map((x) => x.source),
    Object.keys(examples),
  );
  items.forEach((s, i) => {
    assert.equal(s.code, 'tt0' + i);
    assert(!JSON.stringify(S.describe(s)).includes(s.code));
  });
  assert.equal(S.parse('提取码：xyz9 https://www.123pan.cn/api/srr?sk=aaa-bbb&st=s 结束')[0].code, 'xyz9');
  assert.equal(S.parse('https://115cdn.com/sw12345678-12ab')[0].code, '12ab');
  assert.equal(S.parse('https://pan.baidu.com/s/1Demo?pwd=abcd')[0].code, 'abcd');
  assert.throws(() => S.select({ text }));
  assert.throws(() => S.parse('https://pan.quark.cn.example.org/s/fake'));
  for (const x of [items[0], items[1]]) {
    const send = async (url, ref, b) => {
      if (url.includes('/token?')) return { code: 0, data: { stoken: 'fixture-ticket' } };
      if (url.includes('/detail?')) {
        assert(url.includes('stoken=fixture-ticket'));
        const list = [
          { fid: 'd', dir: true, file_name: 'Folder' },
          { fid: 'f', file_name: 'a.bin', size: 99, share_fid_token: 'fixture-file' },
        ];
        return { data: x.source === 'uc' ? { detail_info: { list } } : { list } };
      }
      assert(url.includes('/file/download?'));
      assert.deepEqual(b.fids, ['f']);
      return { data: [{ fid: 'f', download_url: 'https://files.example.org/a.bin' }] };
    };
    const r = await S.query(x, {}, false, send);
    assert.equal(r.list.items.length, 2);
    assert(!JSON.stringify(r).includes('fixture'));
    await assert.rejects(S.query(x, {}, true, send));
    await assert.rejects(S.query(x, { id: 'd' }, true, send));
    assert.equal((await S.query(x, { id: 'f' }, true, send)).selected.name, 'a.bin');
  }
  assert.equal(S.parse('https://www.123pan.com/s/demo-06.html')[0].key, 'demo-06');
  let firstPage = '';
  await S.query(items[5], {}, false, async (url) => {
    firstPage = url;
    return { data: { Next: '-1', InfoList: [] } };
  });
  assert(firstPage.includes('&next=0&'));
  const p = await S.query(items[5], {}, false, async () => ({
    data: { Next: '25', InfoList: [{ FileId: 123, FileName: 'Test', Type: 1 }] },
  }));
  assert(p.list.items[0].dir && p.list.more && p.list.cursor === '25');
  await assert.rejects(S.query(items[5], {}, true), /open_yunx/);
  await assert.rejects(S.query(items[3], {}), /open_yunx/);
  await assert.rejects(D.download({ url: 'https://drive.uc.cn/s/demo' }), /分享页/);
  await assert.rejects(D.download({ url: 'http://files.example.org/a' }), /HTTPS/);
  assert.throws(() => D.changed(D.defaults(), { threads: 3 }));
  assert.throws(() => D.changed(D.defaults(), { source: 'xunlei', threads: 32 }));
  for (const threads of D.gears) assert.equal(D.changed(D.defaults(), { threads }).profiles.direct, threads);
  const cfg = D.changed(D.defaults(), { threads: 512, tasks: 3 });
  assert.equal(D.workers(cfg, 'direct'), 32);
  const row = D.records('100\t0123456789abcdef\tdone\ta.bin\tdirect\t123\t123\t0\t32\t1\t1\t0\t0\t\t67\n')[0];
  assert.equal(row.reused_bytes, 67);
  assert(row.path.endsWith('/file/a.bin'));
  const doneFields = ['100','0123456789abcdef','done','a.bin','direct','123','123','0','32','1','1','0','0','','67','/storage/emulated/0/Download/a (1).bin'];
  const published = D.records(doneFields.join(String.fromCharCode(9)))[0];
  assert(published.path.endsWith('/Download/a (1).bin'));
  console.log('PASS: 10 providers, extraction, public-list fixtures, file selection, settings, jobs');
  let route, nav, resp;
  global.Icons = { CloudDownload: 'CloudDownload' };
  global.ToolPkg = { registerUiRoute: (r) => (route = r), registerNavigationEntry: (r) => (nav = r) };
  require('../dist/main.js').registerToolPkg();
  assert.equal(route.route, nav.route);
  assert.equal(nav.surface, 'toolbox');
  const store = {},
    refs = {};
  const UI = new Proxy(
    {},
    {
      get:
        (_, type) =>
        (props, children = []) => ({ type, props, children }),
    },
  );
  let pickerOptions,
    picked = { cancelled: true, files: [] };
  let shownAccounts = {}, rechecks = 0;
  const timers = [];
  global.setTimeout = (f) => {
    timers.push(f);
    return timers.length;
  }; // deterministic native refresh
  const ctx = {
    openFilePicker: async (options) => {
      pickerOptions = options;
      return picked;
    },
    UI,
    MaterialTheme: { colorScheme: {} },
    useState: (k, v) => [k in store ? store[k] : v, (x) => (store[k] = x)],
    useRef: (k, v) => (refs[k] ??= { current: v }),
    // 1.1 deliberately omits the Compose WebView controller.
    showToast: () => {},
  };
  const walk = (n) => [n, ...n.children.flatMap(walk)];
  function view(tab) {
    store.tab = tab;
    return walk(route.screen(ctx));
  }
  assert(view(0).some((n) => n.type === 'TextField'));
  assert(view(1).some((n) => n.props.text === '刷新进度'));
  assert(view(2).some((n) => n.props.text === '网页登录'));
  assert(view(3).some((n) => n.props.text === '512'));
  assert(view(3).some((n) => n.props.text === '开源与许可'));
  assert(view(3).some((n) => (n.props.text || '').includes('yunx_drive-v1.3.4-agpl-source.zip')));
  store.source = 'xunlei';
  assert(!view(3).some((n) => n.props.text === '512'));
  const click = async (label) => {
    const node = view(2).find(
      (n) => (n.type === 'Surface' || n.type === 'Button') && walk(n).some((t) => t.props.text === label),
    );
    assert(node, label);
    await node.props.onClick();
  };
  await click('打开夸克');
  assert(view(2).some((n) => n.props.text === '浏览器'));
  assert(view(2).some((n) => n.props.text === '网页登录'));
  assert(store.loginProblem);
  const calls = [];
  global.ToolPkg.readResource = async () => 'demo.dex';
  global.Java = {
    getCurrentActivity: () => ({}),
    getApplicationContext: () => ({}),
    loadDex: () => {},
    type: () => ({
      accounts: () => JSON.stringify(shownAccounts),
      refresh: () => { rechecks++; },
      show: (...args) => {
        calls.push(args);
        return true;
      },
    }),
  };
  for (const [id, [name, site]] of Object.entries(S.drives)) {
    await click('打开' + name);
    assert.equal(calls.at(-1)[1], ['quark', 'uc', 'baidu', 'pan115', 'lanzou'].includes(id) ? 'login' : 'web');
    assert.equal(calls.at(-1)[2], id);
    assert.equal(
      calls.at(-1)[3],
      {
        quark: 'https://pan.quark.cn/?fr=pc&platform=pc',
        pan123: 'https://yun.123pan.cn/',
        mobile: 'https://yun.139.com/m/#/login',
        lanzou: 'https://pc.woozooo.com/mydisk.php',
      }[id] || 'https://' + site + '/',
    );
    assert(!view(2).some((n) => n.type === 'WebView'));
  }
  await click('加密导出 .yunx');
  assert.equal(calls.at(-1)[1], 'official_export');
  const before = calls.length;
  await click('选文件导入');
  assert.deepEqual(pickerOptions, {
    picker: 'document',
    mimeTypes: ['*/*'],
    allowMultiple: false,
    persistPermission: false,
  });
  assert.equal(calls.length, before);
  picked = { cancelled: false, files: [{ uri: 'file:///wrong.yunx' }] };
  await click('选文件导入');
  assert.equal(calls.length, before);
  picked = {
    cancelled: false,
    files: [
      {
        uri: 'content://com.android.externalstorage.documents/document/primary%3ADownload%2Ftest.yunx',
        name: 'test.yunx',
        path: '/tmp/should-not-be-used',
      },
    ],
  };
  await click('选文件导入');
  assert.equal(calls.at(-1)[1], 'import');
  assert.equal(calls.at(-1)[3], picked.files[0].uri);
  assert.deepEqual(calls.slice(-2).map(a => a[1]), ['official_export', 'import']);
  assert(!view(2).some(n => /yxl|旧版本机档案|新建空白档案/.test(n.props.text || '')));
  shownAccounts = {
    quark: { state: 'verified', name: '测试昵称' },
    uc: { state: 'signed_out' },
    baidu: { state: 'unknown', name: '旧昵称' },
    pan115: { state: 'verified' },
    pan123: { state: 'saved_web' },
  };
  await timers.at(-1)();
  let labels = view(2).map((x) => x.props.text);
  assert(labels.includes('已登录 · 测试昵称'));
  assert(labels.includes('重新登录夸克'));
  await click('继续打开115');
  assert.equal(calls.at(-1)[1], 'web');
  assert(labels.includes('已登录（官网未提供昵称）'));
  assert(labels.includes('网页会话已保存 · 登录是否有效请在官网查看'));
  await click('继续打开123 云盘');
  assert.equal(calls.at(-1)[1], 'web');
  await click('重新登录夸克');
  assert.equal(calls.at(-1)[1], 'login');
  assert(labels.includes('未登录或会话已失效'));
  assert(labels.includes('上次登录：旧昵称（待核验）'));
  assert(!labels.includes('已登录 · 旧昵称'));
  shownAccounts = {};
  await click('登录');
  assert.equal(rechecks, 1);
  assert(!view(2).some(n => n.props.text === '刷新账户显示'));
  await click('倍速');
  await click('登录');
  assert.equal(rechecks, 2);
  assert(!view(2).some((n) => n.props.text === '已登录 · 测试昵称'));
  assert(!view(2).some((n) => n.type === 'TextField'));
  global.Java.getCurrentActivity = () => null;
  await click('打开夸克');
  assert(store.loginProblem.includes('前台'));
  await click('收起');
  assert.equal(store.fallback, null);
  console.log(
    'PASS: 10 native-window dispatches, system picker cancel/URI, profile labels, resilient dashboard when bridge/activity missing',
  );
  const metadata = JSON.parse(
    fs.readFileSync(require.resolve('../dist/tools.js'), 'utf8').split('/* METADATA')[1].split('*/')[0],
  );
  const api = require('../dist/tools.js');
  global.complete = (x) => {
    resp = x;
  };
  for (const t of metadata.tools) assert.equal(typeof api[t.name], 'function');
  await api.parse({ text });
  assert.equal(resp.result.length, 10);
  await api.pause({});
  assert.equal(resp.success, false);
  console.log('PASS: UI registration + 4 tab trees (mocks), ' + metadata.tools.length + ' tool exports');
}
tests().catch((e) => {
  console.error(e);
  process.exitCode = 1;
});
