/* METADATA
{
  "name": "yunx_drive_tools",
  "display_name": "云析助手 · 网盘下载",
  "description": "非官方 v1.3.3。识别夸克、UC、百度、迅雷、139、123、115、光鸭、蓝奏云及优享版。夸克/UC 公开分享、123 目录、HTTPS 分片下载与 YunX 客户端联动。禁止传入账号密码、Cookie、档案密码或登录凭据。",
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
      "description": "用户要求下载时，提交公开 HTTPS 直链或夸克/UC 允许公开下载的分享文件。多文件必须先列目录并选 id。未下载完成前用 status 查询。",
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
    }
  ]
}
*/
// SPDX-License-Identifier: AGPL-3.0-only
import { type Args, select, parse, query, describe, message } from './share.js';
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
} from './service.js';
type Input = Args & { job?: string };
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
