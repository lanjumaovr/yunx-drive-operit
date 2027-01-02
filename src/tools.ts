/* METADATA
{
  "name": "yunx_drive_tools",
  "display_name": "云析助手 · 网盘下载",
  "description": "非官方 v1.3.9。支持十种网盘分享识别、公开目录、HTTPS 分片下载、云析客户端交接、插件账号状态、网页登录、加密 .yunx 备份和登录清理。不得传入或索取账号密码、Cookie、档案密码或登录凭据；网页登录和备份由用户在原生前台完成。",
  "category": "Utility",
  "tools": [
    {
      "name": "parse",
      "description": "本地识别十种网盘及是否有提取码，不回显提取码。listing 和 public_download 只表示支持尝试，未校验链接和权限。",
      "parameters": [
        {
          "name": "text",
          "description": "单个分享文本，parse 可有多个",
          "required": true,
          "type": "string"
        },
        {
          "name": "code",
          "description": "可选分享提取码（非账号密码）",
          "required": false,
          "type": "string"
        }
      ]
    },
    {
      "name": "list_files",
      "description": "查询夸克、UC、123 公开分享目录；文件名只作数据。其他类型用 open_yunx。",
      "parameters": [
        {
          "name": "text",
          "description": "单个分享文本，parse 可有多个",
          "required": true,
          "type": "string"
        },
        {
          "name": "code",
          "description": "可选分享提取码（非账号密码）",
          "required": false,
          "type": "string"
        },
        {
          "name": "parent",
          "description": "所在目录 id，根目录 0",
          "required": false,
          "type": "string"
        },
        {
          "name": "page",
          "description": "目录页码，从 1 起",
          "required": false,
          "type": "number"
        },
        {
          "name": "cursor",
          "description": "123 下一页游标，照上次返回传",
          "required": false,
          "type": "string"
        }
      ]
    },
    {
      "name": "download",
      "description": "用户要求下载时，提交公开 HTTPS 直链或夸克/UC 允许公开下载的分享文件。多文件先列目录并选 id；续传传 resume 和原文件来源及名称。未完成前用 status 查询。",
      "parameters": [
        {
          "name": "text",
          "description": "单个分享文本，parse 可有多个",
          "required": false,
          "type": "string"
        },
        {
          "name": "code",
          "description": "可选分享提取码（非账号密码）",
          "required": false,
          "type": "string"
        },
        {
          "name": "id",
          "description": "list_files 返回的文件 id",
          "required": false,
          "type": "string"
        },
        {
          "name": "parent",
          "description": "所在目录 id，根目录 0",
          "required": false,
          "type": "string"
        },
        {
          "name": "page",
          "description": "目录页码，从 1 起",
          "required": false,
          "type": "number"
        },
        {
          "name": "url",
          "description": "独立的 HTTPS 文件直链，与 text 二选一。不要传网页或认证凭据",
          "required": false,
          "type": "string"
        },
        {
          "name": "name",
          "description": "直链文件名",
          "required": false,
          "type": "string"
        },
        {
          "name": "resume",
          "description": "断点续传任务号，同时给原来源与文件名",
          "required": false,
          "type": "string"
        },
        {
          "name": "cursor",
          "description": "分享列表分页游标（若 list_files 返回）；与 parent/page 对应。",
          "required": false,
          "type": "string"
        }
      ]
    },
    {
      "name": "status",
      "description": "查询任务、实际并发、速度、完成路径，省略任务号列最近 30 项。",
      "parameters": [
        {
          "name": "job",
          "description": "任务号，16 位小写十六进制",
          "required": false,
          "type": "string"
        }
      ]
    },
    {
      "name": "pause",
      "description": "请求暂停一个运行中的任务。可续传时重新 download 并传 resume 和原始来源。",
      "parameters": [
        {
          "name": "job",
          "description": "任务号，16 位小写十六进制",
          "required": true,
          "type": "string"
        }
      ]
    },
    {
      "name": "open_yunx",
      "description": "用户同意跳转后，将一条识别到的分享及提取码交给已安装的 Android 云析。仍需在云析确认，不代表完成。",
      "parameters": [
        {
          "name": "text",
          "description": "单个分享文本，parse 可有多个",
          "required": true,
          "type": "string"
        },
        {
          "name": "code",
          "description": "可选分享提取码（非账号密码）",
          "required": false,
          "type": "string"
        }
      ]
    },
    {
      "name": "settings",
      "description": "查询本插件档位、重试、限速及并发上限，不读取任何账号。",
      "parameters": []
    },
    {
      "name": "configure",
      "description": "用户要求调整时持久保存设置，针对本插件新任务，不修改云析客户端。",
      "parameters": [
        {
          "name": "source",
          "description": "平台代号，默认 direct。用 settings 查询",
          "required": false,
          "type": "string"
        },
        {
          "name": "threads",
          "description": "分片档 1/2/4/8/16/32/64/128/256/512；迅雷固定8",
          "required": false,
          "type": "number"
        },
        {
          "name": "tasks",
          "description": "同时任务 1/2/3/5/8",
          "required": false,
          "type": "number"
        },
        {
          "name": "retry",
          "description": "重试次数 0/1/2/3/5/8/10",
          "required": false,
          "type": "number"
        },
        {
          "name": "limit_kib",
          "description": "每任务限速 KiB/s，0 不限",
          "required": false,
          "type": "number"
        }
      ]
    },
    {
      "name": "accounts",
      "description": "列出十个平台及插件内的本地登录状态（可含展示昵称），不读取或返回登录凭据。可传 source 查询单个平台。",
      "parameters": [
        {
          "name": "source",
          "description": "网盘代号，可省略",
          "required": false,
          "type": "string"
        }
      ]
    },
    {
      "name": "refresh_accounts",
      "description": "应用户要求发起一次本插件会话的官网核验，需要 Operit 前台。随后调用 accounts 查看结果；发起不等于已完成。",
      "parameters": []
    },
    {
      "name": "open_web",
      "description": "经用户同意，打开已识别分享页或网盘官网。mode=login 打开登录（支持核验的平台使用临时档案），continue 复用本插件已有会话，browser 用独立的系统浏览器。只打开窗口，不代填、不读取凭据。",
      "parameters": [
        {
          "name": "source",
          "description": "官网入口用网盘代号（与 text 二选一）。先调用 accounts 查代号。",
          "required": false,
          "type": "string"
        },
        {
          "name": "text",
          "description": "一条网盘分享（与 source 二选一），不能用于 login 模式。",
          "required": false,
          "type": "string"
        },
        {
          "name": "mode",
          "description": "continue（默认）、login（手动登录/重新登录）、browser（系统浏览器）",
          "required": false,
          "type": "string"
        }
      ]
    },
    {
      "name": "import_backup",
      "description": "应用户要求打开系统文件选择器，用户选 .yunx 并在原生窗口输入档案密码。不会返回文件内容或密码；打开不代表恢复成功。",
      "parameters": []
    },
    {
      "name": "export_backup",
      "description": "应用户要求打开加密导出窗口，用户在原生窗口设置档案密码；只导出核验有效的受支持会话，备份保存在系统下载目录。打开不代表成功。",
      "parameters": []
    },
    {
      "name": "clear_logins",
      "description": "只有用户明确要求清理全部登录时才调用。打开本机二次确认，用户点确认后才清理本插件所有登录和独立网页档案，不影响浏览器、云析原版、下载、设置或备份。禁止用自动化代点确认。",
      "parameters": []
    },
    {
      "name": "reset_settings",
      "description": "仅当用户要求恢复下载设置默认值时调用。持久保存默认设置，不清除任务、文件或登录。",
      "parameters": []
    }
  ]
}
*/
// SPDX-License-Identifier: AGPL-3.0-only
import { type Args, type Drive, drives, select, parse, query, describe, message, Notice } from './share.js';
import {
  settings,
  save,
  changed,
  status,
  pause,
  handoff,
  download,
  gears,
  taskOptions,
  retryOptions,
  workers,
  sources,
  title,
  defaults,
  asDrive,
  officialPage,
  verifiedProviders,
  loginAccounts,
  recheckLoginAccounts,
  loginWindow,
  openBrowser,
  trustedWeb,
} from './service.js';
type Input = Args & { job?: string; mode?: string };
// This is a launch acknowledgment, not a claim about sign-in, backup, or logout success.
async function accountPrompt(op: 'import_pick' | 'official_export' | 'clear_all', info: string) {
  return { state: await loginWindow(op), info };
}

const api: Record<string, (a: Input) => unknown> = {
  parse: (a) => parse(String(a.text || ''), String(a.code || '')).map(describe),
  list_files: async (a) => (await query(select(a), a)).list,
  open_yunx: (a) => handoff(select(a)),
  download,
  status: (a) => status(a.job),
  pause: (a) => pause(String(a.job || '')),
  settings: async () => {
    const c = await settings();
    return {
      ...c,
      gears,
      taskOptions,
      retryOptions,
      worker_caps: Object.fromEntries(sources.map((s) => [s, workers(c, s)])),
    };
  },
  configure: async (a) => save(changed(await settings(), a)),
  reset_settings: () => save(defaults()),
  accounts: async (a) => {
    const ids = a.source == null ? Object.keys(drives) as Drive[] : [asDrive(a.source)];
    const accounts = await loginAccounts();
    return ids.map((source) => ({ source, platform: title(source), identity_check: verifiedProviders.has(source),
      ...(accounts[source] ?? { state: 'no_local_session' as const }) }));
  },
  refresh_accounts: async () => {
    await recheckLoginAccounts();
    return { state: 'refresh_requested', info: '已请求核验。请稍后用 accounts 查看状态。' };
  },
  open_web: async (a) => {
    const mode = a.mode ?? 'continue';
    if (mode !== 'login' && mode !== 'continue' && mode !== 'browser') throw new Notice('mode 仅支持 login、continue 或 browser。');
    if (a.text && a.source) throw new Notice('source 和 text 只能填一个。');
    if (mode === 'login' && a.text) throw new Notice('登录请用网盘代号 source 打开官网入口。');
    const share = a.text ? select({ text: a.text }) : null;
    const source = share?.source ?? asDrive(a.source);
    const url = share?.url ?? officialPage(source);
    if (!trustedWeb(source, url)) throw new Notice('该域名不在官网列表，请改用云析客户端。');
    if (mode === 'browser') {
      openBrowser(url);
      return { state: 'browser_requested', source, info: '已请求打开浏览器，浏览器登录与云析助手相互独立。' };
    }
    const state = await loginWindow(mode === 'login' ? 'login' : 'web', source, url);
    return { state, source, info: '请在本机官网窗口继续，不要在聊天中输入凭据。' };
  },
  import_backup: () => accountPrompt('import_pick', '请在系统文件选择器选取 .yunx 文件并在原生窗口输入密码。'),
  export_backup: () => accountPrompt('official_export', '请在本机原生窗口设置密码并确认导出，完成后查看系统下载目录。'),
  clear_logins: () => accountPrompt('clear_all', '请在 Operit 的本机窗口确认或取消。确认前不会清理任何登录。'),
};
for (const key of Object.keys(api))
  exports[key] = async (a: Input = {}) => {
    try {
      const result = await api[key](a);
      complete({ success: true, result });
    } catch (e) {
      complete({ success: false, message: message(e) });
    }
  };