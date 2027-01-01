"use strict";
Object.defineProperty(exports, "__esModule", { value: true });
exports.canFetch = exports.canList = exports.Notice = exports.drives = void 0;
exports.message = message;
exports.parse = parse;
exports.select = select;
exports.describe = describe;
exports.query = query;
// SPDX-License-Identifier: AGPL-3.0-only
// 2026-12-31: ported link parsing and public listing rules for the Operit host; see NOTICE.md.
// Adapted from YunX (C) 2026 CYQawa, AGPL-3.0-or-later. See README.md.
// Public share formats: YunX 1.3.1. No account state crosses this module.
exports.drives = {
    quark: ['夸克', 'pan.quark.cn'],
    uc: ['UC', 'drive.uc.cn'],
    xunlei: ['迅雷', 'pan.xunlei.com'],
    baidu: ['百度', 'pan.baidu.com'],
    mobile: ['移动 139', 'yun.139.com'],
    pan123: ['123 云盘', 'www.123pan.com'],
    pan115: ['115', '115.com'],
    guangya: ['光鸭', 'www.guangyapan.com'],
    lanzou: ['蓝奏云', 'www.lanzou.com'],
    ilanzou: ['蓝奏优享', 'www.ilanzou.com'],
};
class Notice extends Error {
}
exports.Notice = Notice;
function message(error) {
    return error instanceof Notice ? error.message : '操作未完成。请检查网络、文件权限和 Operit 运行环境。';
}
const canList = (s) => s === 'quark' || s === 'uc' || s === 'pan123';
exports.canList = canList;
const canFetch = (s) => s === 'quark' || s === 'uc';
exports.canFetch = canFetch;
const codeRx = /^(?:[a-z\d_-]{1,24})$/i;
const codeInText = /(?:提取码|访问码|提取密码|访问密码|密码|口令|passcode|pwd)\s*[:：=]?\s*([a-z0-9_-]{1,24})/i;
function one(raw, extra, given) {
    const m = /^https?:\/\/([a-z0-9.-]+)(\/[^\s]*)$/i.exec(raw);
    if (!m || m[1].includes('..') || /[\\@\u0000-\u001f]/.test(m[2]))
        return null;
    const host = m[1].toLowerCase(), path = m[2], simple = /^\/s\/([\w-]{2,128})(?=$|[/?#&])/i.exec(path)?.[1];
    let key = simple, source, embedded = '';
    if (host === 'pan.quark.cn')
        source = 'quark';
    else if (host === 'drive.uc.cn')
        source = 'uc';
    else if (host === 'pan.xunlei.com')
        source = 'xunlei';
    else if (host === 'pan.baidu.com') {
        source = 'baidu';
        if (!key?.startsWith('1'))
            return null;
    }
    else if (host === 'yun.139.com') {
        source = 'mobile';
        key = /^\/shareweb\/.*?\/w\/i\/([\w-]{2,128})/.exec(path)?.[1];
    }
    else if (/^(?:(?:www|yun)\.)?123(?:pan|865|684|912)\.(?:com|cn)$/.test(host)) {
        source = 'pan123';
        key = key || /^\/s\/([a-z0-9_-]{2,128})\.html?(?=$|[?#])/i.exec(path)?.[1];
        key = key || /^\/api\/srr\?sk=([a-z0-9-]+)/i.exec(path)?.[1];
    }
    else if (/^(?:[a-z0-9-]+\.)?share\.123pan\.cn$/.test(host)) {
        source = 'pan123';
        key = /^\/123pan\/([a-z0-9-]+)/i.exec(path)?.[1];
    }
    else if (/^(?:www\.)?115(?:cdn|rc)?\.com$/.test(host)) {
        source = 'pan115';
        const cmd = /^\/(sw[a-z0-9]+)-([a-z0-9]{4,8})\/?(?:$|[?#])/i.exec(path);
        if (cmd) {
            key = cmd[1];
            embedded = cmd[2];
        }
        if (!key?.startsWith('sw'))
            return null;
    }
    else if (/^(?:www\.)?guangyapan\.com$/.test(host))
        source = 'guangya';
    else if (/^(?:[a-z0-9-]+\.)?ilanzou\.(com|net|org|cn)$/.test(host))
        source = 'ilanzou';
    else if (/^(?:[a-z0-9-]+\.)?(?:lanzou[a-z\d-]*|lan[zs]o[ux]|lanzn)\.(?:com|net|org|cn)$/.test(host)) {
        source = 'lanzou';
        key = /^\/([a-z0-9]{3,128})(?=$|[/?#&])/i.exec(path)?.[1];
    }
    if (!source || !key || key.length > 128)
        return null;
    const code = given ||
        embedded ||
        /[?&#](?:pwd|pass|passcode|password|code)=([a-z\d_-]{1,24})/i.exec(path)?.[1] ||
        codeInText.exec(extra)?.[1] ||
        '';
    if (code && !codeRx.test(code))
        throw new Notice('提取码格式不正确，请单独填写。');
    // Only keep the share path, never forward arbitrary query parameters or account links.
    let url = `https://${host}/s/${key}`;
    if (source === 'lanzou')
        url = `https://${host}/${key}`;
    if (source === 'mobile')
        url = `https://${host}${path.slice(0, path.indexOf('/w/i/' + key) + 5 + key.length)}`;
    if (source === 'pan123' && !simple)
        url = `https://www.123pan.com/s/${key}`;
    return { source, key, url, code };
}
function parse(text, code = '') {
    if (!text || text.length > 16384)
        throw new Notice('请粘贴包含网盘分享链接的短文本。');
    const matches = Array.from(text.matchAll(/https?:\/\/[^\s<>"'，。；、【】（）《》：！]+/gi));
    const result = [];
    for (let i = 0; i < matches.length && result.length < 20; i++) {
        const raw = matches[i][0].replace(/[.,;!\])}]+$/g, '');
        const tail = text.slice(matches[i].index + raw.length, matches[i + 1]?.index);
        const item = one(raw, matches.length === 1 ? tail + ' ' + text.slice(0, matches[i].index) : tail, code.trim());
        if (item && !result.some((s) => s.key === item.key && s.source === item.source))
            result.push(item);
    }
    if (!result.length)
        throw new Notice('没有识别到支持的网盘分享地址。HTTPS 文件直链请使用直链下载。');
    return result;
}
function select(a) {
    const found = parse(String(a.text || ''), String(a.code || ''));
    if (found.length !== 1)
        throw new Notice('请指定一个分享链接，避免选错网盘。');
    return found[0];
}
function describe(s) {
    return {
        source: s.source,
        provider: exports.drives[s.source][0],
        share: s.key,
        has_code: !!s.code,
        listing: (0, exports.canList)(s.source),
        public_download: (0, exports.canFetch)(s.source),
        access_checked: false,
        fallback: 'open_yunx',
    };
}
async function request(url, ref, body) {
    let r;
    try {
        r = await Tools.Net.http({
            url,
            method: body ? 'POST' : 'GET',
            headers: {
                Referer: ref,
                Origin: ref.slice(0, -1),
                Accept: 'application/json',
                ...(body ? { 'Content-Type': 'application/json' } : {}),
            },
            body: body ? JSON.stringify(body) : undefined,
            follow_redirects: false,
            validateStatus: false,
            responseType: 'text',
        });
    }
    catch {
        throw new Notice('网盘接口未连接，请检查网络后重试。');
    }
    if (r.statusCode === 401 || r.statusCode === 403)
        throw new Notice(`网盘 HTTP ${r.statusCode}，当前请求未获授权。请在官网自行操作，或确认后使用 open_yunx。`);
    if (r.statusCode !== 200)
        throw new Notice(`网盘 HTTP ${Number(r.statusCode)}，请在官网确认分享有效性及访问权限。`);
    try {
        return typeof r.content === 'string' ? JSON.parse(r.content) : r.content;
    }
    catch {
        throw new Notice('网盘未返回文件数据，请用网页登录或转到云析。');
    }
}
function data(r) {
    if (!r ||
        !r.data ||
        (r.code != null && ![0, 200].includes(Number(r.code))) ||
        (r.status != null && Number(r.status) !== 200)) {
        const code = Number(r?.code);
        throw new Notice(`网盘未允许此操作${Number.isFinite(code) ? '（' + code + '）' : ''}。请核对提取码、有效期，或转到云析登录处理。`);
    }
    return r.data;
}
function file(x) {
    const id = String(x.fid ?? x.FileId ?? '');
    if (!/^[\w-]{1,160}$/.test(id))
        throw new Notice('网盘返回了未知的文件编号。');
    return {
        id,
        name: String(x.file_name ?? x.FileName ?? '未命名').slice(0, 256),
        bytes: Number(x.size ?? x.Size) || 0,
        dir: x.dir === true || x.dir === 1 || Number(x.Type) === 1,
    };
}
// Share tickets are short-lived, used only for this request, never included in returned objects.
async function query(s, a, download = false, send = request) {
    const parent = String(a.parent || '0'), page = Number(a.page ?? 1), cursor = String(a.cursor || '0');
    if (!/^[\w-]{1,160}$/.test(parent) ||
        !Number.isInteger(page) ||
        page < 1 ||
        page > 9999 ||
        !/^\d{0,32}$/.test(cursor))
        throw new Notice('目录或分页参数不正确。');
    if (!(0, exports.canList)(s.source) || (download && !(0, exports.canFetch)(s.source)))
        throw new Notice('该网盘需在云析中选文件并下载，请调用 open_yunx。');
    const ref = `https://${exports.drives[s.source][1]}/`, enc = encodeURIComponent;
    if (s.source === 'pan123') {
        const url = `https://yun.123pan.cn/b/api/share/get?limit=100&next=${cursor}&orderBy=file_name&orderDirection=asc&shareKey=${enc(s.key)}&ParentFileId=${parent}&Page=${page}` +
            (s.code ? '&SharePwd=' + enc(s.code) : '');
        const d = data(await send(url, ref));
        if (d.Expired === true)
            throw new Notice('分享已过期。');
        if (!Array.isArray(d.InfoList))
            throw new Notice('123 云盘未返回目录，请尝试云析。');
        return {
            list: {
                parent,
                page,
                items: d.InfoList.map(file),
                more: d.Next != null && String(d.Next) !== '-1' && d.InfoList.length > 0,
                cursor: /^\d+$/.test(String(d.Next)) ? String(d.Next) : '',
            },
        };
    }
    const uc = s.source === 'uc', base = (uc ? 'https://pc-api.uc.cn' : 'https://drive-pc.quark.cn') + '/1/clouddrive/';
    const suffix = uc ? '?pr=UCBrowser&fr=pc' : '?pr=ucpro&fr=pc';
    const auth = data(await send(base + 'share/sharepage/token' + suffix, ref, { pwd_id: s.key, passcode: s.code }));
    const ticket = auth.stoken;
    if (typeof ticket !== 'string' || !ticket)
        throw new Notice('请检查分享有效期、提取码或使用云析。');
    const endpoint = uc
        ? 'transfer_share/detail?entry=ft&fr=pc&pr=UCBrowser'
        : 'share/sharepage/detail' + suffix;
    const args = `&pwd_id=${s.key}&stoken=${enc(ticket)}&pdir_fid=${parent}&_page=${page}&_size=50&_fetch_total=1`;
    const flags = uc
        ? '&fetch_file_list=1&passcode=&_fetch_task=1&_fetch_share=1&_sort='
        : '&ver=2&force=0&_fetch_banner=0&_fetch_share=0&fetch_relate_conversation=0&_sort=file_type:asc,file_name:asc';
    const result = await send(base + endpoint + args + flags, uc ? 'https://fast.uc.cn/' : ref);
    const detail = data(result), rows = detail.list ?? detail.detail_info?.list;
    if (!Array.isArray(rows))
        throw new Notice('没有收到公开目录，请使用云析或官网。');
    const total = Number(result.metadata?._total ?? detail.total);
    const list = {
        parent,
        page,
        items: rows.map(file),
        cursor: '',
        more: Number.isFinite(total) ? total > page * 50 : rows.length >= 50,
    };
    if (!download)
        return { list };
    const chosen = a.id
        ? list.items.findIndex((f) => f.id === String(a.id))
        : rows.length === 1 && !list.more
            ? 0
            : -1;
    if (chosen < 0 || list.items[chosen].dir)
        throw new Notice('请先列目录，再指定同一页的单个文件 id，不能直接下载文件夹。');
    const selected = list.items[chosen], bound = rows[chosen].share_fid_token;
    if (!bound)
        throw new Notice('未提供公开下载授权，请转到云析。');
    const payload = {
        pwd_id: s.key,
        stoken: ticket,
        fids: [selected.id],
        fids_token: [bound],
        ...(!uc ? { speedup_session: '', token: '' } : {}),
    };
    const link = data(await send(base + 'file/download' + (uc ? '?entry=ft&fr=pc&pr=UCBrowser' : suffix + '&sys=win32&ve=3.23.2'), ref, payload))?.[0];
    if (!link?.download_url || (link.fid != null && String(link.fid) !== selected.id))
        throw new Notice('没有可用直链，请转到云析。');
    return { list, selected, url: String(link.download_url) };
}
