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
  let route, resp;
  const navigation = [];
  global.Icons = { CloudDownload: 'CloudDownload' };
  global.ToolPkg = { registerUiRoute: (r) => (route = r), registerNavigationEntry: (r) => navigation.push(r) };
  require('../dist/main.js').registerToolPkg();
  assert.equal(route.route, 'toolpkg:yunx_drive:ui:dashboard');
  // Both host surfaces must open the existing dashboard, without a separate action.
  assert.deepEqual(navigation.map(({ id, surface, route, action }) => ({ id, surface, route, action })), [
    { id: 'yunx_drive_toolbox', surface: 'toolbox', route: route.route, action: undefined },
    { id: 'yunx_drive_sidebar', surface: 'main_sidebar_plugins', route: route.route, action: undefined },
  ]);
  assert.deepEqual(navigation[1].title, { zh: '云析助手', en: 'YunX Drive' });
  assert.equal(navigation[1].icon, Icons.CloudDownload);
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
  let shownAccounts = {}, rechecks = 0, launchState = 'opened', refreshAccepted = true;
  const timers = [], calls = [], intents = [], dexLoads = [], resources = [], starts = [], pauses = [], requests = [];
  const jobId = '0123456789abcdef';
  const activity = {}, app = { startActivity: (intent) => intents.push(intent) };
  const settingsPath = `${D.root}/settings.json`;
  let savedSettings;
  global.Tools = {
    Files: {
      exists: async (path) => { assert.equal(path, settingsPath); return { exists: savedSettings != null }; },
      mkdir: async (path, parents) => { assert.equal(path, D.root); assert.equal(parents, true); },
      write: async (path, content, append) => {
        assert.equal(path, settingsPath); assert.equal(append, false); savedSettings = content;
      },
      read: async (path) => { assert.equal(path, settingsPath); return { content: savedSettings }; },
    },
    Net: { http: async (request) => {
      const { url, method } = request;
      requests.push(url);
      const data = (() => {
        if (url.startsWith('https://yun.123pan.cn/b/api/share/get?')) {
          assert.equal(method, 'GET');
          return { Next: '45', InfoList: [{ FileId: 123, FileName: 'Fixture', Type: 1 }] };
        }
        assert(url.startsWith('https://drive-pc.quark.cn/1/clouddrive/'));
        if (url.includes('/token?')) {
          assert.equal(method, 'POST');
          return { stoken: 'fixture-share-ticket' };
        }
        if (url.includes('/detail?')) {
          assert.equal(method, 'GET');
          assert(url.includes('pdir_fid=folder&_page=2'));
          return { list: [{ fid: 'entry', file_name: 'a.bin', size: 123, share_fid_token: 'fixture-file-ticket' }] };
        }
        assert(url.includes('/file/download?'));
        assert.equal(method, 'POST');
        return [{ fid: 'entry', download_url: 'https://files.example.org/a.bin' }];
      })();
      return { statusCode: 200, content: JSON.stringify({ data }) };
    } },
  };
  class MockIntent {
    constructor(action) { this.action = action; this.extras = {}; this.categories = []; }
    setPackage(pkg) { this.pkg = pkg; }
    setType(type) { this.mimeType = type; }
    putExtra(key, value) { this.extras[key] = value; }
    setData(url) { this.data = url; }
    addCategory(category) { this.categories.push(category); }
    addFlags(flags) { this.flags = flags; }
  }
  global.setTimeout = (f) => {
    timers.push(f);
    return timers.length;
  }; // deterministic native refresh
  const ctx = {
    UI,
    Modifier: { fillMaxHeight: (fraction) => ({ fraction }) },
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
  // Three-dot details must not crowd their card or launch a website by themselves.
  const names = { quark: '夸克网盘', uc: 'UC 网盘', xunlei: '迅雷网盘', baidu: '百度网盘', mobile: '139 网盘',
    pan123: '123 云盘', pan115: '115 网盘', guangya: '光鸭网盘', lanzou: '蓝奏云', ilanzou: '蓝奏优享' };
  const details = () => view(2).find((n) => n.type === 'Dialog');
  const textIn = (node) => walk(node).map((n) => n.props.text).filter(Boolean);
  const menu = (id, state, name) => {
    const label = names[id];
    const card = view(2).find((n) => n.type === 'Card' && textIn(n).includes(label));
    assert(card, label);
    const [accountRow] = card.children;
    assert.equal(accountRow.type, 'Row');
    const [badge, labels, action] = accountRow.children;
    assert.equal(badge.type, 'Box');
    assert.equal(labels.type, 'Column');
    assert.equal(labels.props.weight, 1);
    assert.equal(labels.children[0].props.text, label);
    assert(textIn(labels).some((text) => text.includes(state)), state);
    if (name) assert(textIn(labels).includes(name));
    assert.equal(action.type, 'IconButton');
    assert.equal(action.children[0].props.name, 'MoreVert');
    assert.equal(action.children[0].props.contentDescription, `${label}账号详情`);
    assert(!walk(card).some((n) => n.type === 'Button'), 'inline action squeezed the account label');
    return action;
  };
  const openDetails = async (id) => {
    const label = names[id];
    const action = view(2).find((n) => n.type === 'IconButton' && n.children[0].props.contentDescription === `${label}账号详情`);
    assert(action, `missing three-dot menu for ${label}`);
    await action.props.onClick();
    const sheet = details();
    assert(sheet, label);
    assert.equal(sheet.props.fillMaxSize, true);
    assert.equal(sheet.props.properties.usePlatformDefaultWidth, false);
    assert.equal(sheet.props.properties.dismissOnBackPress, true);
    const panel = walk(sheet).find((n) => n.type === 'LazyColumn');
    assert(panel && panel.props.fillMaxWidth && panel.props.modifier.fraction < 1);
    assert(textIn(sheet).some((text) => text.includes(label)));
    assert(textIn(sheet).includes('登录信息'));
    return sheet;
  };
  assert(view(2).some((n) => n.props.text === '网盘账号'));
  assert(!details());
  menu('ilanzou', '仅网页会话');
  let sheet = await openDetails('ilanzou');
  assert(textIn(sheet).includes('打开官网'));
  // Match the host Dialog's default: dispatch the action, then dismiss the route unless opted out.
  let routeDismissed = false;
  await sheet.props.onDismissRequest();
  if (sheet.props.closeOnDismissRequest ?? true) routeDismissed = true;
  assert.equal(routeDismissed, false, 'back must dismiss account details without closing the ToolPkg route');
  assert(!details());
  sheet = await openDetails('ilanzou');
  await walk(sheet).find((n) => n.props.key === 'account-detail-outside').props.onClick();
  assert(!details());
  assert(view(3).some((n) => n.props.text === '512'));
  assert(view(3).some((n) => n.props.text === '开源与许可'));
  const manifest = require('../manifest.json');
  assert(view(3).some((n) => (n.props.text || '').includes(`yunx_drive-v${manifest.version}-agpl-source.zip`)));
  store.source = 'xunlei';
  assert(!view(3).some((n) => n.props.text === '512'));
  const click = async (label) => {
    const node = view(2).find(
      (n) => typeof n.props.onClick === 'function' && ['Surface', 'Button', 'OutlinedButton'].includes(n.type) && textIn(n).includes(label),
    );
    assert(node, label);
    await node.props.onClick();
  };
  await openDetails('quark');
  await click('去登录');
  assert(!details());
  assert(view(2).some((n) => n.props.text === '浏览器'));
  assert(view(2).some((n) => n.props.text === '网盘账号'));
  assert(store.loginProblem);
  global.ToolPkg.readResource = async (...args) => { resources.push(args); return 'fixture.dex'; };
  const login = {
    accounts: (ctx) => { assert.equal(ctx, app); return JSON.stringify(shownAccounts); },
    refresh: (ctx) => { assert.equal(ctx, activity); rechecks++; return refreshAccepted; },
    request: (...args) => { calls.push(args); assert.equal(args[0], activity); return launchState; },
  };
  const engine = {
    start: (...args) => { starts.push(args); return jobId; },
    status: (root, id) => { assert.equal(root, D.root); assert(['', jobId].includes(id)); return doneFields.join('\t'); },
    pause: (root, id) => { assert.equal(root, D.root); pauses.push(id); return 'requested'; },
  };
  global.Java = {
    getCurrentActivity: () => activity,
    getApplicationContext: () => app,
    loadDex: (...args) => dexLoads.push(args),
    type: (name) => {
      if (name === 'app.operit.yunx.login.Login') return login;
      if (name === 'app.operit.yunx.v1.Engine') return engine;
      if (name === 'android.content.Intent') return MockIntent;
      if (name === 'android.net.Uri') return { parse: (value) => value };
      assert.fail(`Unexpected native class: ${name}`);
    },
  };
  for (const [id, [, site]] of Object.entries(S.drives)) {
    const verified = ['quark', 'uc', 'baidu', 'pan115', 'lanzou'].includes(id);
    menu(id, verified ? '未登录' : '仅网页会话');
    const n = calls.length;
    await openDetails(id);
    assert.equal(calls.length, n, 'opening account details should not launch a website');
    await click(verified ? '去登录' : '打开官网');
    assert(!details());
    assert.equal(calls.at(-1)[1], verified ? 'login' : 'web');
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
  await click('选文件导入');
  assert.deepEqual(calls.slice(-2).map((a) => a[1]), ['official_export', 'import_pick']);
  assert(calls.slice(-2).every((a) => a.length === 10 && a[3] === '' && a[9] === ''));
  global.Java.getCurrentActivity = () => null;
  const beforeReturn = timers.length;
  await timers.at(-1)();
  assert.equal(timers.length, beforeReturn + 1, 'picker pause must not stop observation');
  global.Java.getCurrentActivity = () => activity;
  assert(!view(2).some(n => /yxl|旧版本机档案|新建空白档案/.test(n.props.text || '')));
  shownAccounts = {
    quark: { state: 'verified', name: '测试昵称', privateFixture: 'NOT_A_DISPLAY_FIELD' },
    uc: { state: 'signed_out' },
    baidu: { state: 'unknown', name: '旧昵称' },
    pan115: { state: 'verified' },
    pan123: { state: 'saved_web' },
  };
  await timers.at(-1)();
  menu('quark', '已登录', '测试昵称');
  const clearButton = view(2).find((n) => n.props.key === 'account-clear-all');
  assert.equal(clearButton.props.text, '清理全部登录状态');
  const beforeClear = calls.length;
  await clearButton.props.onClick();
  assert.equal(calls.length, beforeClear + 1);
  assert.deepEqual(calls.at(-1).slice(1, 4), ['clear_all', 'quark', '']);
  await timers.at(-1)();
  menu('quark', '已登录', '测试昵称'); // Opening or canceling the dialog leaves accounts unchanged.
  menu('uc', '会话已失效');
  menu('baidu', '待核验', '旧昵称');
  menu('pan123', '网页会话已保存');
  let labels = textIn(await openDetails('quark'));
  assert(labels.includes('测试昵称'));
  assert(labels.includes('继续打开') && labels.includes('重新登录'));
  assert(!labels.some((text) => /NOT_A_DISPLAY_FIELD|Cookie|复制|主账号/.test(text)), 'account details leaked or invented a feature');
  await walk(details()).find((n) => n.props.key === 'account-detail-close').props.onClick();
  assert(!details());
  assert(textIn(await openDetails('pan115')).some((text) => text.includes('官网未提供昵称')));
  await click('继续打开');
  assert.equal(calls.at(-1)[1], 'web');
  assert.equal(calls.at(-1)[2], 'pan115');
  labels = textIn(await openDetails('pan123'));
  assert(labels.some((text) => text.includes('登录是否有效')) && !labels.includes('重新登录'));
  await click('继续打开');
  assert.equal(calls.at(-1)[1], 'web');
  assert.equal(calls.at(-1)[2], 'pan123');
  await openDetails('quark');
  await click('重新登录');
  assert.equal(calls.at(-1)[1], 'login');
  assert.equal(calls.at(-1)[2], 'quark');
  labels = textIn(await openDetails('uc'));
  assert(labels.includes('去登录') && !labels.includes('继续打开'));
  await details().props.onDismissRequest();
  shownAccounts = {};
  await click('账号');
  assert.equal(rechecks, 1);
  assert(!view(2).some(n => n.props.text === '刷新账户显示'));
  await click('倍速');
  await click('账号');
  assert.equal(rechecks, 2);
  assert(!view(2).some((n) => n.props.text === '测试昵称'));
  assert(!view(2).some((n) => n.type === 'TextField'));
  global.Java.getCurrentActivity = () => null;
  await openDetails('quark');
  await click('去登录');
  assert(store.loginProblem.includes('前台'));
  await click('收起');
  assert.equal(store.fallback, null);
  console.log(
    'PASS: 10 account menus, scoped account details and dismissal, website actions, system picker, resilient dashboard',
  );
  const metadata = JSON.parse(
    fs.readFileSync(require.resolve('../dist/tools.js'), 'utf8').split('/* METADATA')[1].split('*/')[0],
  );
  const api = require('../dist/tools.js');
  global.complete = (x) => {
    resp = x;
  };
  const expected = ['parse', 'list_files', 'download', 'status', 'pause', 'open_yunx', 'settings', 'configure',
    'accounts', 'refresh_accounts', 'open_web', 'import_backup', 'export_backup', 'clear_logins', 'reset_settings'];
  assert.deepEqual(metadata.tools.map((t) => t.name).sort(), expected.slice().sort());
  assert.deepEqual(Object.keys(api).sort(), expected.slice().sort());
  assert(metadata.tools.find((t) => t.name === 'download').parameters.some((p) => p.name === 'cursor'));
  for (const t of metadata.tools) assert(t.parameters.every((p) => !/cookie|password|credential|token/i.test(p.name)));
  const invoked = new Set();
  async function invoke(name, args, error) {
    resp = undefined;
    await api[name](args);
    assert(resp, name);
    assert.equal(resp.success, !error, `${name}: ${resp.message || ''}`);
    if (error) { assert.match(resp.message, error); return; }
    invoked.add(name);
    return resp.result;
  }
  const quark = `https://${examples.quark}`, pan123 = `https://${examples.pan123}`;
  assert.equal((await invoke('parse', { text })).length, 10);
  const listed = await invoke('list_files', { text: pan123, parent: '123', page: 2, cursor: '25' });
  assert.deepEqual(listed, { parent: '123', page: 2, cursor: '45', more: true,
    items: [{ id: '123', name: 'Fixture', bytes: 0, dir: true }] });
  assert(requests.at(-1).includes('&next=25&') && requests.at(-1).endsWith('&ParentFileId=123&Page=2'));
  const queued = await invoke('download', { url: 'https://files.example.org/a.bin', name: 'a.bin', resume: jobId });
  assert.equal(queued.state, 'submitted');
  assert.equal(queued.job, jobId);
  assert.deepEqual(starts.at(-1).slice(0, 6), [app, D.root, 'https://files.example.org/a.bin', 'a.bin', 'direct', '']);
  assert.equal(starts.at(-1)[10], jobId);
  assert.equal((await invoke('download', { text: quark, id: 'entry', parent: 'folder', page: 2 })).source, 'quark');
  assert.equal(starts.at(-1)[4], 'quark');
  assert.equal((await invoke('status', { job: jobId }))[0].path, '/storage/emulated/0/Download/a (1).bin');
  assert.deepEqual(await invoke('pause', { job: jobId }), { state: 'pause_requested', job: jobId });
  assert.deepEqual(pauses, [jobId]);
  await invoke('pause', {}, /任务号/);
  assert.equal((await invoke('open_yunx', { text: quark, code: 'demo' })).state, 'handed_off');
  assert.equal(intents.at(-1).action, 'android.intent.action.SEND');
  assert.equal(intents.at(-1).pkg, 'com.yunx.app');
  assert.equal(intents.at(-1).extras['android.intent.extra.TEXT'], `${quark} 提取码：demo`);
  assert.equal((await invoke('settings')).profiles.quark, 32);
  await invoke('configure', { source: 'quark', threads: 128, tasks: 2, retry: 1, limit_kib: 512 });
  const configured = await invoke('settings');
  assert.equal(configured.profiles.quark, 128);
  assert.equal(configured.worker_caps.quark, 48);
  assert.equal(configured.limit_kib, 512);
  assert.deepEqual(await invoke('reset_settings'), D.defaults());
  assert.deepEqual(JSON.parse(savedSettings), D.defaults());
  shownAccounts = {
    quark: { state: 'verified', name: '合成昵称', privateFixture: 'NOT_A_DISPLAY_FIELD' },
    baidu: { state: 'signed_out', name: 'NOT_A_DISPLAY_FIELD' },
    pan123: { state: 'saved_web' },
    unsupported: { state: 'verified', name: 'NOT_A_DISPLAY_FIELD' },
  };
  const summaries = await invoke('accounts');
  assert.equal(summaries.length, 10);
  assert(!JSON.stringify(summaries).includes('NOT_A_DISPLAY_FIELD'));
  assert.equal(summaries.find((a) => a.source === 'uc').state, 'no_local_session');
  assert.deepEqual(await invoke('accounts', { source: 'quark' }), [
    { source: 'quark', platform: D.title('quark'), identity_check: true, state: 'verified', name: '合成昵称' },
  ]);
  await invoke('accounts', { source: '__proto__' }, /网盘代号/);
  await invoke('refresh_accounts', {}, /前台/);
  global.Java.getCurrentActivity = () => activity;
  const beforeRefresh = rechecks;
  assert.equal((await invoke('refresh_accounts')).state, 'refresh_requested');
  assert.equal(rechecks, beforeRefresh + 1);
  refreshAccepted = false;
  await invoke('refresh_accounts', {}, /不能发起核验/);
  refreshAccepted = true;
  assert.equal((await invoke('open_web', { source: 'quark', mode: 'login' })).state, 'awaiting_user');
  assert.deepEqual(calls.at(-1).slice(1, 5), ['login', 'quark', 'https://pan.quark.cn/?fr=pc&platform=pc', 'https://pan.quark.cn/']);
  assert.equal((await invoke('open_web', { text: quark })).state, 'awaiting_user');
  assert.deepEqual(calls.at(-1).slice(1, 4), ['web', 'quark', quark]);
  assert.equal((await invoke('open_web', { source: 'uc', mode: 'browser' })).state, 'browser_requested');
  assert.equal(intents.at(-1).action, 'android.intent.action.VIEW');
  assert.equal(intents.at(-1).data, `https://${S.drives.uc[1]}/`);
  for (const [args, error] of [
    [{ text: quark, mode: 'login' }, /网盘代号/],
    [{ text: quark, source: 'uc' }, /只能填一个/],
    [{ source: 'quark', mode: 'invalid' }, /mode/],
    [{ source: 'constructor' }, /网盘代号/],
    [{ text: `https://${examples.lanzou}`, mode: 'browser' }, /官网列表/],
  ]) await invoke('open_web', args, error);
  for (const [name, op] of [['import_backup', 'import_pick'], ['export_backup', 'official_export'], ['clear_logins', 'clear_all']]) {
    assert.equal((await invoke(name)).state, 'awaiting_user');
    assert.deepEqual(calls.at(-1).slice(1), [op, 'quark', '', 'https://pan.quark.cn/', 32, 3, 3, 0, '']);
  }
  assert.deepEqual(await invoke('accounts'), summaries);
  launchState = 'pending';
  assert.equal((await invoke('clear_logins')).state, 'window_requested');
  for (const [state, error] of [['busy', /上一个/], ['unsupported', /档案/], ['no_activity', /前台/], ['error', /未能打开/]]) {
    launchState = state;
    await invoke('clear_logins', {}, error);
  }
  assert.deepEqual(resources, [['drive_engine', `yunx-drive-${manifest.version}.dex`, true]]);
  assert.deepEqual(dexLoads, [['fixture.dex', { childFirstPrefixes: ['app.operit.yunx.'] }]]);
  assert.deepEqual([...invoked].sort(), expected.slice().sort());
  assert.deepEqual([...fs.readFileSync(require.resolve('../README.md'), 'utf8').matchAll(/^\| (\w+) \|/gm)]
    .map((row) => row[1]).sort(), expected.slice().sort());
  console.log(`PASS: all ${invoked.size} AI tool handlers, truthful native launch outcomes, no credential fields`);
}
tests().catch((e) => {
  console.error(e);
  process.exitCode = 1;
});