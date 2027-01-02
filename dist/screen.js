"use strict";
Object.defineProperty(exports, "__esModule", { value: true });
exports.default = screen;
// SPDX-License-Identifier: AGPL-3.0-only
const share_js_1 = require("./share.js");
const service_js_1 = require("./service.js");
function size(n) {
    if (n < 0)
        return '未知';
    const k = Math.max(0, Math.min(3, Math.floor(Math.log2(n || 1) / 10)));
    return (n / 1024 ** k).toFixed(k ? 1 : 0) + ' ' + ['B', 'KiB', 'MiB', 'GiB'][k];
}
const states = {
    queued: '等待中',
    running: '下载中',
    interrupted: '进程中断',
    failed: '未完成',
    paused: '已暂停',
    done: '已完成',
};
const origin = (url) => /^https:\/\/([a-z\d.-]+)(?::443)?(?:\/|$)/i.exec(url)?.[1]?.toLowerCase() || '';
// v1.3.6: presentation labels and neutral badges do not change any provider IDs.
const accountBadges = {
    quark: ['夸克网盘', '夸', '#4F3BC5'],
    uc: ['UC 网盘', 'UC', '#A64D0D'],
    xunlei: ['迅雷网盘', '雷', '#215DA8'],
    baidu: ['百度网盘', '百', '#195FAF'],
    mobile: ['139 网盘', '139', '#187E86'],
    pan123: ['123 云盘', '123', '#6A43A9'],
    pan115: ['115 网盘', '115', '#2757A7'],
    guangya: ['光鸭网盘', '鸭', '#826319'],
    lanzou: ['蓝奏云', '蓝', '#1F7297'],
    ilanzou: ['蓝奏优享', '优', '#6B4A9A'],
};
function screen(ctx) {
    const { UI, Modifier, MaterialTheme: { colorScheme: C }, } = ctx;
    const [tab, tabTo] = ctx.useState('tab', 0), [busy, loading] = ctx.useState('busy', false);
    const [text, edit] = ctx.useState('input', ''), [code, pwd] = ctx.useState('code', '');
    const [matches, setMatches] = ctx.useState('links', []), [selected, choose] = ctx.useState('share', null);
    const [list, show] = ctx.useState('list', null), [cursor, setCursor] = ctx.useState('cursor', '');
    const [jobs, setJobs] = ctx.useState('jobs', []), [resume, setResume] = ctx.useState('resume', '');
    const [cfg, change] = ctx.useState('cfg', (0, service_js_1.defaults)()), [limit, setLimit] = ctx.useState('limit', '0');
    const [source, platform] = ctx.useState('source', 'direct');
    // 2026-12-31: keep the regular Compose tree alive if a window cannot be opened.
    const [fallback, setFallback] = ctx.useState('fallback', null);
    const [problem, setProblem] = ctx.useState('loginProblem', '');
    const [accounts, setAccounts] = ctx.useState('accountLabels', {});
    const [accountDetails, setAccountDetails] = ctx.useState('accountDetails', null);
    const accountRead = ctx.useRef('accountRead', 0);
    const loginWatch = ctx.useRef('loginWatch', { stamp: 0, value: '' });
    // Only show verified status or the actual local web-session state, never credentials.
    function accountStatus(id) {
        const state = accounts[id]?.state;
        if (state === 'verified')
            return '已登录';
        if (state === 'signed_out')
            return '未登录或会话已失效';
        if (state === 'saved_web')
            return '网页会话已保存';
        return service_js_1.verifiedProviders.has(id) ? state ? '待核验' : '未登录' : '仅网页会话 · 未保存';
    }
    // Explain provider capabilities without claiming quota or a real authenticated download.
    function accountInfo(id) {
        const a = accounts[id];
        if (a?.state === 'verified')
            return a.name ? '该账号已在插件内通过官网核验。' : '已登录（官网未提供昵称）。';
        if (a?.state === 'saved_web')
            return '网页会话已保存在本插件，登录是否有效请在官网查看。';
        if (!service_js_1.verifiedProviders.has(id))
            return '此平台只保留官网网页会话，不参与 .yunx 恢复。';
        return a?.state === 'signed_out' ? '请重新登录官网以更新本机账号。' : '打开官网登录后会自动核验并保存。';
    }
    async function refreshAccounts() {
        const gen = ++accountRead.current;
        try {
            const values = await (0, service_js_1.loginAccounts)();
            if (accountRead.current === gen) {
                const value = JSON.stringify(values);
                if (loginWatch.current.value !== value) {
                    loginWatch.current.value = value;
                    setAccounts(values);
                }
            }
        }
        catch {
            // A transient bridge error is not proof that the user was signed out.
            if (accountRead.current === gen)
                loginWatch.current.value = '';
        }
    }
    // Native dialogs do not change the Compose tab. Refresh briefly while the user is working there.
    function followAccountChanges(duration = 14 * 60 * 1000) {
        const stamp = ++loginWatch.current.stamp;
        const until = Date.now() + duration;
        const tick = async () => {
            if (loginWatch.current.stamp !== stamp || Date.now() > until)
                return;
            // The Android document picker temporarily pauses Operit. Resume polling when it returns.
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
            if (activity)
                await refreshAccounts();
            if (loginWatch.current.stamp === stamp)
                setTimeout(tick, activity ? 800 : 2000);
        };
        setTimeout(tick, 800);
    }
    // On entry, request exactly one live pass and observe the native result briefly.
    async function enterLoginSettings() {
        try {
            await (0, service_js_1.recheckLoginAccounts)();
        }
        catch { }
        await refreshAccounts();
        followAccountChanges(15 * 1000);
    }
    // Both AI and dashboard use the same native confirmation, picker, and password UI.
    async function accountWindow(action) {
        await (0, service_js_1.loginWindow)(action);
        if (action !== 'official_export')
            followAccountChanges(action === 'clear_all' ? 3 * 60 * 1000 : undefined);
    }
    const initialized = ctx.useRef('init', false);
    const small = (text) => UI.Text({ text, color: C.onSurfaceVariant, fontSize: 13 });
    const strong = (text) => UI.Text({ text, color: C.onSurface, fontSize: 17, fontWeight: 'bold' });
    const row = (children) => UI.Row({ fillMaxWidth: true, spacing: 6, verticalAlignment: 'center' }, children);
    const card = (...items) => UI.Card({ fillMaxWidth: true, containerColor: C.surfaceContainerLow }, [
        UI.Column({ fillMaxWidth: true, padding: 15, spacing: 10 }, items),
    ]);
    function run(fn) {
        return async () => {
            if (busy)
                return;
            loading(true);
            try {
                await fn();
            }
            catch (e) {
                ctx.showToast((0, share_js_1.message)(e));
            }
            finally {
                loading(false);
            }
        };
    }
    const button = (text, fn, weight) => UI.Button({ text, enabled: !busy, weight, onClick: run(fn) });
    const chip = (t, active, fn) => UI.Surface({
        weight: 1,
        shape: { cornerRadius: 14 },
        containerColor: active ? C.primary : C.surfaceVariant,
        onClick: run(fn),
    }, [
        UI.Column({ fillMaxWidth: true, paddingVertical: 12, horizontalAlignment: 'center' }, [
            UI.Text({
                text: t,
                fontSize: 13,
                fontWeight: active ? 'bold' : 'normal',
                color: active ? C.onPrimary : C.onSurfaceVariant,
            }),
        ]),
    ]);
    function grid(a, n, label, active, fn) {
        const nodes = [];
        for (let i = 0; i < a.length; i += n)
            nodes.push(row(a.slice(i, i + n).map((v) => chip(label(v), v === active, () => fn(v)))));
        return nodes;
    }
    async function refresh() {
        setJobs(await (0, service_js_1.status)());
    }
    async function started(x) {
        setResume('');
        ctx.showToast('任务已提交 · ' + x.job);
        tabTo(1);
        await refresh();
    }
    async function browse(s, parent = '0', page = 1, current = '') {
        const answer = await (0, share_js_1.query)(s, { parent, page, cursor: current });
        choose(s);
        show(answer.list);
        setCursor(current);
    }
    function reset() {
        setMatches([]);
        choose(null);
        show(null);
    }
    // Keep the initial URL only. Never pass redirect URLs or website data to another app.
    function browser(w) {
        if (!(0, service_js_1.trustedWeb)(w.s, w.url))
            throw new share_js_1.Notice('该域名不在网盘官网列表。');
        (0, service_js_1.openBrowser)(w.url);
    }
    async function openWeb(s, url = (0, service_js_1.officialPage)(s), useSaved = false) {
        if (!(0, service_js_1.trustedWeb)(s, url))
            throw new share_js_1.Notice('此分享域名未启用网页登录。请改用云析客户端。');
        const entry = { s, url, useSaved };
        setFallback(entry);
        setProblem('');
        try {
            // Sites without verifier reopen the saved website profile rather than starting from scratch.
            await (0, service_js_1.loginWindow)(tab === 2 && service_js_1.verifiedProviders.has(s) && !useSaved ? 'login' : 'web', s, url, resume);
            setFallback(null);
            if (tab === 2)
                followAccountChanges();
        }
        catch (e) {
            setProblem((0, share_js_1.message)(e));
            ctx.showToast((0, share_js_1.message)(e));
        }
    }
    // Use locally drawn badges rather than bundling the original app's assets.
    function accountBadge(id, nickname) {
        const [, mark, tint] = accountBadges[id];
        const letter = nickname ? Array.from(nickname)[0] || mark : mark;
        const size = nickname ? 52 : 44;
        return UI.Box({ width: size, height: size, contentAlignment: 'center', backgroundColor: tint, backgroundShape: { cornerRadius: size / 2 } }, [
            UI.Text({ text: letter, color: '#FFFFFF', fontSize: letter.length > 2 ? 12 : 16, fontWeight: 'bold', maxLines: 1 }),
        ]);
    }
    // One fixed-width menu leaves the rest of the card to title and status.
    function accountCard(id) {
        const [label] = accountBadges[id];
        const a = accounts[id];
        const name = a?.state !== 'signed_out' ? a?.name : undefined;
        return UI.Card({ key: 'account-' + id, fillMaxWidth: true, containerColor: C.surfaceContainerLow, shape: { cornerRadius: 18 } }, [
            UI.Row({ fillMaxWidth: true, spacing: 10, paddingHorizontal: 12, paddingVertical: 8, verticalAlignment: 'center' }, [
                accountBadge(id),
                UI.Column({ weight: 1, spacing: 3 }, [
                    strong(label),
                    ...(name ? [UI.Text({ text: name, color: C.onSurface, fontSize: 14, maxLines: 2, overflow: 'ellipsis' })] : []),
                    UI.Text({ text: accountStatus(id), color: a?.state === 'verified' ? C.primary : C.onSurfaceVariant, fontSize: 12 }),
                ]),
                UI.IconButton({ key: 'account-menu-' + id, width: 48, height: 48, enabled: !busy, onClick: () => setAccountDetails(id) }, [
                    UI.Icon({ name: 'MoreVert', size: 24, tint: C.onSurfaceVariant, contentDescription: label + '账号详情' }),
                ]),
            ]),
        ]);
    }
    // v1.3.7: keep the ToolPkg route open on Back; only dismiss this bottom-aligned panel.
    function accountSheet(id) {
        const [label] = accountBadges[id];
        const a = accounts[id];
        const name = a?.state !== 'signed_out' ? a?.name : undefined;
        const supported = service_js_1.verifiedProviders.has(id);
        const saved = a?.state === 'verified' || a?.state === 'saved_web' || (a?.state === 'unknown' && !!name);
        const close = () => setAccountDetails(null);
        const open = (useSaved = false) => run(async () => {
            close();
            await openWeb(id, undefined, useSaved);
        });
        return UI.Dialog({
            key: 'account-detail-' + id, fillMaxSize: true, containerColor: '#00000000', tonalElevation: 0,
            onDismissRequest: close, closeOnDismissRequest: false,
            properties: { usePlatformDefaultWidth: false, dismissOnBackPress: true },
        }, [
            UI.Column({ fillMaxSize: true }, [
                UI.Surface({ key: 'account-detail-outside', weight: 1, fillMaxWidth: true, containerColor: '#00000000', onClick: close }),
                UI.LazyColumn({
                    fillMaxWidth: true, modifier: Modifier.fillMaxHeight(0.62), spacing: 12,
                    backgroundColor: C.surface, backgroundShape: { topStart: 28, topEnd: 28 },
                    paddingHorizontal: 22, paddingTop: 12, paddingBottom: 16,
                }, [
                    UI.Box({ fillMaxWidth: true, height: 8, contentAlignment: 'center' }, [
                        UI.Box({ width: 34, height: 4, backgroundColor: C.onSurfaceVariant, backgroundShape: { cornerRadius: 2 } }),
                    ]),
                    row([
                        accountBadge(id, name),
                        UI.Column({ weight: 1, spacing: 5, paddingHorizontal: 7 }, [
                            UI.Text({ text: name || label, color: C.onSurface, fontSize: 21, fontWeight: 'bold' }),
                            small(label + ' · ' + accountStatus(id)),
                        ]),
                        UI.IconButton({ key: 'account-detail-close', width: 48, height: 48, onClick: close }, [
                            UI.Icon({ name: 'Close', size: 22, tint: C.onSurfaceVariant, contentDescription: '关闭账号详情' }),
                        ]),
                    ]),
                    card(strong('登录信息'), small(accountInfo(id))),
                    strong('账号操作'),
                    UI.Button({ fillMaxWidth: true, text: saved ? '继续打开' : supported ? '去登录' : '打开官网', enabled: !busy, onClick: open(saved) }),
                    ...(supported && saved ? [UI.OutlinedButton({ fillMaxWidth: true, text: '重新登录', enabled: !busy, onClick: open() })] : []),
                ]),
            ]),
        ]);
    }
    const body = [];
    if (fallback && (tab === 0 || tab === 2)) {
        const w = fallback;
        body.push(card(strong((0, service_js_1.title)(w.s) + ' · ' + origin(w.url)), small(problem || '若内置页无法显示，可改用浏览器。浏览器登录与本机档案相互独立。'), row([
            chip('重试', false, () => openWeb(w.s, w.url, w.useSaved)),
            chip('浏览器', false, () => browser(w)),
            chip('收起', false, () => setFallback(null)),
        ])));
    }
    if (tab === 0) {
        body.push(card(strong(resume ? '继续任务 · ' + resume : '分享解析'), small('粘贴分享原文，自动识别提取码。文件直链请使用 HTTPS。'), UI.TextField({
            label: '分享文本 / 文件直链',
            value: text,
            minLines: 2,
            maxLines: 4,
            fillMaxWidth: true,
            onValueChange: (v) => {
                edit(v);
                reset();
            },
        }), UI.TextField({
            label: '提取码（可选）',
            value: code,
            isPassword: true,
            singleLine: true,
            fillMaxWidth: true,
            onValueChange: (v) => {
                pwd(v);
                reset();
            },
        }), row([
            button('识别分享', () => {
                const links = (0, share_js_1.parse)(text, code);
                setMatches(links);
                choose(null);
                show(null);
            }, 1),
            button('直链下载', async () => {
                await started(await (0, service_js_1.download)({ url: text.trim(), resume }));
            }, 1),
        ]), ...(resume ? [button('退出续传', () => setResume(''))] : [])));
        for (const s of matches)
            body.push(card(strong((0, service_js_1.title)(s.source) + ' · ' + s.key), small((s.code ? '已识别提取码' : '未携带提取码') +
                '  /  ' +
                ((0, share_js_1.canFetch)(s.source)
                    ? '按公开权限下载'
                    : (0, share_js_1.canList)(s.source)
                        ? '仅公开目录'
                        : '转至云析或官网处理')), ...((0, share_js_1.canList)(s.source) ? [button('查看文件', () => browse(s))] : []), row([
                button('打开官网', () => openWeb(s.source, s.url), 1),
                button('交给云析', () => {
                    ctx.showToast((0, service_js_1.handoff)(s).info);
                }, 1),
            ])));
        if (selected && list) {
            const s = selected, l = list;
            body.push(card(strong(`${(0, service_js_1.title)(s.source)} · 第 ${l.page} 页 · ${l.items.length} 项`), row([
                button('根目录', () => browse(s), 1),
                ...(l.more ? [button('下一页', () => browse(s, l.parent, l.page + 1, l.cursor), 1)] : []),
            ])));
            for (const f of l.items)
                body.push(card(strong(f.name), small(f.dir ? '文件夹' : size(f.bytes)), ...(f.dir
                    ? [button('进入', () => browse(s, f.id))]
                    : (0, share_js_1.canFetch)(s.source)
                        ? [
                            button(resume ? '续传此文件' : '下载此文件', async () => {
                                await started(await (0, service_js_1.download)({
                                    text: s.url,
                                    code: s.code,
                                    id: f.id,
                                    parent: l.parent,
                                    page: l.page,
                                    cursor,
                                    resume,
                                }));
                            }),
                        ]
                        : [])));
        }
    }
    else if (tab === 1) {
        body.push(card(strong('最近下载'), small('完成的文件自动放到系统「下载」目录。云析接管的任务请在其客户端查看。'), button('刷新进度', refresh)));
        if (!jobs.length)
            body.push(small('暂无任务'));
        for (const j of jobs)
            body.push(card(strong(j.name), small(`${states[j.state] || j.state} · ${j.job}`), UI.LinearProgressIndicator({
                fillMaxWidth: true,
                progress: j.total > 0 ? Math.min(1, j.bytes / j.total) : 0,
            }), small(`${size(j.bytes)} / ${size(j.total)}  ·  ${size(j.bps)}/s`), small(`档位 ${j.threads}   分片 ${j.parts}   正在传输 ${j.active} / ${j.workers}`), ...(j.reused_bytes ? [small('续传已复用 ' + size(j.reused_bytes))] : []), ...(j.path ? [small(j.path)] : []), ...(j.error ? [small(j.error)] : []), ...(['queued', 'running'].includes(j.state)
                ? [
                    button(j.resumable ? '暂停' : '停止（可能需重下）', async () => {
                        await (0, service_js_1.pause)(j.job);
                        await refresh();
                    }),
                ]
                : j.resumable
                    ? [
                        button('用原链接续传', () => {
                            setResume(j.job);
                            tabTo(0);
                            ctx.showToast('重新提交同一文件；下载地址和文件版本一致才会复用断点。');
                        }),
                    ]
                    : [])));
    }
    else if (tab === 2) {
        body.push(UI.Column({ fillMaxWidth: true, paddingHorizontal: 3, paddingVertical: 6, spacing: 8 }, [
            UI.Text({ text: '账号', color: C.onSurface, fontSize: 28, fontWeight: 'bold' }),
            strong('网盘账号'),
            small('点击右侧 ⋮ 查看状态与登录操作。账号仅保存在本插件，与云析原版和浏览器独立。'),
            UI.OutlinedButton({ key: 'account-clear-all', text: '清理全部登录状态', fillMaxWidth: true, enabled: !busy, onClick: run(() => accountWindow('clear_all')) }),
        ]), ...Object.keys(share_js_1.drives).map(accountCard));
        body.push(card(strong('登录备份 · 兼容云析'), small('使用密码加密。支持夸克、UC、百度、115 和蓝奏云的 .yunx 会话双向导入导出；导入只覆盖核验通过的网盘，不必先导出。其他网盘不变。导出的备份保存在系统「下载」。'), row([button('加密导出 .yunx', () => accountWindow('official_export'), 1), button('选文件导入', () => accountWindow('import_pick'), 1)])));
    }
    else {
        body.push(card(strong('分片倍速 · ' + (0, service_js_1.title)(source)), small('每个平台单独记忆，仅影响本插件的新任务。'), ...grid(service_js_1.sources, 3, service_js_1.title, source, platform), UI.Text({ text: `${cfg.profiles[source]} 分片`, fontSize: 29, fontWeight: 'bold', color: C.primary }), ...(source === 'xunlei'
            ? [small('迅雷档位固定为 8')]
            : grid(service_js_1.gears, 5, String, cfg.profiles[source], (threads) => change((0, service_js_1.changed)(cfg, { source, threads })))), small(`单任务最多 ${(0, service_js_1.workers)(cfg, source)} 路，按文件大小缩减。仅支持 Range 且提供强 ETag 的源站使用分片；否则使用单路下载。档位不是实际网速倍数。`)), card(strong('同时下载任务'), ...grid(service_js_1.taskOptions, 5, String, cfg.tasks, (tasks) => change((0, service_js_1.changed)(cfg, { tasks }))), strong('自动重试'), ...grid(service_js_1.retryOptions, 4, String, cfg.retry, (retry) => change((0, service_js_1.changed)(cfg, { retry })))), card(strong('每任务限速'), ...grid([0, 1, 2, 5, 10], 5, (v) => (v ? v + 'M' : '不限'), Number(limit) / 1024, (v) => setLimit(String(v * 1024))), UI.TextField({
            label: '自定义 KiB/s · 0 不限',
            value: limit,
            singleLine: true,
            fillMaxWidth: true,
            onValueChange: (v) => setLimit(v.replace(/\D/g, '').slice(0, 7)),
        })), row([
            button('恢复默认', () => {
                change((0, service_js_1.defaults)());
                setLimit('0');
            }, 1),
            button('保存设置', async () => {
                const c = await (0, service_js_1.save)((0, service_js_1.changed)(cfg, { limit_kib: Number(limit) }));
                change(c);
                ctx.showToast('下载设置已保存');
            }, 1),
        ]), card(strong('开源与许可'), small('本插件按 GNU AGPL 第 3 版发布，不附带担保。上游 YunX © 2026 CYQawa。'), small('对应源码在本版本安装包内，也可从同一发布位置获取 yunx_drive-v1.3.9-agpl-source.zip。许可与署名见 LICENSE、NOTICE.md。')));
    }
    return UI.Column({
        fillMaxSize: true,
        paddingHorizontal: 14,
        paddingVertical: 10,
        spacing: 12,
        onLoad: async () => {
            if (initialized.current)
                return;
            initialized.current = true;
            if (tab === 2)
                await enterLoginSettings();
            try {
                const c = await (0, service_js_1.settings)();
                change(c);
                setLimit(String(c.limit_kib));
            }
            catch (e) {
                ctx.showToast((0, share_js_1.message)(e));
            }
        },
    }, [
        row(['解析', '任务', '账号', '倍速'].map((label, i) => chip(label, tab === i, async () => {
            loginWatch.current.stamp++;
            accountRead.current++;
            setAccountDetails(null);
            tabTo(i);
            if (i === 1)
                await refresh();
            if (i === 2)
                await enterLoginSettings();
        }))),
        ...(busy ? [UI.LinearProgressIndicator({ fillMaxWidth: true })] : []),
        UI.LazyColumn({ key: 'page' + tab, weight: 1, fillMaxWidth: true, spacing: 12 }, body),
        ...(tab === 2 && accountDetails ? [accountSheet(accountDetails)] : []),
    ]);
}
