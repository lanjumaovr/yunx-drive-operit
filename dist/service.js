"use strict";
Object.defineProperty(exports, "__esModule", { value: true });
exports.officialPage = exports.verifiedProviders = exports.title = exports.sources = exports.retryOptions = exports.taskOptions = exports.gears = exports.root = void 0;
exports.defaults = defaults;
exports.changed = changed;
exports.settings = settings;
exports.save = save;
exports.handoff = handoff;
exports.trustedWeb = trustedWeb;
exports.asDrive = asDrive;
exports.loginAccounts = loginAccounts;
exports.recheckLoginAccounts = recheckLoginAccounts;
exports.loginWindow = loginWindow;
exports.openBrowser = openBrowser;
exports.workers = workers;
exports.enqueue = enqueue;
exports.download = download;
exports.records = records;
exports.status = status;
exports.pause = pause;
// SPDX-License-Identifier: AGPL-3.0-only
const share_js_1 = require("./share.js");
exports.root = '/sdcard/Download/Operit/dev_package/yunx_drive';
const cfgPath = exports.root + '/settings.json';
exports.gears = [1, 2, 4, 8, 16, 32, 64, 128, 256, 512];
exports.taskOptions = [1, 2, 3, 5, 8], exports.retryOptions = [0, 1, 2, 3, 5, 8, 10];
exports.sources = ['direct', ...Object.keys(share_js_1.drives)];
const title = (s) => (s === 'direct' ? '通用直链' : share_js_1.drives[s][0]);
exports.title = title;
function defaults() {
    const profiles = {};
    for (const s of exports.sources)
        profiles[s] = s === 'xunlei' ? 8 : 32;
    return { profiles, tasks: 3, retry: 3, limit_kib: 0 };
}
function changed(old, a) {
    const c = { ...old, profiles: { ...old.profiles } }, s = (a.source || 'direct');
    if (!exports.sources.includes(s))
        throw new share_js_1.Notice('未知网盘，请先查询设置中的平台代号。');
    if (a.threads != null) {
        if (!exports.gears.includes(Number(a.threads)) || (s === 'xunlei' && Number(a.threads) !== 8))
            throw new share_js_1.Notice('请使用 1 到 512 的 2 次幂档位，迅雷固定 8。');
        c.profiles[s] = Number(a.threads);
    }
    for (const k of ['tasks', 'retry', 'limit_kib'])
        if (a[k] != null)
            c[k] = Number(a[k]);
    if (!exports.taskOptions.includes(c.tasks) ||
        !exports.retryOptions.includes(c.retry) ||
        !Number.isInteger(c.limit_kib) ||
        c.limit_kib < 0 ||
        c.limit_kib > 1048576)
        throw new share_js_1.Notice('请检查任务数、重试次数与限速（0–1048576 KiB/s）。');
    return c;
}
async function settings() {
    if (!(await Tools.Files.exists(cfgPath)).exists)
        return defaults();
    try {
        const a = JSON.parse((await Tools.Files.read(cfgPath)).content);
        let c = changed(defaults(), { tasks: a.tasks, retry: a.retry, limit_kib: a.limit_kib });
        for (const source of exports.sources)
            c = changed(c, { source, threads: a.profiles[source] });
        return c;
    }
    catch {
        throw new share_js_1.Notice('设置文件无效。可在设置页恢复默认档位并保存。');
    }
}
async function save(c) {
    const raw = JSON.stringify(c);
    await Tools.Files.mkdir(exports.root, true);
    await Tools.Files.write(cfgPath, raw, false);
    if ((await Tools.Files.read(cfgPath)).content.trim() !== raw)
        throw new share_js_1.Notice('设置未能写入，请检查目录权限。');
    return c;
}
function handoff(s) {
    try {
        const Intent = Java.type('android.content.Intent'), ctx = Java.getApplicationContext();
        const intent = new Intent('android.intent.action.SEND');
        intent.setPackage('com.yunx.app');
        intent.setType('text/plain');
        intent.putExtra('android.intent.extra.TEXT', s.url + (s.code ? ' 提取码：' + s.code : ''));
        intent.addFlags(268435456);
        ctx.startActivity(intent);
    }
    catch {
        throw new share_js_1.Notice('未能调起云析，请确认已安装 com.yunx.app 且允许 Operit 打开外部应用。');
    }
    return {
        state: 'handed_off',
        source: s.source,
        info: '已请求云析打开分享，请在云析内选文件并确认。云析独立管理登录、下载设置和进度。',
    };
}
// Reuse this version's native resource, preferring it to any older DEX still loaded by Operit.
let loaded;
async function nativeReady() {
    loaded ?? (loaded = (async () => {
        const path = await ToolPkg.readResource('drive_engine', 'yunx-drive-1.3.8.dex', true);
        Java.loadDex(path, { childFirstPrefixes: ['app.operit.yunx.'] });
    })().catch((e) => { loaded = undefined; throw e; }));
    await loaded;
}
async function engine() {
    await nativeReady();
    return Java.type('app.operit.yunx.v1.Engine');
}
// Shared account entry pages; no caller-provided URL is used for login itself.
const entryPages = {
    quark: 'https://pan.quark.cn/?fr=pc&platform=pc',
    pan123: 'https://yun.123pan.cn/',
    mobile: 'https://yun.139.com/m/#/login',
    lanzou: 'https://pc.woozooo.com/mydisk.php',
};
exports.verifiedProviders = new Set(['quark', 'uc', 'baidu', 'pan115', 'lanzou']);
const officialPage = (s) => entryPages[s] || `https://${share_js_1.drives[s][1]}/`;
exports.officialPage = officialPage;
// Both callers use the same provider boundary instead of opening every recognized share in a browser.
const webDomains = {
    quark: ['quark.cn'],
    uc: ['uc.cn'],
    xunlei: ['xunlei.com'],
    baidu: ['baidu.com'],
    mobile: ['139.com', '10086.cn'],
    pan123: ['123pan.com', '123pan.cn', '123865.com', '123684.com', '123912.com'],
    pan115: ['115.com', '115cdn.com', '115rc.com'],
    guangya: ['guangyapan.com'],
    lanzou: ['lanzou.com', 'woozooo.com'],
    ilanzou: ['ilanzou.com'],
};
function trustedWeb(source, url) {
    const host = /^https:\/\/([a-z\d.-]+)(?::443)?(?:\/|$)/i.exec(url)?.[1]?.toLowerCase();
    return !!host && webDomains[source].some((domain) => host === domain || host.endsWith('.' + domain));
}
// Reject unlisted platform IDs before indexing the registry.
function asDrive(source) {
    if (typeof source !== 'string' || !Object.prototype.hasOwnProperty.call(share_js_1.drives, source))
        throw new share_js_1.Notice('请选择受支持的网盘代号；可先调用 accounts。');
    return source;
}
// Whitelist fields and supported platforms, even if a future native version adds more fields.
async function loginAccounts() {
    await nativeReady();
    const raw = Java.type('app.operit.yunx.login.Login').accounts(Java.getApplicationContext());
    const values = JSON.parse(String(raw));
    const result = {};
    for (const source of Object.keys(share_js_1.drives)) {
        const entry = values[source];
        if (!entry || !['verified', 'signed_out', 'unknown', 'saved_web'].includes(entry.state))
            continue;
        const name = typeof entry.name === 'string' && entry.state !== 'signed_out' ? entry.name.slice(0, 80) : '';
        result[source] = name ? { state: entry.state, name } : { state: entry.state };
    }
    return result;
}
// User-visible account actions in both surfaces require Operit in the foreground.
function foreground() {
    let activity;
    try {
        activity = Java.getCurrentActivity();
    }
    catch { }
    if (!activity)
        try {
            activity = Java.getActivity();
        }
        catch { }
    if (!activity)
        throw new share_js_1.Notice('未取得前台窗口，请把 Operit 留在前台后重试。');
    return activity;
}
// Recheck live first-party sessions once; callers may read the refreshed metadata afterwards.
async function recheckLoginAccounts() {
    const activity = foreground();
    await nativeReady();
    if (!Java.type('app.operit.yunx.login.Login').refresh(activity))
        throw new share_js_1.Notice('不能发起核验：请让 Operit 保持前台，并检查系统 WebView 的独立档案支持。');
}
// Only native code controls confirmations, file selection, sign-in and encrypted archive passwords.
async function loginWindow(op, source = 'quark', url = '', resume = '') {
    const activity = foreground();
    const web = op === 'web' || op === 'login';
    const c = web ? await settings().catch(() => defaults()) : defaults();
    let result;
    try {
        await nativeReady();
        result = String(Java.type('app.operit.yunx.login.Login').request(activity, op, source, web ? url || (0, exports.officialPage)(source) : '', `https://${share_js_1.drives[source][1]}/`, c.profiles[source], c.tasks, c.retry, c.limit_kib, resume));
    }
    catch {
        throw new share_js_1.Notice('未能打开云析助手的本机窗口，请重新打开 Operit 后重试。');
    }
    if (result === 'pending')
        return 'window_requested';
    if (result !== 'opened') {
        throw new share_js_1.Notice(result === 'busy' ? '请先关闭上一个云析助手窗口。'
            : result === 'bad_url' ? '此域名未启用独立网页登录，请改用云析客户端。'
                : result === 'unsupported' ? '系统 WebView 不支持独立网页档案，未修改登录。'
                    : result === 'no_activity' ? '未取得前台窗口，请把 Operit 留在前台后重试。'
                        : '未能打开云析助手的本机窗口，请重试。');
    }
    return 'awaiting_user';
}
// Reuse the original provider session. A trusted public share can also be opened in the system browser.
function openBrowser(url) {
    try {
        const intent = new (Java.type('android.content.Intent'))('android.intent.action.VIEW');
        intent.setData(Java.type('android.net.Uri').parse(url));
        intent.addCategory('android.intent.category.BROWSABLE');
        intent.addFlags(268435456);
        Java.getApplicationContext().startActivity(intent);
    }
    catch {
        throw new share_js_1.Notice('未能调用系统浏览器。');
    }
}
const idRx = /^[a-f0-9]{16}$/;
function workers(c, s) {
    return Math.min(c.profiles[s], 64, Math.floor(96 / c.tasks));
}
async function enqueue(url, name, source, resume = '') {
    if (!/^https:\/\/[a-z\d.-]+\.[a-z]{2,63}(?::443)?\//i.test(url) ||
        /[\s\\\x00-\x1f]/.test(url) ||
        url.length > 16384)
        throw new share_js_1.Notice('仅支持公开 HTTPS 文件地址，不支持本地、应用私有链接或网站登录页。');
    if (resume && !idRx.test(resume))
        throw new share_js_1.Notice('续传任务号格式错误。');
    const c = await settings(), e = await engine();
    const ref = source === 'direct' ? '' : `https://${share_js_1.drives[source][1]}/`;
    const job = String(e.start(Java.getApplicationContext(), exports.root, url, name || 'file.bin', source, ref, c.profiles[source], c.tasks, c.retry, c.limit_kib, resume));
    if (!idRx.test(job))
        throw new share_js_1.Notice(job === '!BUSY'
            ? '任务正在运行。'
            : job === '!RESUME'
                ? '断点记录不匹配或已失效；旧版未完成的任务请重新下载。'
                : '无法创建下载任务，请检查文件地址和目录权限。');
    return {
        job,
        state: 'submitted',
        source,
        threads: c.profiles[source],
        worker_cap: workers(c, source),
        info: '已提交，非下载完成。请使用 status 查询。',
    };
}
async function download(a) {
    if (!a.url && !a.text)
        throw new share_js_1.Notice('请提供分享文本 text 或 HTTPS 文件直链 url。');
    if (a.url && a.text)
        throw new share_js_1.Notice('只提交分享文本或 HTTPS 直链其中一种。');
    if (a.url) {
        if (typeof a.url !== 'string')
            throw new share_js_1.Notice('请填写一条 HTTPS 文件直链。');
        let name = 'file.bin';
        try {
            name = decodeURIComponent(a.url.split(/[?#]/)[0].split('/').pop() || name);
        }
        catch { }
        let share = false;
        try {
            share = !!(0, share_js_1.parse)(a.url).length;
        }
        catch { }
        if (share)
            throw new share_js_1.Notice('这是分享页，请用 text 提交分享文本，或调用 list_files。');
        return enqueue(a.url, String(a.name || name), 'direct', a.resume);
    }
    const s = (0, share_js_1.select)(a), { selected, url } = await (0, share_js_1.query)(s, a, true);
    if (!selected || !url)
        throw new share_js_1.Notice('未获取到公开文件，请转到云析。');
    return enqueue(url, selected.name, s.source, a.resume);
}
const errors = {
    HTTP_412: '文件版本已变，请重新下载。',
    HTTP_416: '源站不再接受该分片，请重新下载。',
    RESUME: '断点记录不匹配，请新建任务。',
    EMPTY: '不能下载空文件。',
    NOT_FILE: '返回了网页或登录提示，请转到云析。',
    CHANGED: '源文件版本或实际下载地址已变，请重新下载。',
    HTTPS: '只允许公开 HTTPS。',
    RANGE: '分片范围或长度与原文件不符，已停止，请重新下载。',
    ENCODING: '源站返回不支持的内容编码，已停止。',
    SPACE: '空间不足，下载时需同时容纳临时文件和成品。',
    CLEANUP: '临时文件未能清理，请稍后刷新重试。',
    SIZE: '文件长度异常。',
    TIMEOUT: '连接超时。',
    IO: '网络或磁盘读写失败。',
    SAVE: '未能写入系统下载目录。请检查可用空间；支持断点的任务可以用原链接重试。',
    HTTP_403: '服务拒绝访问，请在官网或云析登录下载。',
    HTTP_429: '请求过多，请调低档位并稍后重试。',
};
function records(raw) {
    return raw
        .split('\n')
        .filter(Boolean)
        .map((line) => {
        const [time, job, state, name, source, bytes, total, bps, threads, parts, workers, active, resume, error, reused, output,] = line.split('\t');
        return {
            job,
            state,
            name,
            source,
            bytes: +bytes,
            total: +total,
            bps: state === 'running' ? +bps : 0,
            threads: +threads,
            parts: +parts,
            workers: +workers,
            active: state === 'running' ? +active : 0,
            reused_bytes: Number(reused) || 0,
            resumable: resume === '1',
            updated: +time,
            error: errors[error] || error || undefined,
            path: state === 'done' ? output || `${exports.root}/downloads/${job}/file/${name}` : undefined,
        };
    });
}
async function status(id = '') {
    if (id && !idRx.test(id))
        throw new share_js_1.Notice('任务号格式错误。');
    const jobs = records(String((await engine()).status(exports.root, id)));
    if (id && !jobs.length)
        throw new share_js_1.Notice('未找到该任务。');
    return jobs;
}
async function pause(id) {
    if (!idRx.test(id))
        throw new share_js_1.Notice('请输入正确的任务号。');
    const state = String((await engine()).pause(exports.root, id));
    if (state !== 'requested')
        throw new share_js_1.Notice('未找到正在运行的任务。');
    return { job: id, state: 'pause_requested' };
}
