// SPDX-License-Identifier: AGPL-3.0-only
import {
  type Share,
  type Source,
  type Drive,
  type Listing,
  canFetch,
  canList,
  drives,
  parse,
  query,
  message,
  Notice,
} from './share.js';
import {
  type Job,
  defaults,
  gears,
  workers,
  sources,
  settings,
  save,
  changed,
  taskOptions,
  retryOptions,
  title,
  handoff,
  loginWindow,
  loginAccounts,
  recheckLoginAccounts,
  type LoginAccounts,
  download,
  status,
  pause,
} from './service.js';

function size(n: number) {
  if (n < 0) return '未知';
  const k = Math.max(0, Math.min(3, Math.floor(Math.log2(n || 1) / 10)));
  return (n / 1024 ** k).toFixed(k ? 1 : 0) + ' ' + ['B', 'KiB', 'MiB', 'GiB'][k];
}
const states: Record<string, string> = {
  queued: '等待中',
  running: '下载中',
  interrupted: '进程中断',
  failed: '未完成',
  paused: '已暂停',
  done: '已完成',
};
const origin = (url: string) =>
  /^https:\/\/([a-z\d.-]+)(?::443)?(?:\/|$)/i.exec(url)?.[1]?.toLowerCase() || '';
// Only navigate to this provider and its own sign-in domains. No JS bridge on remote pages.
const sites: Record<Drive, string[]> = {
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
function trusted(s: Drive, url: string) {
  const h = origin(url);
  return sites[s].some((x) => h === x || h.endsWith('.' + x));
}
// Match the provider login landing pages, not the sharing domains (YunX 1.3.1).
const entryPages: Partial<Record<Drive, string>> = {
  quark: 'https://pan.quark.cn/?fr=pc&platform=pc',
  pan123: 'https://yun.123pan.cn/',
  mobile: 'https://yun.139.com/m/#/login',
  lanzou: 'https://pc.woozooo.com/mydisk.php',
};
const verifiedProviders = new Set<Drive>(['quark', 'uc', 'baidu', 'pan115', 'lanzou']);
type Web = { s: Drive; url: string; useSaved: boolean };
type Action = () => void | Promise<void>;
export default function screen(ctx: ComposeDslContext): ComposeNode {
  const {
    UI,
    MaterialTheme: { colorScheme: C },
  } = ctx;
  const [tab, tabTo] = ctx.useState('tab', 0),
    [busy, loading] = ctx.useState('busy', false);
  const [text, edit] = ctx.useState('input', ''),
    [code, pwd] = ctx.useState('code', '');
  const [matches, setMatches] = ctx.useState<Share[]>('links', []),
    [selected, choose] = ctx.useState<Share | null>('share', null);
  const [list, show] = ctx.useState<Listing | null>('list', null),
    [cursor, setCursor] = ctx.useState('cursor', '');
  const [jobs, setJobs] = ctx.useState<Job[]>('jobs', []),
    [resume, setResume] = ctx.useState('resume', '');
  const [cfg, change] = ctx.useState('cfg', defaults()),
    [limit, setLimit] = ctx.useState('limit', '0');
  const [source, platform] = ctx.useState<Source>('source', 'direct');
  // 2026-12-31: keep the regular Compose tree alive if a window cannot be opened.
  const [fallback, setFallback] = ctx.useState<Web | null>('fallback', null);
  const [problem, setProblem] = ctx.useState('loginProblem', '');
  const [accounts, setAccounts] = ctx.useState<LoginAccounts>('accountLabels', {});
  const accountRead = ctx.useRef('accountRead', 0);
  const loginWatch = ctx.useRef<{ stamp: number; value: string }>('loginWatch', { stamp: 0, value: '' });
  const accountText = (id: Drive) => {
    const a = accounts[id];
    if (a?.state === 'verified') return a.name ? '已登录 · ' + a.name : '已登录（官网未提供昵称）';
    if (a?.state === 'signed_out') return '未登录或会话已失效';
    if (a?.name) return '上次登录：' + a.name + '（待核验）';
    if (a?.state === 'saved_web') return '网页会话已保存 · 登录是否有效请在官网查看';
    return verifiedProviders.has(id)
      ? '未核验 · 打开官网登录后会自动保存'
      : '仅支持官网网页会话 · 不参与 .yunx 恢复';
  };
  async function refreshAccounts() {
    const gen = ++accountRead.current;
    try {
      const values = await loginAccounts();
      if (accountRead.current === gen) {
        const value = JSON.stringify(values);
        if (loginWatch.current.value !== value) {
          loginWatch.current.value = value;
          setAccounts(values);
        }
      }
    } catch {
      if (accountRead.current === gen) {
        loginWatch.current.value = '';
        setAccounts({});
      }
    }
  }
  // Native dialogs do not change the Compose tab. Refresh briefly while the user is working there.
  function followAccountChanges(duration = 14 * 60 * 1000) {
    const stamp = ++loginWatch.current.stamp;
    const until = Date.now() + duration;
    const tick = async () => {
      if (loginWatch.current.stamp !== stamp || Date.now() > until) return;
      // The monitored Android activity must still exist; do not keep a closed route alive.
      let activity;
      try { activity = Java.getCurrentActivity(); } catch {}
      if (!activity) try { activity = Java.getActivity(); } catch {}
      if (!activity) return;
      await refreshAccounts();
      if (loginWatch.current.stamp === stamp) setTimeout(tick, 800);
    };
    setTimeout(tick, 800);
  }
  // On entry, request exactly one live pass and observe the native result briefly.
  async function enterLoginSettings() {
    try { await recheckLoginAccounts(); } catch {}
    await refreshAccounts();
    followAccountChanges(15 * 1000);
  }
  // Read only the selected URI through native ContentResolver. A canceled picker changes nothing.
  async function pickArchive() {
    const picked = await ctx.openFilePicker({
      picker: 'document',
      mimeTypes: ['*/*'],
      allowMultiple: false,
      persistPermission: false,
    });
    if (picked.cancelled) return;
    const file = picked.files[0];
    if (picked.files.length !== 1 || !file || !file.uri.startsWith('content://') || file.uri.length > 4096)
      throw new Notice('请用系统文件选择器选择一个 YunX 加密 .yunx 文件。');
    await loginWindow('import', 'quark', file.uri);
    followAccountChanges();
  }
  const initialized = ctx.useRef('init', false);
  const small = (text: string) => UI.Text({ text, color: C.onSurfaceVariant, fontSize: 13 });
  const strong = (text: string) => UI.Text({ text, color: C.onSurface, fontSize: 17, fontWeight: 'bold' });
  const row = (children: ComposeNode[]) =>
    UI.Row({ fillMaxWidth: true, spacing: 6, verticalAlignment: 'center' }, children);
  const card = (...items: ComposeNode[]) =>
    UI.Card({ fillMaxWidth: true, containerColor: C.surfaceContainerLow }, [
      UI.Column({ fillMaxWidth: true, padding: 15, spacing: 10 }, items),
    ]);
  function run(fn: Action) {
    return async () => {
      if (busy) return;
      loading(true);
      try {
        await fn();
      } catch (e) {
        ctx.showToast(message(e));
      } finally {
        loading(false);
      }
    };
  }
  const button = (text: string, fn: Action, weight?: number) =>
    UI.Button({ text, enabled: !busy, weight, onClick: run(fn) });
  const chip = (t: string, active: boolean, fn: Action) =>
    UI.Surface(
      {
        weight: 1,
        shape: { cornerRadius: 14 },
        containerColor: active ? C.primary : C.surfaceVariant,
        onClick: run(fn),
      },
      [
        UI.Column({ fillMaxWidth: true, paddingVertical: 12, horizontalAlignment: 'center' }, [
          UI.Text({
            text: t,
            fontSize: 13,
            fontWeight: active ? 'bold' : 'normal',
            color: active ? C.onPrimary : C.onSurfaceVariant,
          }),
        ]),
      ],
    );
  function grid<T>(a: readonly T[], n: number, label: (v: T) => string, active: T, fn: (v: T) => void) {
    const nodes: ComposeNode[] = [];
    for (let i = 0; i < a.length; i += n)
      nodes.push(row(a.slice(i, i + n).map((v) => chip(label(v), v === active, () => fn(v)))));
    return nodes;
  }
  async function refresh() {
    setJobs(await status());
  }
  async function started(x: { job: string }) {
    setResume('');
    ctx.showToast('任务已提交 · ' + x.job);
    tabTo(1);
    await refresh();
  }
  async function browse(s: Share, parent = '0', page = 1, current = '') {
    const answer = await query(s, { parent, page, cursor: current });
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
  function browser(w: Web) {
    if (!trusted(w.s, w.url)) throw new Notice('该域名不在网盘官网列表。');
    try {
      const intent = new (Java.type('android.content.Intent'))('android.intent.action.VIEW');
      intent.setData(Java.type('android.net.Uri').parse(w.url));
      intent.addCategory('android.intent.category.BROWSABLE');
      intent.addFlags(268435456);
      Java.getApplicationContext().startActivity(intent);
    } catch {
      throw new Notice('未能调用系统浏览器。');
    }
  }
  async function openWeb(s: Drive, url = entryPages[s] || `https://${drives[s][1]}/`, useSaved = false) {
    if (!trusted(s, url)) throw new Notice('此分享域名未启用网页登录。请改用云析客户端。');
    const entry = { s, url, useSaved };
    setFallback(entry);
    setProblem('');
    try {
      // Sites without verifier reopen the saved website profile rather than starting from scratch.
      await loginWindow(tab === 2 && verifiedProviders.has(s) && !useSaved ? 'login' : 'web', s, url, resume);
      setFallback(null);
      if (tab === 2) followAccountChanges();
    } catch (e) {
      setProblem(message(e));
      ctx.showToast(message(e));
    }
  }
  const body: ComposeNode[] = [];
  if (fallback && (tab === 0 || tab === 2)) {
    const w = fallback;
    body.push(
      card(
        strong(title(w.s) + ' · ' + origin(w.url)),
        small(problem || '若内置页无法显示，可改用浏览器。浏览器登录与本机档案相互独立。'),
        row([
          chip('重试', false, () => openWeb(w.s, w.url, w.useSaved)),
          chip('浏览器', false, () => browser(w)),
          chip('收起', false, () => setFallback(null)),
        ]),
      ),
    );
  }
  if (tab === 0) {
    body.push(
      card(
        strong(resume ? '继续任务 · ' + resume : '分享解析'),
        small('粘贴分享原文，自动识别提取码。文件直链请使用 HTTPS。'),
        UI.TextField({
          label: '分享文本 / 文件直链',
          value: text,
          minLines: 2,
          maxLines: 4,
          fillMaxWidth: true,
          onValueChange: (v) => {
            edit(v);
            reset();
          },
        }),
        UI.TextField({
          label: '提取码（可选）',
          value: code,
          isPassword: true,
          singleLine: true,
          fillMaxWidth: true,
          onValueChange: (v) => {
            pwd(v);
            reset();
          },
        }),
        row([
          button(
            '识别分享',
            () => {
              const links = parse(text, code);
              setMatches(links);
              choose(null);
              show(null);
            },
            1,
          ),
          button(
            '直链下载',
            async () => {
              await started(await download({ url: text.trim(), resume }));
            },
            1,
          ),
        ]),
        ...(resume ? [button('退出续传', () => setResume(''))] : []),
      ),
    );
    for (const s of matches)
      body.push(
        card(
          strong(title(s.source) + ' · ' + s.key),
          small(
            (s.code ? '已识别提取码' : '未携带提取码') +
              '  /  ' +
              (canFetch(s.source)
                ? '按公开权限下载'
                : canList(s.source)
                  ? '仅公开目录'
                  : '转至云析或官网处理'),
          ),
          ...(canList(s.source) ? [button('查看文件', () => browse(s))] : []),
          row([
            button('打开官网', () => openWeb(s.source, s.url), 1),
            button(
              '交给云析',
              () => {
                ctx.showToast(handoff(s).info);
              },
              1,
            ),
          ]),
        ),
      );
    if (selected && list) {
      const s = selected,
        l = list;
      body.push(
        card(
          strong(`${title(s.source)} · 第 ${l.page} 页 · ${l.items.length} 项`),
          row([
            button('根目录', () => browse(s), 1),
            ...(l.more ? [button('下一页', () => browse(s, l.parent, l.page + 1, l.cursor), 1)] : []),
          ]),
        ),
      );
      for (const f of l.items)
        body.push(
          card(
            strong(f.name),
            small(f.dir ? '文件夹' : size(f.bytes)),
            ...(f.dir
              ? [button('进入', () => browse(s, f.id))]
              : canFetch(s.source)
                ? [
                    button(resume ? '续传此文件' : '下载此文件', async () => {
                      await started(
                        await download({
                          text: s.url,
                          code: s.code,
                          id: f.id,
                          parent: l.parent,
                          page: l.page,
                          cursor,
                          resume,
                        }),
                      );
                    }),
                  ]
                : []),
          ),
        );
    }
  } else if (tab === 1) {
    body.push(
      card(
        strong('最近下载'),
        small('完成的文件自动放到系统「下载」目录。云析接管的任务请在其客户端查看。'),
        button('刷新进度', refresh),
      ),
    );
    if (!jobs.length) body.push(small('暂无任务'));
    for (const j of jobs)
      body.push(
        card(
          strong(j.name),
          small(`${states[j.state] || j.state} · ${j.job}`),
          UI.LinearProgressIndicator({
            fillMaxWidth: true,
            progress: j.total > 0 ? Math.min(1, j.bytes / j.total) : 0,
          }),
          small(`${size(j.bytes)} / ${size(j.total)}  ·  ${size(j.bps)}/s`),
          small(`档位 ${j.threads}   分片 ${j.parts}   正在传输 ${j.active} / ${j.workers}`),
          ...(j.reused_bytes ? [small('续传已复用 ' + size(j.reused_bytes))] : []),
          ...(j.path ? [small(j.path)] : []),
          ...(j.error ? [small(j.error)] : []),
          ...(['queued', 'running'].includes(j.state)
            ? [
                button(j.resumable ? '暂停' : '停止（可能需重下）', async () => {
                  await pause(j.job);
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
              : []),
        ),
      );
  } else if (tab === 2) {
    body.push(
      card(
        strong('网页登录'),
        small('进入此页自动核验登录状态。夸克、UC、百度、115 和蓝奏云在官网确认登录后会自动覆盖该网盘的原登录状态并关闭网页。'),
        small('其余平台只保留官网网页会话。确认登录后点「保存并关闭」；浏览器或云析原版的登录不会写入这里。'),
      ),
    );
    for (const id of Object.keys(drives) as Drive[])
      body.push(
        card(
          row([
            UI.Column({ weight: 1, spacing: 4 }, [strong(title(id)), small(accountText(id))]),
            ...(verifiedProviders.has(id) && (accounts[id]?.state === 'verified' || accounts[id]?.state === 'saved_web' || accounts[id]?.name)
              ? [button('继续打开' + title(id), () => openWeb(id, undefined, true)), button('重新登录' + title(id), () => openWeb(id))]
              : [button((accounts[id]?.state === 'saved_web' ? '继续打开' : '打开') + title(id), () => openWeb(id))]),
          ]),
        ),
      );
    body.push(
      card(
        strong('登录备份 · 兼容云析'),
        small('使用密码加密。支持夸克、UC、百度、115 和蓝奏云的 .yunx 会话双向导入导出；导入只覆盖核验通过的网盘，不必先导出。其他网盘不变。导出的备份保存在系统「下载」。'),
        row([button('加密导出 .yunx', () => loginWindow('official_export'), 1), button('选文件导入', pickArchive, 1)]),
      ),

    );
  } else {
    body.push(
      card(
        strong('分片倍速 · ' + title(source)),
        small('每个平台单独记忆，仅影响本插件的新任务。'),
        ...grid(sources, 3, title, source, platform),
        UI.Text({ text: `${cfg.profiles[source]} 分片`, fontSize: 29, fontWeight: 'bold', color: C.primary }),
        ...(source === 'xunlei'
          ? [small('迅雷档位固定为 8')]
          : grid(gears, 5, String, cfg.profiles[source], (threads) =>
              change(changed(cfg, { source, threads })),
            )),
        small(
          `单任务最多 ${workers(cfg, source)} 路，按文件大小缩减。仅支持 Range 且提供强 ETag 的源站使用分片；否则使用单路下载。档位不是实际网速倍数。`,
        ),
      ),
      card(
        strong('同时下载任务'),
        ...grid(taskOptions, 5, String, cfg.tasks, (tasks) => change(changed(cfg, { tasks }))),
        strong('自动重试'),
        ...grid(retryOptions, 4, String, cfg.retry, (retry) => change(changed(cfg, { retry }))),
      ),
      card(
        strong('每任务限速'),
        ...grid(
          [0, 1, 2, 5, 10],
          5,
          (v) => (v ? v + 'M' : '不限'),
          Number(limit) / 1024,
          (v) => setLimit(String(v * 1024)),
        ),
        UI.TextField({
          label: '自定义 KiB/s · 0 不限',
          value: limit,
          singleLine: true,
          fillMaxWidth: true,
          onValueChange: (v) => setLimit(v.replace(/\D/g, '').slice(0, 7)),
        }),
      ),
      row([
        button(
          '恢复默认',
          () => {
            change(defaults());
            setLimit('0');
          },
          1,
        ),
        button(
          '保存设置',
          async () => {
            const c = await save(changed(cfg, { limit_kib: Number(limit) }));
            change(c);
            ctx.showToast('下载设置已保存');
          },
          1,
        ),
      ]),
      card(
        strong('开源与许可'),
        small('本插件按 GNU AGPL 第 3 版发布，不附带担保。上游 YunX © 2026 CYQawa。'),
        small('对应源码在本版本安装包内，也可从同一发布位置获取 yunx_drive-v1.3.4-agpl-source.zip。许可与署名见 LICENSE、NOTICE.md。'),
      ),
    );
  }
  return UI.Column(
    {
      fillMaxSize: true,
      paddingHorizontal: 14,
      paddingVertical: 10,
      spacing: 12,
      onLoad: async () => {
        if (initialized.current) return;
        initialized.current = true;
        if (tab === 2) await enterLoginSettings();
        try {
          const c = await settings();
          change(c);
          setLimit(String(c.limit_kib));
        } catch (e) {
          ctx.showToast(message(e));
        }
      },
    },
    [
      row(
        ['解析', '任务', '登录', '倍速'].map((label, i) =>
          chip(label, tab === i, async () => {
            loginWatch.current.stamp++;
            accountRead.current++;
            tabTo(i);
            if (i === 1) await refresh();
            if (i === 2) await enterLoginSettings();
          }),
        ),
      ),
      ...(busy ? [UI.LinearProgressIndicator({ fillMaxWidth: true })] : []),
      UI.LazyColumn({ key: 'page' + tab, weight: 1, fillMaxWidth: true, spacing: 12 }, body),
    ],
  );
}
